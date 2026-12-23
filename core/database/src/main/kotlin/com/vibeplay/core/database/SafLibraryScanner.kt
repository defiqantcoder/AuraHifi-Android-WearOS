package com.vibeplay.core.database

import android.content.Context
import android.media.AudioFormat
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.documentfile.provider.DocumentFile
import com.vibeplay.core.database.dao.LibraryDao
import com.vibeplay.core.database.entity.AlbumEntity
import com.vibeplay.core.database.entity.ArtistEntity
import com.vibeplay.core.database.entity.LibraryFolderEntity
import com.vibeplay.core.database.entity.TrackEntity
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class LibraryScanProgress(
    val isScanning: Boolean = false,
    val currentDirectory: String = "",
    val filesScanned: Int = 0,
    val tracksIndexed: Int = 0,
    val failedFiles: Int = 0,
    val errorMessage: String? = null,
)

/**
 * Deterministic LRU/size cache eviction helper for `cacheDir/artwork`.
 * Sorts files by `(lastModified ASC, name ASC)` and removes oldest entries until
 * total size <= [maxBytes] and file count <= [maxFiles].
 */
object ArtworkCacheEvictor {
    const val DEFAULT_MAX_BYTES: Long = 32L * 1024L * 1024L
    const val DEFAULT_MAX_FILES: Int = 500

    fun evictToLimit(
        cacheDir: File,
        maxBytes: Long = DEFAULT_MAX_BYTES,
        maxFiles: Int = DEFAULT_MAX_FILES,
    ): Int {
        val files = cacheDir.listFiles()?.filter { it.isFile } ?: return 0
        var totalBytes = files.sumOf { it.length().coerceAtLeast(0L) }
        var remainingCount = files.size
        if (totalBytes <= maxBytes && remainingCount <= maxFiles) return 0

        val sortedOldestFirst = files.sortedWith(
            compareBy<File> { it.lastModified() }.thenBy { it.name },
        )
        var evicted = 0
        for (file in sortedOldestFirst) {
            if (totalBytes <= maxBytes && remainingCount <= maxFiles) break
            val len = file.length().coerceAtLeast(0L)
            if (file.delete()) {
                totalBytes = (totalBytes - len).coerceAtLeast(0L)
                remainingCount--
                evicted++
            }
        }
        return evicted
    }
}

/**
 * Storage Access Framework (SAF) recursive folder scanner supporting:
 * FLAC, ALAC/M4A, WAV, MP3, OGG, and Opus, plus embedded & folder cover art caching.
 * Properly distinguishes `ALBUMARTIST` (on [AlbumEntity]) from track `ARTIST` (on [TrackEntity]).
 * Zero hardcoded demo tracks.
 */
