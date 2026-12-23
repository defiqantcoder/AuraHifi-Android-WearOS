package com.vibeplay.app.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import com.vibeplay.core.database.ArtworkCacheEvictor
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
 * Handles offline `.lrc` lyrics import, online lyrics fetching via lrclib.net,
 * and metadata/cover-art enrichment via MusicBrainz (+ Cover Art Archive), Discogs,
 * and iTunes Search fallback.
 *
 * Uses targeted SQL `UPDATE` queries (never `INSERT OR REPLACE`) and follows 301/302/303/307/308
 * cross-protocol redirects manually so Cover Art Archive artwork downloads reliably.
 */
class MetadataAndLyricsEnricher(
    private val context: Context,
    private val libraryDao: LibraryDao,
    private val secretStore: KeystoreSecretStore,
    private val addonRegistry: AddonRegistry = AddonRegistry(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val artCacheDir = File(context.applicationContext.cacheDir, "artwork").apply { mkdirs() }
    private val lyricsArtAddonIds = setOf(AddonRegistry.ID_LYRICS_ART)
    private val metadataAddonIds = setOf(AddonRegistry.ID_MUSICBRAINZ)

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
        val cleanArtist = stripFeaturedArtists(artistName)
        val cleanTitle = cleanTrackTitle(track.title)
        runCatching {
            val durSec = (track.durationMs / 1000L).coerceAtLeast(0L)
            val exactUrl = buildString {
                append("https://lrclib.net/api/get?track_name=")
                append(enc(cleanTitle))
                if (cleanArtist.isNotBlank()) {
                    append("&artist_name=").append(enc(cleanArtist))
                }
                if (albumTitle.isNotBlank()) {
                    append("&album_name=").append(enc(albumTitle))
                }
                if (durSec > 0L) {
                    append("&duration=").append(durSec)
                }
            }
            val body = httpGet(exactUrl, ua, allowedAddonIds = lyricsArtAddonIds)?.second
            var lyricText = body?.let { extractLrclibLyrics(it) }

            if (lyricText.isNullOrBlank()) {
                val query = listOf(cleanArtist, cleanTitle).filter { it.isNotBlank() }.joinToString(" ")
                val searchResp = httpGet(
                    "https://lrclib.net/api/search?q=${enc(query)}",
                    ua,
                    allowedAddonIds = lyricsArtAddonIds,
                )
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
     * MusicBrainz (+ Cover Art Archive), Discogs (if configured), and iTunes Search fallback.
     * Existing readable artwork and valid tags are NEVER overwritten.
     */
    suspend fun enrichTrackMetadata(
        track: TrackEntity,
        artistName: String,
        album: AlbumEntity?,
    ): EnrichResult = withContext(Dispatchers.IO) {
        val currentTrack = libraryDao.getTrackById(track.id) ?: track
        val existingValidTrackArt = currentTrack.artUri?.takeIf { isArtworkReadable(it) }
        val existingValidAlbumArt = album?.artUri?.takeIf { isArtworkReadable(it) }

        var newYear = currentTrack.year ?: album?.year
        var newGenre = currentTrack.genre
        var newArtUri = existingValidTrackArt ?: existingValidAlbumArt
        var updates = 0
        val sources = mutableListOf<String>()

        val cleanArtist = stripFeaturedArtists(artistName)
        val cleanTitle = cleanTrackTitle(currentTrack.title)
        val mbUserAgent = ApiKeyTester.formatMusicBrainzUserAgent(
            secretStore.getKey(ApiKeyProvider.MUSICBRAINZ).orEmpty(),
        )
        val cacheArtKey = album?.id ?: currentTrack.albumId

        // 1. MusicBrainz recording lookup (relaxed non-exact query avoids misses on remasters/feat.)
        runCatching {
            val q = buildString {
                append("recording:(").append(sanitizeLucene(cleanTitle)).append(")")
                if (cleanArtist.isNotBlank()) {
                    append(" AND artist:(").append(sanitizeLucene(cleanArtist)).append(")")
                }
            }
            val resp = httpGet(
                "https://musicbrainz.org/ws/2/recording/?query=${enc(q)}&fmt=json&limit=5",
                mbUserAgent,
                allowedAddonIds = metadataAddonIds,
            )
            if (resp != null && resp.first in 200..299) {
                val recordings = json.parseToJsonElement(resp.second).jsonObject["recordings"]?.jsonArray
                val first = recordings?.firstOrNull()?.jsonObject
                if (first != null) {
                    val releases = first["releases"]?.jsonArray
                    val firstRelease = releases?.firstOrNull()?.jsonObject
                    val releaseDate = firstRelease?.get("date")?.jsonPrimitive?.contentOrNull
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
                    if (newArtUri.isNullOrBlank() && releases != null) {
                        for (relEl in releases.take(3)) {
                            val mbid = relEl.jsonObject["id"]?.jsonPrimitive?.contentOrNull ?: continue
                            val cached = downloadAndVerifyArtwork(
                                "https://coverartarchive.org/release/$mbid/front-500",
                                cacheArtKey,
                                mbUserAgent,
                            )
                            if (cached != null) {
                                newArtUri = cached
                                updates++
                                break
                            }
                        }
                    }
                    sources += "MusicBrainz"
                }
            }
        }

        // 2. Discogs lookup (when token is configured)
        val discogsToken = secretStore.getKey(ApiKeyProvider.DISCOGS)
        if (!discogsToken.isNullOrBlank() && (newYear == null || newGenre.isBlank() || newArtUri.isNullOrBlank())) {
            val discogsHit = lookupDiscogs(
                artist = cleanArtist,
                title = album?.title?.takeIf { it.isNotBlank() && !it.equals("Unknown Album", true) } ?: cleanTitle,
                token = discogsToken,
                userAgent = mbUserAgent,
                cacheArtKey = cacheArtKey,
                needYear = newYear == null,
                needGenre = newGenre.isBlank(),
                needArt = newArtUri.isNullOrBlank(),
            )
            if (discogsHit != null) {
                if (newYear == null && discogsHit.year != null) { newYear = discogsHit.year; updates++ }
                if (newGenre.isBlank() && !discogsHit.genre.isNullOrBlank()) { newGenre = discogsHit.genre; updates++ }
                if (newArtUri.isNullOrBlank() && !discogsHit.artUri.isNullOrBlank()) { newArtUri = discogsHit.artUri; updates++ }
                sources += "Discogs"
            }
        }

        // 3. iTunes Search API fallback (fast, no API key required, high-res 600x600 album art + year + genre)
        if (newYear == null || newGenre.isBlank() || newArtUri.isNullOrBlank()) {
            val term = listOf(cleanArtist, album?.title?.takeIf { !it.equals("Unknown Album", true) } ?: cleanTitle)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            val itunesHit = lookupItunes(
                term = term,
                entity = "song",
                userAgent = mbUserAgent,
                cacheArtKey = cacheArtKey,
                needYear = newYear == null,
                needGenre = newGenre.isBlank(),
                needArt = newArtUri.isNullOrBlank(),
            )
            if (itunesHit != null) {
                if (newYear == null && itunesHit.year != null) { newYear = itunesHit.year; updates++ }
                if (newGenre.isBlank() && !itunesHit.genre.isNullOrBlank()) { newGenre = itunesHit.genre; updates++ }
                if (newArtUri.isNullOrBlank() && !itunesHit.artUri.isNullOrBlank()) { newArtUri = itunesHit.artUri; updates++ }
                sources += "iTunes"
            }
        }

        val finalArt = existingValidTrackArt ?: newArtUri ?: currentTrack.artUri
        val trackChanged = newYear != currentTrack.year ||
            newGenre != currentTrack.genre ||
            finalArt != currentTrack.artUri

        if (trackChanged || updates > 0) {
            libraryDao.updateTrackMetadata(
                trackId = currentTrack.id,
                year = newYear,
                genre = newGenre,
                artUri = finalArt,
            )
            if (album != null) {
                val safeAlbumYear = album.year ?: newYear
                val safeAlbumArt = existingValidAlbumArt ?: newArtUri ?: album.artUri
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
                message = "Updated metadata via ${sources.distinct().joinToString(" + ").ifBlank { "cache" }}",
                updatedFields = updates.coerceAtLeast(1),
            )
        } else if (sources.isNotEmpty()) {
            EnrichResult(true, "Checked ${sources.distinct().joinToString(" + ")} · metadata already complete", 0)
        } else {
            EnrichResult(false, "No match found (check internet connection)", 0)
        }
    }

    /**
     * Enriches an entire album in a single release-level lookup (MusicBrainz release + Cover Art Archive,
     * Discogs if configured, and iTunes album fallback) and propagates year, genre, and cover art to
     * the album and all tracks missing those fields — avoiding MusicBrainz 503 rate-limit storms.
     */
    suspend fun enrichAlbum(
        album: AlbumEntity,
        artistName: String,
        tracks: List<TrackEntity>,
    ): EnrichResult = withContext(Dispatchers.IO) {
        if (tracks.isEmpty()) return@withContext EnrichResult(false, "Album has no tracks")

        val cleanArtist = stripFeaturedArtists(artistName)
        val cleanAlbumTitle = cleanTrackTitle(album.title)
        val mbUserAgent = ApiKeyTester.formatMusicBrainzUserAgent(
            secretStore.getKey(ApiKeyProvider.MUSICBRAINZ).orEmpty(),
        )

        val existingValidAlbumArt = album.artUri?.takeIf { isArtworkReadable(it) }
            ?: tracks.firstNotNullOfOrNull { it.artUri?.takeIf { u -> isArtworkReadable(u) } }
        var resolvedYear = album.year ?: tracks.firstNotNullOfOrNull { it.year }
        var resolvedGenre = tracks.firstNotNullOfOrNull { it.genre.trim().takeIf { g -> g.isNotEmpty() } }.orEmpty()
        var resolvedArt = existingValidAlbumArt
        val sources = mutableListOf<String>()

        // 1. MusicBrainz release lookup (1 clean request instead of N per-track requests!)
        runCatching {
            val q = buildString {
                append("release:(").append(sanitizeLucene(cleanAlbumTitle)).append(")")
                if (cleanArtist.isNotBlank()) {
                    append(" AND artist:(").append(sanitizeLucene(cleanArtist)).append(")")
                }
            }
            val resp = httpGet(
                "https://musicbrainz.org/ws/2/release/?query=${enc(q)}&fmt=json&limit=5",
                mbUserAgent,
                allowedAddonIds = metadataAddonIds,
            )
            if (resp != null && resp.first in 200..299) {
                val releases = json.parseToJsonElement(resp.second).jsonObject["releases"]?.jsonArray
                if (releases != null && releases.isNotEmpty()) {
                    val first = releases.first().jsonObject
                    val parsedYear = first["date"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull()
                    if (resolvedYear == null && parsedYear != null && parsedYear in 1900..2099) {
                        resolvedYear = parsedYear
                    }
                    if (resolvedArt.isNullOrBlank()) {
                        for (relEl in releases.take(3)) {
                            val mbid = relEl.jsonObject["id"]?.jsonPrimitive?.contentOrNull ?: continue
                            val cached = downloadAndVerifyArtwork(
                                "https://coverartarchive.org/release/$mbid/front-500",
                                album.id,
                                mbUserAgent,
                            )
                            if (cached != null) {
                                resolvedArt = cached
                                break
                            }
                        }
                    }
                    sources += "MusicBrainz"
                }
            }
        }

        // 2. Discogs release lookup (when configured)
        val discogsToken = secretStore.getKey(ApiKeyProvider.DISCOGS)
        if (!discogsToken.isNullOrBlank() && (resolvedYear == null || resolvedGenre.isBlank() || resolvedArt.isNullOrBlank())) {
            val hit = lookupDiscogs(
                artist = cleanArtist,
                title = cleanAlbumTitle,
                token = discogsToken,
                userAgent = mbUserAgent,
                cacheArtKey = album.id,
                needYear = resolvedYear == null,
                needGenre = resolvedGenre.isBlank(),
                needArt = resolvedArt.isNullOrBlank(),
            )
            if (hit != null) {
                if (resolvedYear == null && hit.year != null) resolvedYear = hit.year
                if (resolvedGenre.isBlank() && !hit.genre.isNullOrBlank()) resolvedGenre = hit.genre
                if (resolvedArt.isNullOrBlank() && !hit.artUri.isNullOrBlank()) resolvedArt = hit.artUri
                sources += "Discogs"
            }
        }

        // 3. iTunes Album Search fallback (600x600 cover art + genre + year)
        if (resolvedYear == null || resolvedGenre.isBlank() || resolvedArt.isNullOrBlank()) {
            val term = listOf(cleanArtist, cleanAlbumTitle).filter { it.isNotBlank() }.joinToString(" ")
            val hit = lookupItunes(
                term = term,
                entity = "album",
                userAgent = mbUserAgent,
                cacheArtKey = album.id,
                needYear = resolvedYear == null,
                needGenre = resolvedGenre.isBlank(),
                needArt = resolvedArt.isNullOrBlank(),
            )
            if (hit != null) {
                if (resolvedYear == null && hit.year != null) resolvedYear = hit.year
                if (resolvedGenre.isBlank() && !hit.genre.isNullOrBlank()) resolvedGenre = hit.genre
                if (resolvedArt.isNullOrBlank() && !hit.artUri.isNullOrBlank()) resolvedArt = hit.artUri
                sources += "iTunes"
            }
        }

        var updatedTracks = 0
        var albumUpdated = false
        val finalAlbumYear = album.year ?: resolvedYear
        val finalAlbumArt = existingValidAlbumArt ?: resolvedArt ?: album.artUri
        if (finalAlbumYear != album.year || finalAlbumArt != album.artUri) {
            libraryDao.updateAlbumMetadata(album.id, finalAlbumYear, finalAlbumArt)
            albumUpdated = true
        }
        for (track in tracks) {
            val tYear = track.year ?: finalAlbumYear
            val tGenre = track.genre.ifBlank { resolvedGenre }
            val tArt = track.artUri?.takeIf { isArtworkReadable(it) } ?: finalAlbumArt
            if (tYear != track.year || tGenre != track.genre || tArt != track.artUri) {
                libraryDao.updateTrackMetadata(track.id, tYear, tGenre, tArt)
                updatedTracks++
            }
        }

        if (albumUpdated || updatedTracks > 0) {
            val srcLabel = sources.distinct().joinToString(" + ").ifBlank { "metadata" }
            EnrichResult(
                success = true,
                message = "Enriched album via $srcLabel ($updatedTracks track(s) updated)",
                updatedFields = updatedTracks + if (albumUpdated) 1 else 0,
            )
        } else if (sources.isNotEmpty()) {
            EnrichResult(true, "Checked ${sources.distinct().joinToString(" + ")} · album metadata already complete", 0)
        } else {
            EnrichResult(false, "No album match found (check internet connection)", 0)
        }
    }

    private data class LookupHit(
        val year: Int? = null,
        val genre: String? = null,
        val artUri: String? = null,
    )

    private fun lookupDiscogs(
        artist: String,
        title: String,
        token: String,
        userAgent: String,
        cacheArtKey: String,
        needYear: Boolean,
        needGenre: Boolean,
        needArt: Boolean,
    ): LookupHit? = runCatching {
        val q = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ")
        val resp = httpGet(
            "https://api.discogs.com/database/search?type=release&per_page=3&q=${enc(q)}",
            userAgent,
            allowedAddonIds = metadataAddonIds,
            extraHeaders = mapOf("Authorization" to "Discogs token=$token"),
        ) ?: return@runCatching null
        if (resp.first !in 200..299) return@runCatching null
        val result = json.parseToJsonElement(resp.second).jsonObject["results"]
            ?.jsonArray?.firstOrNull()?.jsonObject ?: return@runCatching null
        val yr = if (needYear) {
            (result["year"]?.jsonPrimitive?.intOrNull ?: result["year"]?.jsonPrimitive?.contentOrNull?.toIntOrNull())
                ?.takeIf { it in 1900..2099 }
        } else null
        val genre = if (needGenre) {
            result["genre"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
                ?: result["style"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
        } else null
        val art = if (needArt) {
            val cover = result["cover_image"]?.jsonPrimitive?.contentOrNull
                ?: result["thumb"]?.jsonPrimitive?.contentOrNull
            if (!cover.isNullOrBlank() && !cover.endsWith("spacer.gif")) {
                downloadAndVerifyArtwork(cover, cacheArtKey, userAgent)
            } else null
        } else null
        LookupHit(year = yr, genre = genre, artUri = art)
    }.getOrNull()

    private fun lookupItunes(
        term: String,
        entity: String,
        userAgent: String,
        cacheArtKey: String,
        needYear: Boolean,
        needGenre: Boolean,
        needArt: Boolean,
    ): LookupHit? = runCatching {
        if (term.isBlank()) return@runCatching null
        val resp = httpGet(
            "https://itunes.apple.com/search?media=music&entity=$entity&limit=3&term=${enc(term)}",
            userAgent,
            allowedAddonIds = metadataAddonIds,
        ) ?: return@runCatching null
        if (resp.first !in 200..299) return@runCatching null
        val result = json.parseToJsonElement(resp.second).jsonObject["results"]
            ?.jsonArray?.firstOrNull()?.jsonObject ?: return@runCatching null
        val yr = if (needYear) {
            result["releaseDate"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull()
                ?.takeIf { it in 1900..2099 }
        } else null
        val genre = if (needGenre) {
            result["primaryGenreName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        } else null
        val art = if (needArt) {
            val rawUrl = result["artworkUrl100"]?.jsonPrimitive?.contentOrNull
                ?: result["artworkUrl60"]?.jsonPrimitive?.contentOrNull
            val hiResUrl = rawUrl?.replace("100x100bb", "600x600bb")?.replace("60x60bb", "600x600bb")
            if (!hiResUrl.isNullOrBlank()) {
                downloadAndVerifyArtwork(hiResUrl, cacheArtKey, userAgent)
            } else null
        } else null
        LookupHit(year = yr, genre = genre, artUri = art)
    }.getOrNull()

    private fun isArtworkReadable(artUri: String?): Boolean {
        if (artUri.isNullOrBlank()) return false
        if (artUri.startsWith("http://") || artUri.startsWith("https://")) return true
        return runCatching {
            val uri = Uri.parse(artUri)
            if (uri.scheme == "file") {
                val f = uri.path?.let { File(it) }
                f != null && f.exists() && f.length() > 128L
            } else {
                context.contentResolver.openInputStream(uri)?.use { it.read() != -1 } == true
            }
        }.getOrDefault(false)
    }

    /**
     * Downloads an artwork URL while manually following 301/302/303/307/308 & cross-protocol redirects
     * (required for Cover Art Archive -> archive.org redirects), verifies it decodes as an image,
     * and stores it in `cacheDir/artwork/`.
     */
    private fun downloadAndVerifyArtwork(
        urlStr: String,
        albumId: String,
        userAgent: String,
    ): String? = runCatching {
        val bytes = fetchBytesFollowingRedirects(urlStr, userAgent) ?: return@runCatching null
        if (bytes.size < 256) return@runCatching null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        val target = writeAndPruneEnrichedArtwork(artCacheDir, albumId, bytes)
        ArtworkCacheEvictor.evictToLimit(artCacheDir)
        Uri.fromFile(target).toString()
    }.getOrNull()

    private fun fetchBytesFollowingRedirects(
        startUrl: String,
        userAgent: String,
        allowedAddonIds: Set<String> = lyricsArtAddonIds,
    ): ByteArray? {
        var currentUrl = validateOutboundUrl(startUrl, addonRegistry, allowedAddonIds) ?: return null
        for (hop in 0 until 6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection)
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 8_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Accept", "image/*,*/*")
            try {
                val code = conn.responseCode
                if (code in 200..299) {
                    return conn.inputStream.use { it.readBytes() }
                }
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location") ?: return null
                    currentUrl = resolveAndValidateRedirect(
                        currentUrl = currentUrl,
                        locationHeader = loc,
                        addonRegistry = addonRegistry,
                        allowedAddonIds = allowedAddonIds,
                    ) ?: return null
                    continue
                }
                return null
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun extractLrclibLyrics(rawJson: String): String? = runCatching {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        obj["syncedLyrics"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: obj["plainLyrics"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun httpGet(
        urlStr: String,
        userAgent: String,
        allowedAddonIds: Set<String>,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Pair<Int, String>? = runCatching {
        var currentUrl = validateOutboundUrl(urlStr, addonRegistry, allowedAddonIds)
            ?: return@runCatching null
        for (hop in 0 until 4) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection)
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", userAgent)
            extraHeaders.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            try {
                val code = conn.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location") ?: return@runCatching null
                    currentUrl = resolveAndValidateRedirect(
                        currentUrl = currentUrl,
                        locationHeader = loc,
                        addonRegistry = addonRegistry,
                        allowedAddonIds = allowedAddonIds,
                    ) ?: return@runCatching null
                    continue
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                return@runCatching code to body
            } finally {
                conn.disconnect()
            }
        }
        null
    }.getOrNull()

    private fun stripFeaturedArtists(raw: String): String {
        val cleaned = raw
            .replace(Regex("""\s*[\(\[]\s*(?:feat\.?|ft\.?|featuring|with|prod\.?)\b[^\)\]]*[\)\]]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+(?:feat\.?|ft\.?|featuring|prod\.?)\b.*$""", RegexOption.IGNORE_CASE), "")
            .trim()
        return cleaned.ifEmpty { raw.trim() }
    }

    private fun cleanTrackTitle(raw: String): String {
        val cleaned = raw
            .replace(Regex("""\s*[\(\[]\s*(?:feat\.?|ft\.?|featuring|remaster(?:ed)?|deluxe|bonus|explicit)[^\)\]]*[\)\]]""", RegexOption.IGNORE_CASE), "")
            .trim()
        return cleaned.ifEmpty { raw.trim() }
    }

    private fun sanitizeLucene(raw: String): String =
        raw.replace(Regex("""[+\-&|!(){}\[\]^"~*?:\\/]"""), " ").trim()

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        /**
         * Rejects cleartext `http://` (and any non-`https://` scheme) BEFORE checking
         * [AddonRegistry.isUrlAllowed] so outbound requests never downgrade or bypass TLS.
         */
        internal fun validateOutboundUrl(
            urlStr: String,
            addonRegistry: AddonRegistry,
            allowedAddonIds: Set<String>,
        ): String? {
            val trimmed = urlStr.trim()
            if (trimmed.startsWith("http://", ignoreCase = true) ||
                !trimmed.startsWith("https://", ignoreCase = true)
            ) {
                return null
            }
            return trimmed.takeIf { addonRegistry.isUrlAllowed(it, allowedAddonIds) }
        }

        /**
         * Resolves an HTTP redirect `Location` against [currentUrl], explicitly rejects any
         * cleartext `http://` (or non-HTTPS) redirect target before allowlist checks, and then
         * enforces [AddonRegistry.isUrlAllowed].
         */
        internal fun resolveAndValidateRedirect(
            currentUrl: String,
            locationHeader: String,
            addonRegistry: AddonRegistry,
            allowedAddonIds: Set<String>,
        ): String? {
            val rawLoc = locationHeader.trim()
            if (rawLoc.isEmpty() || rawLoc.startsWith("http://", ignoreCase = true)) {
                return null
            }
            val resolved = runCatching { URL(URL(currentUrl), rawLoc).toString() }.getOrNull()
                ?: return null
            return validateOutboundUrl(resolved, addonRegistry, allowedAddonIds)
        }

        /**
         * Stores enriched artwork for [albumId], reusing an existing `${albumId}_enriched_*.jpg`
         * when the image bytes are identical and pruning any older enriched cache files for that
         * album so repeated enrichments never accumulate orphaned JPEGs.
         */
        internal fun writeAndPruneEnrichedArtwork(
            artCacheDir: File,
            albumId: String,
            bytes: ByteArray,
            nowMs: Long = System.currentTimeMillis(),
        ): File {
            artCacheDir.mkdirs()
            val prefix = "${albumId}_enriched_"
            val existingForAlbum = artCacheDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith(prefix) && it.name.endsWith(".jpg") }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()

            val duplicate = existingForAlbum.firstOrNull { candidate ->
                candidate.length() == bytes.size.toLong() &&
                    runCatching { candidate.readBytes().contentEquals(bytes) }.getOrDefault(false)
            }
            if (duplicate != null) {
                runCatching { duplicate.setLastModified(nowMs) }
                existingForAlbum.forEach { old ->
                    if (old != duplicate) runCatching { old.delete() }
                }
                return duplicate
            }

            var target = File(artCacheDir, "${prefix}${nowMs}.jpg")
            var suffix = 1
            while (target.exists()) {
                target = File(artCacheDir, "${prefix}${nowMs}_${suffix++}.jpg")
            }
            target.writeBytes(bytes)
            existingForAlbum.forEach { old ->
                if (old != target) runCatching { old.delete() }
            }
            return target
        }
    }
}
