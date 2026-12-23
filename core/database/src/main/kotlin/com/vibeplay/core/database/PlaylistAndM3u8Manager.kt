package com.vibeplay.core.database

import com.vibeplay.core.database.dao.LibraryDao
import com.vibeplay.core.database.dao.PlaylistDao
import com.vibeplay.core.database.entity.PlaylistEntity
import com.vibeplay.core.database.entity.PlaylistEntryEntity
import com.vibeplay.core.model.Track
import java.util.UUID

/**
 * Standard M3U8 (`#EXTM3U` / `#EXTINF`) serializer and parser for playlist import & export.
 */
object M3u8Codec {

    data class M3u8Entry(
        val durationSeconds: Int,
        val displayTitle: String,
        val location: String,
    )

    fun export(tracks: List<Track>): String = buildString {
        appendLine("#EXTM3U")
        for (track in tracks) {
            val sec = (track.durationMs / 1000L).toInt().coerceAtLeast(0)
            val label = if (track.artistName.isNotBlank()) {
                "${track.artistName} - ${track.title}"
            } else {
                track.title
            }
            appendLine("#EXTINF:$sec,$label")
            appendLine(track.uri)
        }
    }

    fun parse(content: String): List<M3u8Entry> {
        val entries = mutableListOf<M3u8Entry>()
        var pendingDuration = -1
        var pendingTitle = ""

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.equals("#EXTM3U", ignoreCase = true)) continue
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                val body = line.substringAfter(':')
                pendingDuration = body.substringBefore(',').trim().toIntOrNull() ?: -1
                pendingTitle = body.substringAfter(',', "").trim()
            } else if (!line.startsWith("#")) {
                entries += M3u8Entry(
                    durationSeconds = pendingDuration,
                    displayTitle = pendingTitle,
                    location = line,
                )
                pendingDuration = -1
                pendingTitle = ""
            }
        }
        return entries
    }
}

/**
 * Manual playlist CRUD (create, rename, delete, reorder), favorites toggling, and M3U8 import/export.
 */
class PlaylistManager(
    private val playlistDao: PlaylistDao,
    private val libraryDao: LibraryDao,
) {
    suspend fun createPlaylist(name: String, initialTrackIds: List<String> = emptyList()): String {
        val id = "pl-${UUID.randomUUID()}"
        val now = System.currentTimeMillis()
        playlistDao.upsertPlaylist(
            PlaylistEntity(id = id, name = name.trim(), isSmart = false, updatedAtMs = now),
        )
        if (initialTrackIds.isNotEmpty()) {
            playlistDao.insertPlaylistEntries(
                initialTrackIds.mapIndexed { idx, tid ->
                    PlaylistEntryEntity(playlistId = id, trackId = tid, position = idx)
                },
            )
        }
        return id
    }

    suspend fun renamePlaylist(playlistId: String, newName: String) {
        if (newName.isBlank()) return
        playlistDao.renamePlaylist(playlistId, newName.trim(), System.currentTimeMillis())
    }

    suspend fun deletePlaylist(playlistId: String) {
        playlistDao.deletePlaylist(playlistId)
    }

    suspend fun setPlaylistTracks(playlistId: String, orderedTrackIds: List<String>) {
        playlistDao.clearPlaylistEntries(playlistId)
        if (orderedTrackIds.isNotEmpty()) {
            playlistDao.insertPlaylistEntries(
                orderedTrackIds.mapIndexed { idx, tid ->
                    PlaylistEntryEntity(playlistId = playlistId, trackId = tid, position = idx)
                },
            )
        }
        playlistDao.getPlaylistById(playlistId)?.let { existing ->
            playlistDao.upsertPlaylist(existing.copy(updatedAtMs = System.currentTimeMillis()))
        }
    }

    suspend fun reorderPlaylistTrack(playlistId: String, fromIndex: Int, toIndex: Int) {
        val current = playlistDao.getPlaylistTracksOnce(playlistId).map { it.id }.toMutableList()
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) return
        val moved = current.removeAt(fromIndex)
        current.add(toIndex, moved)
        setPlaylistTracks(playlistId, current)
    }

    suspend fun removeTrackAt(playlistId: String, index: Int) {
        val current = playlistDao.getPlaylistTracksOnce(playlistId).map { it.id }.toMutableList()
        if (index !in current.indices) return
        current.removeAt(index)
        setPlaylistTracks(playlistId, current)
    }

    suspend fun toggleFavorite(trackId: String): Boolean {
        val track = libraryDao.getTrackById(trackId) ?: return false
        val next = !track.isFavorite
        libraryDao.setFavorite(trackId, next)
        return next
    }

    suspend fun exportPlaylistToM3u8(playlistId: String): String {
        val artistsById = libraryDao.getAllArtistsOnce().associateBy { it.id }
        val albumsById = libraryDao.getAllAlbumsOnce().associateBy { it.id }
        val tracks = playlistDao.getPlaylistTracksOnce(playlistId).map { entity ->
            entity.toDomain(
                artistName = artistsById[entity.artistId]?.name.orEmpty(),
                albumTitle = albumsById[entity.albumId]?.title.orEmpty(),
            )
        }
        return M3u8Codec.export(tracks)
    }

    suspend fun importPlaylistFromM3u8(name: String, m3u8Content: String): String {
        val parsed = M3u8Codec.parse(m3u8Content)
        val allTracks = libraryDao.getAllTracksOnce()
        val matchedIds = parsed.mapNotNull { entry ->
            allTracks.firstOrNull { it.uri == entry.location }?.id
                ?: allTracks.firstOrNull {
                    entry.location.substringAfterLast('/').equals(
                        it.uri.substringAfterLast('/'),
                        ignoreCase = true,
                    )
                }?.id
        }
        return createPlaylist(name, matchedIds)
    }
}
