package com.vibeplay.app.data

import android.content.Context
import android.net.Uri
import com.vibeplay.core.database.dao.LibraryDao
import com.vibeplay.core.database.entity.AlbumEntity
import com.vibeplay.core.database.entity.LyricsCacheEntity
import com.vibeplay.core.database.entity.TrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class EnrichResult(
    val success: Boolean,
    val message: String,
    val updatedFields: Int = 0,
)

/**
 * Handles offline `.lrc` lyrics import, optional online lyrics fetching via lrclib.net,
 * and optional metadata/cover-art enrichment via MusicBrainz, Cover Art Archive, and Discogs.
 */
class MetadataAndLyricsEnricher(
    private val context: Context,
    private val libraryDao: LibraryDao,
    private val secretStore: KeystoreSecretStore,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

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
            var body = httpGet(exactUrl, ua)?.second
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
     */
    suspend fun enrichTrackMetadata(
        track: TrackEntity,
        artistName: String,
        album: AlbumEntity?,
    ): EnrichResult = withContext(Dispatchers.IO) {
        var newYear = track.year
        var newGenre = track.genre
        var newArtUri = track.artUri
        var updates = 0
        val sources = mutableListOf<String>()

        val mbContact = secretStore.getKey(ApiKeyProvider.MUSICBRAINZ).orEmpty()
        val mbUserAgent = ApiKeyTester.formatMusicBrainzUserAgent(mbContact)

        // 1. MusicBrainz recording lookup (works publicly with a proper User-Agent)
        runCatching {
            val q = buildString {
                append("recording:\"").append(track.title.replace("\"", "")).append("\"")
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
                        if (urlExists(coverUrl, mbUserAgent)) {
                            newArtUri = coverUrl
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
                val q = listOf(artistName, album?.title ?: track.title)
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
                                newArtUri = cover
                                updates++
                            }
                        }
                        sources += "Discogs"
                    }
                }
            }
        }

        if (updates > 0) {
            libraryDao.upsertTracks(
                listOf(
                    track.copy(
                        year = newYear,
                        genre = newGenre,
                        artUri = newArtUri,
                    ),
                ),
            )
            if (album != null && ((album.year == null && newYear != null) || (album.artUri.isNullOrBlank() && !newArtUri.isNullOrBlank()))) {
                libraryDao.upsertAlbums(
                    listOf(
                        album.copy(
                            year = album.year ?: newYear,
                            artUri = album.artUri ?: newArtUri,
                        ),
                    ),
                )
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
        val sampleTracks = tracks.take(15)
        for (track in sampleTracks) {
            val res = enrichTrackMetadata(track, artistName, album)
            totalUpdated += res.updatedFields
        }
        EnrichResult(
            success = true,
            message = "Enriched ${sampleTracks.size} track(s) · $totalUpdated field(s) updated",
            updatedFields = totalUpdated,
        )
    }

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

    private fun urlExists(urlStr: String, userAgent: String): Boolean = runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection)
        conn.requestMethod = "HEAD"
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        conn.setRequestProperty("User-Agent", userAgent)
        try {
            conn.responseCode in 200..399
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
