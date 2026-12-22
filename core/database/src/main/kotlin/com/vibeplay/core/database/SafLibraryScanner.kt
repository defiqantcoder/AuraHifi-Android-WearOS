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
    val errorMessage: String? = null,
)

/**
 * Storage Access Framework (SAF) recursive folder scanner supporting:
 * FLAC, ALAC/M4A, WAV, MP3, OGG, and Opus, plus embedded & folder cover art caching.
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
    }

    private val appContext = context.applicationContext
    private val artCacheDir = File(appContext.cacheDir, "artwork").apply { mkdirs() }

    private val _progress = MutableStateFlow(LibraryScanProgress())
    val progress: StateFlow<LibraryScanProgress> = _progress.asStateFlow()

    suspend fun scanTreeUri(treeUri: Uri): Int = withContext(Dispatchers.IO) {
        val rootDoc = DocumentFile.fromTreeUri(appContext, treeUri)
            ?: return@withContext 0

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
        )

        val artists = LinkedHashMap<String, ArtistEntity>()
        val albums = LinkedHashMap<String, AlbumEntity>()
        val tracks = mutableListOf<TrackEntity>()
        var filesVisited = 0

        fun walk(dir: DocumentFile, dirName: String) {
            _progress.value = _progress.value.copy(currentDirectory = dirName)
            val children = dir.listFiles()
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
                    val extracted = extractTrackMetadata(child.uri, fileName, ext, folderArtUri, now)
                    if (extracted != null) {
                        artists[extracted.artist.id] = extracted.artist
                        albums[extracted.album.id] = extracted.album
                        tracks += extracted.track
                    }
                    _progress.value = LibraryScanProgress(
                        isScanning = true,
                        currentDirectory = dirName,
                        filesScanned = filesVisited,
                        tracksIndexed = tracks.size,
                    )
                }
            }
        }

        try {
            walk(rootDoc, folderDisplayName)

            // Recompute artist & album aggregate counts
            val albumCountsByArtist = albums.values.groupingBy { it.artistId }.eachCount()
            val trackCountsByArtist = tracks.groupingBy { it.artistId }.eachCount()
            val trackCountsByAlbum = tracks.groupingBy { it.albumId }.eachCount()

            val finalArtists = artists.values.map { ar ->
                ar.copy(
                    albumCount = albumCountsByArtist[ar.id] ?: 0,
                    trackCount = trackCountsByArtist[ar.id] ?: 0,
                )
            }
            val finalAlbums = albums.values.map { al ->
                al.copy(trackCount = trackCountsByAlbum[al.id] ?: 0)
            }

            if (finalArtists.isNotEmpty()) libraryDao.upsertArtists(finalArtists)
            if (finalAlbums.isNotEmpty()) libraryDao.upsertAlbums(finalAlbums)
            if (tracks.isNotEmpty()) libraryDao.upsertTracks(tracks)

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

            _progress.value = LibraryScanProgress(
                isScanning = false,
                currentDirectory = folderDisplayName,
                filesScanned = filesVisited,
                tracksIndexed = tracks.size,
            )
            tracks.size
        } catch (t: Throwable) {
            _progress.value = _progress.value.copy(
                isScanning = false,
                errorMessage = t.message ?: "Scan error",
            )
            0
        }
    }

    private data class ExtractedRecord(
        val artist: ArtistEntity,
        val album: AlbumEntity,
        val track: TrackEntity,
    )

    private fun extractTrackMetadata(
        uri: Uri,
        fileName: String,
        ext: String,
        folderArtUri: String?,
        addedAtMs: Long,
    ): ExtractedRecord? {
        val retriever = MediaMetadataRetriever()
        val extractor = MediaExtractor()
        return try {
            retriever.setDataSource(appContext, uri)
            val fallbackTitle = fileName.substringBeforeLast('.')
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() } ?: fallbackTitle
            val artistName = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() }
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                    ?.takeIf { it.isNotBlank() }
                ?: "Unknown Artist"
            val albumTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.takeIf { it.isNotBlank() } ?: "Unknown Album"
            val genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE).orEmpty()
            val year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                ?.take(4)?.toIntOrNull()
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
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

            // Inspect MediaExtractor track format for accurate sample rate / bit depth / codec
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

            val artistId = stableId("artist:${artistName.lowercase()}")
            val albumId = stableId("album:${artistId}:${albumTitle.lowercase()}")
            val trackId = stableId("track:$uri")

            // Cache embedded cover art or fall back to folder cover art
            val artUri = cacheEmbeddedArtwork(albumId, retriever.embeddedPicture) ?: folderArtUri

            ExtractedRecord(
                artist = ArtistEntity(
                    id = artistId,
                    name = artistName,
                    sortName = artistName.removePrefix("The ").removePrefix("the "),
                ),
                album = AlbumEntity(
                    id = albumId,
                    title = albumTitle,
                    artistId = artistId,
                    year = year,
                    artUri = artUri,
                ),
                track = TrackEntity(
                    id = trackId,
                    uri = uri.toString(),
                    title = title,
                    artistId = artistId,
                    albumId = albumId,
                    genre = genre,
                    year = year,
                    trackNumber = trackNumber,
                    discNumber = discNumber,
                    durationMs = durationMs,
                    sampleRateHz = sampleRateHz ?: 44_100,
                    bitDepth = bitDepth ?: if (codec in setOf("FLAC", "ALAC", "WAV")) 16 else null,
                    codec = codec,
                    bitrateKbps = bitrateKbps,
                    channels = channels,
                    artUri = artUri,
                    addedAtMs = addedAtMs,
                ),
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
            runCatching { extractor.release() }
        }
    }

    private fun cacheEmbeddedArtwork(albumId: String, pictureBytes: ByteArray?): String? {
        if (pictureBytes == null || pictureBytes.isEmpty()) return null
        val target = File(artCacheDir, "$albumId.jpg")
        if (!target.exists() || target.length() == 0L) {
            runCatching { target.writeBytes(pictureBytes) }
        }
        return if (target.exists()) Uri.fromFile(target).toString() else null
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
