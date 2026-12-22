package com.vibeplay.core.database

import androidx.sqlite.db.SupportSQLiteQuery
import com.vibeplay.core.database.dao.LibraryDao
import com.vibeplay.core.database.dao.PlayHistoryDao
import com.vibeplay.core.database.dao.PlaylistDao
import com.vibeplay.core.database.dao.QueueDao
import com.vibeplay.core.database.entity.AlbumEntity
import com.vibeplay.core.database.entity.ArtistEntity
import com.vibeplay.core.database.entity.LibraryFolderEntity
import com.vibeplay.core.database.entity.LyricsCacheEntity
import com.vibeplay.core.database.entity.PlayHistoryEntity
import com.vibeplay.core.database.entity.PlaybackSnapshotEntity
import com.vibeplay.core.database.entity.PlaylistEntity
import com.vibeplay.core.database.entity.PlaylistEntryEntity
import com.vibeplay.core.database.entity.QueueEntryEntity
import com.vibeplay.core.database.entity.TrackEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

internal class FakeQueueDao : QueueDao {
    private val entriesFlow = MutableStateFlow<List<QueueEntryEntity>>(emptyList())
    var snapshot: PlaybackSnapshotEntity? = null
    var clearEntriesCallCount: Int = 0
        private set
    var saveSnapshotCallCount: Int = 0
        private set

    override suspend fun getQueueEntries(): List<QueueEntryEntity> =
        entriesFlow.value.sortedBy { it.position }

    override fun observeQueueEntries(): Flow<List<QueueEntryEntity>> = entriesFlow

    override suspend fun clearQueueEntries() {
        clearEntriesCallCount++
        entriesFlow.value = emptyList()
    }

    override suspend fun insertQueueEntries(entries: List<QueueEntryEntity>) {
        entriesFlow.value = entries.sortedBy { it.position }
    }

    override suspend fun getSnapshot(): PlaybackSnapshotEntity? = snapshot

    override suspend fun saveSnapshot(snapshot: PlaybackSnapshotEntity) {
        saveSnapshotCallCount++
        this.snapshot = snapshot
    }
}

internal class FakePlaylistDao(
    private val trackProvider: () -> Map<String, TrackEntity> = { emptyMap() },
) : PlaylistDao {
    val playlists = linkedMapOf<String, PlaylistEntity>()
    val entriesByPlaylist = linkedMapOf<String, MutableList<PlaylistEntryEntity>>()

    override fun observePlaylists(): Flow<List<PlaylistEntity>> =
        MutableStateFlow(playlists.values.sortedByDescending { it.updatedAtMs })

    override fun observeSmartPlaylists(): Flow<List<PlaylistEntity>> =
        MutableStateFlow(playlists.values.filter { it.isSmart }.sortedByDescending { it.updatedAtMs })

    override fun observePlaylistTracks(playlistId: String): Flow<List<TrackEntity>> =
        MutableStateFlow(tracksFor(playlistId))

    override suspend fun upsertPlaylist(playlist: PlaylistEntity) {
        playlists[playlist.id] = playlist
    }

    override suspend fun deletePlaylist(playlistId: String) {
        playlists.remove(playlistId)
        entriesByPlaylist.remove(playlistId)
    }

    override suspend fun clearPlaylistEntries(playlistId: String) {
        entriesByPlaylist.remove(playlistId)
    }

    override suspend fun getAllPlaylistsOnce(): List<PlaylistEntity> =
        playlists.values.sortedByDescending { it.updatedAtMs }

    override suspend fun getPlaylistById(playlistId: String): PlaylistEntity? =
        playlists[playlistId]

    override suspend fun getPlaylistTracksOnce(playlistId: String): List<TrackEntity> =
        tracksFor(playlistId)

    override suspend fun renamePlaylist(playlistId: String, newName: String, updatedAtMs: Long) {
        val existing = playlists[playlistId] ?: return
        playlists[playlistId] = existing.copy(name = newName, updatedAtMs = updatedAtMs)
    }

    override suspend fun insertPlaylistEntries(entries: List<PlaylistEntryEntity>) {
        for (entry in entries) {
            val list = entriesByPlaylist.getOrPut(entry.playlistId) { mutableListOf() }
            list.removeAll { it.position == entry.position }
            list.add(entry)
        }
    }

    private fun tracksFor(playlistId: String): List<TrackEntity> {
        val tracks = trackProvider()
        return entriesByPlaylist[playlistId]
            .orEmpty()
            .sortedBy { it.position }
            .mapNotNull { tracks[it.trackId] }
    }
}

internal class FakePlayHistoryDao : PlayHistoryDao {
    private var nextId = 1L
    val records = linkedMapOf<Long, PlayHistoryEntity>()

    override suspend fun insert(entry: PlayHistoryEntity): Long {
        val id = if (entry.id > 0L) entry.id else nextId++
        records[id] = entry.copy(id = id)
        return id
    }

    override suspend fun insertAll(entries: List<PlayHistoryEntity>) {
        entries.forEach { insert(it) }
    }

