package com.vibeplay.app.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import com.vibeplay.core.database.dao.LibraryDao
import com.vibeplay.core.database.entity.AlbumEntity
import com.vibeplay.core.database.entity.LyricsCacheEntity
import com.vibeplay.core.database.entity.TrackEntity
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class EnrichResult(
    val success: Boolean,
    val message: String,
    val updatedFields: Int = 0,
)

/**
 * Handles offline `.lrc` lyrics import, optional online lyrics fetching via lrclib.net,
 * and optional metadata/cover-art enrichment via MusicBrainz, Cover Art Archive, and Discogs.
 *
 * Uses targeted SQL `UPDATE` queries (never `INSERT OR REPLACE`) so existing tracks,
 * artwork, playlists, and play history are never wiped by `ON DELETE CASCADE`.
 */
class MetadataAndLyricsEnricher(
    private val context: Context,
    private val libraryDao: LibraryDao,
    private val secretStore: KeystoreSecretStore,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val artCacheDir = File(context.applicationContext.cacheDir, "artwork").apply { mkdirs() }

    /**
     * Imports a local `.lrc` or plain-text lyrics file picked via SAF into Room `lyrics_cache`.
     */
    suspend fun importLocalLyrics(trackId: String, uri: Uri): EnrichResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.bufferedReader(Charsets.UTF_8).readText()
                }.orEmpty().trim()
                if (raw.isEmpty()) {
                    return@withContext EnrichResult(false, "Selected lyrics file is empty")
                }
                val parsedCount = LrcLyricsParser.parse(raw).size
                libraryDao.upsertLyricsCache(
                    LyricsCacheEntity(
                        trackId = trackId,
                        source = "local_lrc",
                        linesJson = raw,
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
                if (parsedCount > 0) {
                    EnrichResult(true, "Imported $parsedCount synced lyric lines", parsedCount)
                } else {
                    EnrichResult(true, "Imported plain lyrics", 1)
                }
            }.getOrElse { err ->
                EnrichResult(false, "Import failed: ${err.javaClass.simpleName}")
            }
        }

    /**
     * Fetches synchronized (or plain fallback) lyrics from `lrclib.net` and caches in Room.
     */
    suspend fun fetchOnlineLyrics(
        track: TrackEntity,
        artistName: String,
        albumTitle: String,
    ): EnrichResult = withContext(Dispatchers.IO) {
        val ua = ApiKeyTester.formatMusicBrainzUserAgent(
            secretStore.getKey(ApiKeyProvider.MUSICBRAINZ).orEmpty(),
        )
        runCatching {
            val durSec = (track.durationMs / 1000L).coerceAtLeast(0L)
            val exactUrl = buildString {
                append("https://lrclib.net/api/get?track_name=")
                append(enc(track.title))
                if (artistName.isNotBlank()) {
                    append("&artist_name=").append(enc(artistName))
                }
                if (albumTitle.isNotBlank()) {
                    append("&album_name=").append(enc(albumTitle))
                }
                if (durSec > 0L) {
                    append("&duration=").append(durSec)
                }
            }
            val body = httpGet(exactUrl, ua)?.second
            var lyricText = body?.let { extractLrclibLyrics(it) }

            if (lyricText.isNullOrBlank()) {
                val query = listOf(artistName, track.title).filter { it.isNotBlank() }.joinToString(" ")
                val searchResp = httpGet("https://lrclib.net/api/search?q=${enc(query)}", ua)
                if (searchResp != null && searchResp.first in 200..299) {
                    lyricText = runCatching {
                        json.parseToJsonElement(searchResp.second).jsonArray.firstNotNullOfOrNull { item ->
                            val obj = item.jsonObject
                            obj["syncedLyrics"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                                ?: obj["plainLyrics"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        }
                    }.getOrNull()
                }
            }

            if (lyricText.isNullOrBlank()) {
                return@withContext EnrichResult(false, "No lyrics found on lrclib.net")
            }

            libraryDao.upsertLyricsCache(
                LyricsCacheEntity(
                    trackId = track.id,
                    source = "lrclib.net",
                    linesJson = lyricText,
                    updatedAtMs = System.currentTimeMillis(),
                ),
            )
            val syncedCount = LrcLyricsParser.parse(lyricText).size
            if (syncedCount > 0) {
                EnrichResult(true, "Fetched $syncedCount synced lyric lines", syncedCount)
            } else {
                EnrichResult(true, "Fetched plain lyrics from lrclib.net", 1)
            }
        }.getOrElse { err ->
            EnrichResult(false, "Lyrics fetch failed: ${err.javaClass.simpleName}")
        }
    }

    /**
     * Enriches missing metadata fields (year, genre, artUri) on a single track using
     * MusicBrainz (+ Cover Art Archive) and/or Discogs if configured.
     *
     * Existing valid artwork and tags are NEVER overwritten. Remote cover art is downloaded
     * and verified locally in cache before saving its `file://` URI.
     */
    suspend fun enrichTrackMetadata(
        track: TrackEntity,
        artistName: String,
        album: AlbumEntity?,
    ): EnrichResult = withContext(Dispatchers.IO) {
        val currentTrack = libraryDao.getTrackById(track.id) ?: track
        var newYear = currentTrack.year
        var newGenre = currentTrack.genre
        val existingArt = currentTrack.artUri?.takeIf { it.isNotBlank() }
            ?: album?.artUri?.takeIf { it.isNotBlank() }
        var newArtUri = existingArt
        var updates = 0
        val sources = mutableListOf<String>()

        val mbContact = secretStore.getKey(ApiKeyProvider.MUSICBRAINZ).orEmpty()
        val mbUserAgent = ApiKeyTester.formatMusicBrainzUserAgent(mbContact)
        val cacheArtKey = album?.id ?: currentTrack.albumId

        // 1. MusicBrainz recording lookup (works publicly with a proper User-Agent)
        runCatching {
            val q = buildString {
                append("recording:\"").append(currentTrack.title.replace("\"", "")).append("\"")
                if (artistName.isNotBlank()) {
                    append(" AND artist:\"").append(artistName.replace("\"", "")).append("\"")
                }
            }
            val resp = httpGet(
                "https://musicbrainz.org/ws/2/recording/?query=${enc(q)}&fmt=json&limit=3",
                mbUserAgent,
            )
            if (resp != null && resp.first in 200..299) {
                val recordings = json.parseToJsonElement(resp.second).jsonObject["recordings"]?.jsonArray
                val first = recordings?.firstOrNull()?.jsonObject
                if (first != null) {
                    val release = first["releases"]?.jsonArray?.firstOrNull()?.jsonObject
                    val releaseDate = release?.get("date")?.jsonPrimitive?.contentOrNull
                        ?: first["first-release-date"]?.jsonPrimitive?.contentOrNull
                    val parsedYear = releaseDate?.take(4)?.toIntOrNull()
                    if (newYear == null && parsedYear != null && parsedYear in 1900..2099) {
                        newYear = parsedYear
                        updates++
                    }
                    if (newGenre.isBlank()) {
                        val tag = first["tags"]?.jsonArray?.firstOrNull()?.jsonObject
                            ?.get("name")?.jsonPrimitive?.contentOrNull
                        if (!tag.isNullOrBlank()) {
                            newGenre = tag.replaceFirstChar { it.uppercaseChar() }
                            updates++
                        }
                    }
                    val releaseMbid = release?.get("id")?.jsonPrimitive?.contentOrNull
                    if (newArtUri.isNullOrBlank() && !releaseMbid.isNullOrBlank()) {
                        val coverUrl = "https://coverartarchive.org/release/$releaseMbid/front-500"
                        val cachedLocal = downloadAndVerifyArtwork(coverUrl, cacheArtKey, mbUserAgent)
                        if (cachedLocal != null) {
                            newArtUri = cachedLocal
                            updates++
                        }
                    }
                    sources += "MusicBrainz"
                }
            }
        }

        // 2. Discogs fallback / supplement (only when token is configured)
        val discogsToken = secretStore.getKey(ApiKeyProvider.DISCOGS)
        if (!discogsToken.isNullOrBlank() && (newYear == null || newGenre.isBlank() || newArtUri.isNullOrBlank())) {
            runCatching {
                val q = listOf(artistName, album?.title ?: currentTrack.title)
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                val resp = httpGet(
                    "https://api.discogs.com/database/search?type=release&per_page=3&q=${enc(q)}",
                    mbUserAgent,
                    extraHeaders = mapOf("Authorization" to "Discogs token=$discogsToken"),
                )
                if (resp != null && resp.first in 200..299) {
                    val result = json.parseToJsonElement(resp.second).jsonObject["results"]
                        ?.jsonArray?.firstOrNull()?.jsonObject
                    if (result != null) {
                        if (newYear == null) {
                            val yr = result["year"]?.jsonPrimitive?.intOrNull
                                ?: result["year"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                            if (yr != null && yr in 1900..2099) {
                                newYear = yr
                                updates++
                            }
                        }
                        if (newGenre.isBlank()) {
                            val genre = result["genre"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
                                ?: result["style"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
                            if (!genre.isNullOrBlank()) {
                                newGenre = genre
                                updates++
                            }
                        }
                        if (newArtUri.isNullOrBlank()) {
                            val cover = result["cover_image"]?.jsonPrimitive?.contentOrNull
                                ?: result["thumb"]?.jsonPrimitive?.contentOrNull
                            if (!cover.isNullOrBlank() && !cover.endsWith("spacer.gif")) {
                                val cachedLocal = downloadAndVerifyArtwork(cover, cacheArtKey, mbUserAgent)
                                if (cachedLocal != null) {
                                    newArtUri = cachedLocal
                                    updates++
                                }
                            }
                        }
                        sources += "Discogs"
                    }
                }
            }
        }

        val finalArt = currentTrack.artUri?.takeIf { it.isNotBlank() } ?: newArtUri
        if (updates > 0) {
            // Safe targeted UPDATE — never fires ON DELETE CASCADE!
            libraryDao.updateTrackMetadata(
                trackId = currentTrack.id,
                year = newYear,
                genre = newGenre,
                artUri = finalArt,
            )
            if (album != null) {
                val safeAlbumYear = album.year ?: newYear
                val safeAlbumArt = album.artUri?.takeIf { it.isNotBlank() } ?: newArtUri
                if (safeAlbumYear != album.year || safeAlbumArt != album.artUri) {
                    libraryDao.updateAlbumMetadata(
                        albumId = album.id,
                        year = safeAlbumYear,
                        artUri = safeAlbumArt,
                    )
                }
            }
            EnrichResult(
                success = true,
                message = "Updated $updates field(s) via ${sources.distinct().joinToString(" + ")}",
                updatedFields = updates,
            )
        } else if (sources.isNotEmpty()) {
            EnrichResult(true, "Checked ${sources.distinct().joinToString(" + ")} · metadata already complete", 0)
        } else {
            EnrichResult(false, "No match found (check internet or API keys)", 0)
        }
    }

    /**
     * Enriches an album and its tracks sequentially (respecting polite MusicBrainz rate limits).
     */
    suspend fun enrichAlbum(
        album: AlbumEntity,
        artistName: String,
        tracks: List<TrackEntity>,
    ): EnrichResult = withContext(Dispatchers.IO) {
        if (tracks.isEmpty()) return@withContext EnrichResult(false, "Album has no tracks")
        var totalUpdated = 0
        var latestAlbum = album
        val sampleTracks = tracks.take(15)
        for (track in sampleTracks) {
            val res = enrichTrackMetadata(track, artistName, latestAlbum)
            totalUpdated += res.updatedFields
            // Keep latestAlbum in sync so newly fetched artwork/year isn't re-fetched per track
            if (res.updatedFields > 0) {
                latestAlbum = libraryDao.getAllAlbumsOnce().firstOrNull { it.id == album.id } ?: latestAlbum
            }
        }
        EnrichResult(
            success = true,
            message = "Enriched ${sampleTracks.size} track(s) · $totalUpdated field(s) updated",
            updatedFields = totalUpdated,
        )
    }

    private fun downloadAndVerifyArtwork(
        urlStr: String,
        albumId: String,
        userAgent: String,
    ): String? = runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection)
        conn.requestMethod = "GET"
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 8_000
        conn.readTimeout = 8_000
        conn.setRequestProperty("User-Agent", userAgent)
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.size < 256) return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val target = File(artCacheDir, "${albumId}_enriched.jpg")
            target.writeBytes(bytes)
            Uri.fromFile(target).toString()
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun extractLrclibLyrics(rawJson: String): String? = runCatching {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        obj["syncedLyrics"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: obj["plainLyrics"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun httpGet(
        urlStr: String,
        userAgent: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Pair<Int, String>? = runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection)
        conn.requestMethod = "GET"
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 8_000
        conn.readTimeout = 8_000
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("User-Agent", userAgent)
        extraHeaders.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to body
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