class SafLibraryScanner(
    private val context: Context,
    private val libraryDao: LibraryDao,
) {
    companion object {
        val SUPPORTED_EXTENSIONS = setOf("flac", "alac", "m4a", "wav", "mp3", "ogg", "opus")
        private val FOLDER_ART_NAMES = setOf(
            "cover.jpg", "cover.jpeg", "cover.png", "cover.webp",
            "folder.jpg", "folder.jpeg", "folder.png",
            "front.jpg", "front.jpeg", "front.png",
            "album.jpg", "artwork.jpg",
        )

        /**
         * Extracts the primary/main artist name by stripping featured credits
         * (e.g. "Kendrick Lamar feat. SZA" -> "Kendrick Lamar", "Drake (ft. Future)" -> "Drake").
         */
        fun extractPrimaryArtist(raw: String): String {
            val cleaned = raw
                .replace(Regex("""\s*[\(\[]\s*(?:feat\.?|ft\.?|featuring|with|prod\.?)\b[^\)\]]*[\)\]]""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s+(?:feat\.?|ft\.?|featuring|with|prod\.?)\b.*$""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*[,;]\s*.*$"""), "")
                .trim()
            return cleaned.ifEmpty { raw.trim() }
        }
    }

    private val appContext = context.applicationContext
    private val artCacheDir = File(appContext.cacheDir, "artwork").apply { mkdirs() }

    private val _progress = MutableStateFlow(LibraryScanProgress())
    val progress: StateFlow<LibraryScanProgress> = _progress.asStateFlow()

    fun clearError() {
        val current = _progress.value
        if (current.errorMessage != null) {
            _progress.value = current.copy(errorMessage = null)
        }
    }

    /**
     * Re-scans all previously persisted SAF library folders to refresh tags such as
     * `ALBUMARTIST`, cover art, and aggregate counts without losing favorites, play counts,
     * playlists, or previously enriched metadata.
     */
    suspend fun rescanAllFolders(): Int = withContext(Dispatchers.IO) {
        val folders = libraryDao.getAllFoldersOnce()
        var total = 0
        var totalScanned = 0
        var totalFailed = 0
        val errors = mutableListOf<String>()

        for (folder in folders) {
            val treeUri = Uri.parse(folder.treeUri)
            val rootResult = runCatching { DocumentFile.fromTreeUri(appContext, treeUri) }
            val rootDoc = rootResult.getOrNull()
            if (rootResult.isFailure) {
                val err = rootResult.exceptionOrNull()
                errors += "${folder.displayName}: ${err?.message ?: err?.javaClass?.simpleName ?: "Permission denied"}"
                continue
            }
            if (rootDoc == null || !rootDoc.exists()) {
                libraryDao.deleteFolder(folder.id)
                errors += "${folder.displayName}: Folder no longer exists"
                continue
            }
            try {
                total += scanTreeUri(treeUri)
                val last = _progress.value
                totalScanned += last.filesScanned
                totalFailed += last.failedFiles
                last.errorMessage?.takeIf { it.isNotBlank() }?.let { errors += "${folder.displayName}: $it" }
            } catch (t: Throwable) {
                errors += "${folder.displayName}: ${t.message ?: t.javaClass.simpleName}"
            }
        }
        runCatching { pruneDeletedTracks(seenUris = emptySet()) }
            .onFailure { err -> errors += "Cleanup failed: ${err.message ?: err.javaClass.simpleName}" }
        runCatching { ArtworkCacheEvictor.evictToLimit(artCacheDir) }

        _progress.value = LibraryScanProgress(
            isScanning = false,
            currentDirectory = _progress.value.currentDirectory,
            filesScanned = totalScanned,
            tracksIndexed = total,
            failedFiles = totalFailed,
            errorMessage = errors.takeIf { it.isNotEmpty() }?.joinToString("; "),
        )
        total
    }

    suspend fun scanTreeUri(treeUri: Uri): Int = withContext(Dispatchers.IO) {
        val rootResult = runCatching { DocumentFile.fromTreeUri(appContext, treeUri) }
        val rootDoc = rootResult.getOrNull()
        if (rootResult.isFailure || rootDoc == null || !rootDoc.exists() || !rootDoc.canRead()) {
            val err = rootResult.exceptionOrNull()
            val message = err?.message
                ?: err?.javaClass?.simpleName
                ?: "Unable to read selected folder (check SAF permission)"
            _progress.value = LibraryScanProgress(
                isScanning = false,
                currentDirectory = treeUri.lastPathSegment.orEmpty(),
                errorMessage = message,
            )
            return@withContext 0
        }

        val folderDisplayName = rootDoc.name?.takeIf { it.isNotBlank() } ?: treeUri.lastPathSegment ?: "Music"
        val folderId = stableId("folder:$treeUri")
        val now = System.currentTimeMillis()

        libraryDao.upsertFolder(
            LibraryFolderEntity(
                id = folderId,
                treeUri = treeUri.toString(),
                displayName = folderDisplayName,
                watchEnabled = true,
                trackCount = 0,
                lastScannedAtMs = now,
            ),
        )

        _progress.value = LibraryScanProgress(
            isScanning = true,
            currentDirectory = folderDisplayName,
            filesScanned = 0,
            tracksIndexed = 0,
            failedFiles = 0,
            errorMessage = null,
        )

        // Preload existing rows so re-scans preserve user data & enriched artwork/tags
        val existingTracksByUri = libraryDao.getAllTracksOnce().associateBy { it.uri }
        val existingAlbumsById = libraryDao.getAllAlbumsOnce().associateBy { it.id }

        val artists = LinkedHashMap<String, ArtistEntity>()
        val albums = LinkedHashMap<String, AlbumEntity>()
        val tracks = mutableListOf<TrackEntity>()
        val seenUris = HashSet<String>()
        var filesVisited = 0
        var failedFiles = 0
        var firstError: String? = null

        fun recordError(detail: String) {
            failedFiles++
            if (firstError == null) {
                firstError = detail
            }
        }

        fun walk(dir: DocumentFile, dirName: String) {
            _progress.value = _progress.value.copy(currentDirectory = dirName)
            val children = runCatching { dir.listFiles() }.getOrElse { err ->
                recordError("$dirName: ${err.message ?: err.javaClass.simpleName}")
                return
            }
            val folderArtUri = children
                .firstOrNull { it.isFile && it.name?.lowercase() in FOLDER_ART_NAMES }
                ?.uri
                ?.toString()

            for (child in children) {
                if (child.isDirectory) {
                    walk(child, child.name ?: dirName)
                } else if (child.isFile) {
                    val fileName = child.name ?: continue
                    val ext = fileName.substringAfterLast('.', "").lowercase()
                    if (ext !in SUPPORTED_EXTENSIONS) continue

                    filesVisited++
                    val extracted = extractTrackMetadata(
                        uri = child.uri,
                        fileName = fileName,
                        ext = ext,
                        folderArtUri = folderArtUri,
                        addedAtMs = now,
                        existingTrack = existingTracksByUri[child.uri.toString()],
                        existingAlbums = existingAlbumsById,
                        onError = { errMsg -> recordError("$fileName: $errMsg") },
                    )
                    if (extracted != null) {
                        seenUris += child.uri.toString()
                        artists[extracted.trackArtist.id] = extracted.trackArtist
                        artists[extracted.albumArtist.id] = extracted.albumArtist

                        val prevAlbum = albums[extracted.album.id] ?: existingAlbumsById[extracted.album.id]
                        albums[extracted.album.id] = extracted.album.copy(
                            year = extracted.album.year ?: prevAlbum?.year,
                            artUri = extracted.album.artUri?.takeIf { it.isNotBlank() }
                                ?: prevAlbum?.artUri?.takeIf { it.isNotBlank() },
                        )
                        tracks += extracted.track
                    }
                    _progress.value = LibraryScanProgress(
                        isScanning = true,
                        currentDirectory = dirName,
                        filesScanned = filesVisited,
                        tracksIndexed = tracks.size,
                        failedFiles = failedFiles,
                        errorMessage = firstError,
                    )
                }
            }
        }

        try {
            walk(rootDoc, folderDisplayName)

            // Persist safely via @Upsert (ON CONFLICT DO UPDATE — zero CASCADE deletes)
            val allAlbumsMerged = LinkedHashMap(existingAlbumsById).apply { putAll(albums) }
            val albumCountsByArtist = allAlbumsMerged.values.groupingBy { it.artistId }.eachCount()
            val trackCountsByArtist = tracks.groupingBy { it.artistId }.eachCount()
            val trackCountsByAlbum = tracks.groupingBy { it.albumId }.eachCount()

            val finalArtists = artists.values.map { ar ->
                ar.copy(
                    albumCount = albumCountsByArtist[ar.id] ?: 0,
                    trackCount = trackCountsByArtist[ar.id] ?: 0,
                )
            }
            val finalAlbums = albums.values.map { al ->
                al.copy(trackCount = trackCountsByAlbum[al.id] ?: al.trackCount)
            }

            if (finalArtists.isNotEmpty()) libraryDao.upsertArtists(finalArtists)
            if (finalAlbums.isNotEmpty()) libraryDao.upsertAlbums(finalAlbums)
            if (tracks.isNotEmpty()) libraryDao.upsertTracks(tracks)

            // Prune deleted/orphaned SAF tracks while preserving intact tracks' favorites & history
            pruneDeletedTracks(seenUris)
            ArtworkCacheEvictor.evictToLimit(artCacheDir)

            libraryDao.upsertFolder(
                LibraryFolderEntity(
                    id = folderId,
                    treeUri = treeUri.toString(),
                    displayName = folderDisplayName,
                    watchEnabled = true,
                    trackCount = tracks.size,
                    lastScannedAtMs = System.currentTimeMillis(),
                ),
            )

            val summaryError = if (failedFiles > 0) {
                val sample = firstError?.let { " ($it)" }.orEmpty()
                "Skipped $failedFiles unreadable file(s)$sample"
            } else {
                null
            }
            _progress.value = LibraryScanProgress(
                isScanning = false,
                currentDirectory = folderDisplayName,
                filesScanned = filesVisited,
                tracksIndexed = tracks.size,
                failedFiles = failedFiles,
                errorMessage = summaryError,
            )
            tracks.size
        } catch (t: Throwable) {
            _progress.value = _progress.value.copy(
                isScanning = false,
                failedFiles = failedFiles,
                errorMessage = t.message ?: t.javaClass.simpleName,
            )
            0
        }
    }

    private data class ExtractedRecord(
        val trackArtist: ArtistEntity,
        val albumArtist: ArtistEntity,
        val album: AlbumEntity,
        val track: TrackEntity,
    )

    private fun extractTrackMetadata(
        uri: Uri,
        fileName: String,
        ext: String,
        folderArtUri: String?,
        addedAtMs: Long,
        existingTrack: TrackEntity?,
        existingAlbums: Map<String, AlbumEntity>,
        onError: (String) -> Unit = {},
    ): ExtractedRecord? {
        val retriever = MediaMetadataRetriever()
        val extractor = MediaExtractor()
        return try {
            retriever.setDataSource(appContext, uri)
            val fallbackTitle = fileName.substringBeforeLast('.')
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() } ?: fallbackTitle
            val rawTrackArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.trim()?.takeIf { it.isNotBlank() }
            val rawAlbumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                ?.trim()?.takeIf { it.isNotBlank() }

            val artistName = rawTrackArtist ?: rawAlbumArtist ?: "Unknown Artist"
            val albumArtistName = rawAlbumArtist?.let { extractPrimaryArtist(it) }
                ?: extractPrimaryArtist(artistName)
            val albumTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.trim()?.takeIf { it.isNotBlank() } ?: "Unknown Album"
            val genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
                ?.takeIf { it.isNotBlank() }
                ?: existingTrack?.genre.orEmpty()
            val year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                ?.take(4)?.toIntOrNull()
                ?: existingTrack?.year
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: existingTrack?.durationMs ?: 0L
            val trackNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
                ?.substringBefore('/')?.toIntOrNull()
            val discNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)
                ?.substringBefore('/')?.toIntOrNull()
            val bitrateKbps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                ?.toIntOrNull()?.div(1000)

            var sampleRateHz: Int? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull()
            } else {
                null
            }
            var bitDepth: Int? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull()
            } else {
                null
            }
            var channels: Int? = 2
            var codec = normalizeCodec(ext, null)

            runCatching {
                extractor.setDataSource(appContext, uri, null)
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        codec = normalizeCodec(ext, mime)
                        if (sampleRateHz == null && fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRateHz = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (bitDepth == null && fmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            bitDepth = pcmEncodingToBits(fmt.getInteger(MediaFormat.KEY_PCM_ENCODING))
                        }
                        break
                    }
                }
            }

            val trackArtistId = stableId("artist:${artistName.lowercase()}")
            val albumArtistId = stableId("artist:${albumArtistName.lowercase()}")
            // Key albums by albumArtistId so compilation / soundtrack tracks group into ONE album!
            val albumId = stableId("album:${albumArtistId}:${albumTitle.lowercase()}")
            val trackId = existingTrack?.id ?: stableId("track:$uri")

            // Cache embedded cover art or fall back to folder art, then any previously cached/enriched art
            val freshArt = cacheEmbeddedArtwork(albumId, retriever.embeddedPicture) ?: folderArtUri
            val preservedArt = existingTrack?.artUri?.takeIf { isArtworkReadable(it) }
                ?: existingAlbums[albumId]?.artUri?.takeIf { isArtworkReadable(it) }
            val artUri = freshArt ?: preservedArt

            ExtractedRecord(
                trackArtist = ArtistEntity(
                    id = trackArtistId,
                    name = artistName,
                    sortName = artistName.removePrefix("The ").removePrefix("the "),
                ),
                albumArtist = ArtistEntity(
                    id = albumArtistId,
                    name = albumArtistName,
                    sortName = albumArtistName.removePrefix("The ").removePrefix("the "),
                ),
                album = AlbumEntity(
                    id = albumId,
                    title = albumTitle,
                    artistId = albumArtistId,
                    year = year,
                    artUri = artUri,
                ),
                track = TrackEntity(
                    id = trackId,
                    uri = uri.toString(),
                    title = title,
                    artistId = trackArtistId,
                    albumId = albumId,
                    genre = genre,
                    year = year,
                    trackNumber = trackNumber,
                    discNumber = discNumber,
                    durationMs = durationMs,
                    sampleRateHz = sampleRateHz ?: existingTrack?.sampleRateHz ?: 44_100,
                    bitDepth = bitDepth ?: existingTrack?.bitDepth
                        ?: if (codec in setOf("FLAC", "ALAC", "WAV")) 16 else null,
                    codec = codec,
                    bitrateKbps = bitrateKbps ?: existingTrack?.bitrateKbps,
                    channels = channels ?: existingTrack?.channels ?: 2,
                    artUri = artUri,
                    bpm = existingTrack?.bpm,
                    danceability = existingTrack?.danceability,
                    energy = existingTrack?.energy,
                    musicalKey = existingTrack?.musicalKey,
                    musicalScale = existingTrack?.musicalScale,
                    camelotKey = existingTrack?.camelotKey,
                    replayGainTrackDb = existingTrack?.replayGainTrackDb,
                    isFavorite = existingTrack?.isFavorite ?: false,
                    playCount = existingTrack?.playCount ?: 0,
                    lastPlayedAtMs = existingTrack?.lastPlayedAtMs,
                    addedAtMs = existingTrack?.addedAtMs ?: addedAtMs,
                ),
            )
        } catch (t: Throwable) {
            onError(t.message ?: t.javaClass.simpleName)
            null
        } finally {
            runCatching { retriever.release() }
            runCatching { extractor.release() }
        }
    }

    private suspend fun pruneDeletedTracks(seenUris: Set<String>) {
        val existingTracks = libraryDao.getAllTracksOnce()
        val orphanIds = existingTracks
            .filter { track ->
                track.uri !in seenUris && !safUriExists(track.uri)
            }
            .map { it.id }
        if (orphanIds.isNotEmpty()) {
            orphanIds.chunked(250).forEach { batch ->
                libraryDao.deleteTracksByIds(batch)
            }
            libraryDao.deleteOrphanAlbums()
            libraryDao.deleteOrphanArtists()
        }
    }

    private fun safUriExists(uriString: String): Boolean = runCatching {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file") {
            uri.path?.let { File(it).exists() } ?: false
        } else {
            DocumentFile.fromSingleUri(appContext, uri)?.exists() == true
        }
    }.getOrDefault(false)

    private fun isArtworkReadable(artUri: String?): Boolean {
        if (artUri.isNullOrBlank()) return false
        if (artUri.startsWith("http://") || artUri.startsWith("https://")) return true
        return runCatching {
            val uri = Uri.parse(artUri)
            if (uri.scheme == "file") {
                val f = uri.path?.let { File(it) }
                f != null && f.exists() && f.length() > 128L
            } else {
                appContext.contentResolver.openInputStream(uri)?.use { it.read() != -1 } == true
            }
        }.getOrDefault(false)
    }

    private fun cacheEmbeddedArtwork(albumId: String, pictureBytes: ByteArray?): String? {
        if (pictureBytes == null || pictureBytes.isEmpty()) return null
        val target = File(artCacheDir, "$albumId.jpg")
        if (!target.exists() || target.length() == 0L) {
            runCatching { target.writeBytes(pictureBytes) }
        } else {
            runCatching { target.setLastModified(System.currentTimeMillis()) }
        }
        return if (target.exists() && target.length() > 0L) Uri.fromFile(target).toString() else null
    }

    private fun normalizeCodec(ext: String, mime: String?): String = when {
        mime?.contains("flac", ignoreCase = true) == true || ext == "flac" -> "FLAC"
        mime?.contains("alac", ignoreCase = true) == true || ext == "alac" -> "ALAC"
        mime?.contains("opus", ignoreCase = true) == true || ext == "opus" -> "OPUS"
        mime?.contains("vorbis", ignoreCase = true) == true || ext == "ogg" -> "OGG"
        mime?.contains("mpeg", ignoreCase = true) == true || ext == "mp3" -> "MP3"
        ext == "wav" -> "WAV"
        ext == "m4a" -> if (mime?.contains("mp4a", ignoreCase = true) == true) "AAC" else "ALAC"
        else -> ext.uppercase()
    }

    private fun pcmEncodingToBits(encoding: Int): Int? = when (encoding) {
        AudioFormat.ENCODING_PCM_8BIT -> 8
        AudioFormat.ENCODING_PCM_16BIT -> 16
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
        AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 32
        else -> null
    }

    private fun stableId(seed: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