    override fun observeRange(startMs: Long, endMs: Long): Flow<List<PlayHistoryEntity>> =
        MutableStateFlow(records.values.filter { it.timestampMs in startMs..endMs }.sortedByDescending { it.timestampMs })

    override suspend fun getRange(startMs: Long, endMs: Long): List<PlayHistoryEntity> =
        records.values.filter { it.timestampMs in startMs..endMs }.sortedByDescending { it.timestampMs }

    override suspend fun countAll(): Int = records.size

    override suspend fun clearAll() {
        records.clear()
    }
}

internal class FakeLibraryDao : LibraryDao {
    val tracks = linkedMapOf<String, TrackEntity>()
    val artists = linkedMapOf<String, ArtistEntity>()
    val albums = linkedMapOf<String, AlbumEntity>()
    val folders = linkedMapOf<String, LibraryFolderEntity>()
    val lyricsCache = linkedMapOf<String, LyricsCacheEntity>()
    val playCountIncrements = mutableListOf<Pair<String, Long>>()

    override fun observeAllTracks(): Flow<List<TrackEntity>> =
        MutableStateFlow(tracks.values.sortedBy { it.title.lowercase() })

    override fun observeFavoriteTracks(): Flow<List<TrackEntity>> =
        MutableStateFlow(tracks.values.filter { it.isFavorite }.sortedBy { it.title.lowercase() })

    override suspend fun getTracksByIds(trackIds: List<String>): List<TrackEntity> =
        trackIds.mapNotNull { tracks[it] }

    override suspend fun getTrackByUri(uri: String): TrackEntity? =
        tracks.values.firstOrNull { it.uri == uri }

    override suspend fun getAllTracksOnce(): List<TrackEntity> =
        tracks.values.sortedBy { it.title.lowercase() }

    override suspend fun getAllArtistsOnce(): List<ArtistEntity> =
        artists.values.sortedBy { (it.sortName ?: it.name).lowercase() }

    override suspend fun getAllAlbumsOnce(): List<AlbumEntity> =
        albums.values.sortedBy { it.title.lowercase() }

    override suspend fun getTracksByAlbumOnce(albumId: String): List<TrackEntity> =
        tracks.values.filter { it.albumId == albumId }

    override suspend fun getTracksByArtistOnce(artistId: String): List<TrackEntity> =
        tracks.values.filter { it.artistId == artistId }

    override suspend fun getFavoriteTracksOnce(): List<TrackEntity> =
        tracks.values.filter { it.isFavorite }

    override suspend fun getTrackById(trackId: String): TrackEntity? = tracks[trackId]

    override fun observeTracksByAlbum(albumId: String): Flow<List<TrackEntity>> =
        MutableStateFlow(tracks.values.filter { it.albumId == albumId })

    override fun observeTracksByArtist(artistId: String): Flow<List<TrackEntity>> =
        MutableStateFlow(tracks.values.filter { it.artistId == artistId })

    override fun observeArtists(): Flow<List<ArtistEntity>> =
        MutableStateFlow(artists.values.toList())

    override fun observeAlbums(): Flow<List<AlbumEntity>> =
        MutableStateFlow(albums.values.toList())

    override fun observeAlbumsByArtist(artistId: String): Flow<List<AlbumEntity>> =
        MutableStateFlow(albums.values.filter { it.artistId == artistId })

    override fun observeFolders(): Flow<List<LibraryFolderEntity>> =
        MutableStateFlow(folders.values.toList())

    override fun observeTrackCount(): Flow<Int> =
        observeAllTracks().map { it.size }

    override suspend fun upsertArtists(artists: List<ArtistEntity>) {
        artists.forEach { this.artists[it.id] = it }
    }

    override suspend fun upsertAlbums(albums: List<AlbumEntity>) {
        albums.forEach { this.albums[it.id] = it }
    }

    override suspend fun upsertTracks(tracks: List<TrackEntity>) {
        tracks.forEach { this.tracks[it.id] = it }
    }

    override suspend fun upsertFolder(folder: LibraryFolderEntity) {
        folders[folder.id] = folder
    }

    override suspend fun deleteFolder(folderId: String) {
        folders.remove(folderId)
    }

    override suspend fun setFavorite(trackId: String, isFavorite: Boolean) {
        val existing = tracks[trackId] ?: return
        tracks[trackId] = existing.copy(isFavorite = isFavorite)
    }

    override suspend fun incrementPlayCount(trackId: String, playedAtMs: Long) {
        playCountIncrements += trackId to playedAtMs
        val existing = tracks[trackId] ?: return
        tracks[trackId] = existing.copy(
            playCount = existing.playCount + 1,
            lastPlayedAtMs = playedAtMs,
        )
    }

    override suspend fun queryTrackIdsRaw(query: SupportSQLiteQuery): List<String> = emptyList()

    override suspend fun upsertLyricsCache(cache: LyricsCacheEntity) {
        lyricsCache[cache.trackId] = cache
    }

    override suspend fun getLyricsCache(trackId: String): LyricsCacheEntity? =
        lyricsCache[trackId]
}
