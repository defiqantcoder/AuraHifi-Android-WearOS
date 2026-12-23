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

    override suspend fun getPlaylistsPage(
        isSmart: Boolean,
        queryPattern: String?,
        limit: Int,
        offset: Int,
    ): List<PlaylistEntity> {
        val needle = queryPattern?.trim('%')?.lowercase()
        return playlists.values
            .filter { it.isSmart == isSmart && (needle.isNullOrEmpty() || it.name.lowercase().contains(needle)) }
            .sortedByDescending { it.updatedAtMs }
            .drop(offset.coerceAtLeast(0))
            .take(limit.coerceAtLeast(0))
    }

    override suspend fun countPlaylists(isSmart: Boolean, queryPattern: String?): Int {
        val needle = queryPattern?.trim('%')?.lowercase()
        return playlists.values.count {
            it.isSmart == isSmart && (needle.isNullOrEmpty() || it.name.lowercase().contains(needle))
        }
    }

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
    var insertCallCount: Int = 0
        private set
    var upsertCallCount: Int = 0
        private set
    var markCompletedCallCount: Int = 0
        private set

    override suspend fun insert(entry: PlayHistoryEntity): Long {
        insertCallCount++
        val id = if (entry.id > 0L) entry.id else nextId++
        require(!records.containsKey(id)) { "Duplicate primary key $id on insert" }
        records[id] = entry.copy(id = id)
        return id
    }

    override suspend fun upsert(entry: PlayHistoryEntity): Long {
        upsertCallCount++
        val id = if (entry.id > 0L) entry.id else nextId++
        val existed = records.containsKey(id)
        records[id] = entry.copy(id = id)
        return if (existed) -1L else id
    }

    override suspend fun markCompleted(
        entryId: Long,
        timestampMs: Long,
        durationPlayedMs: Long,
        outputDeviceName: String,
        transportMode: String,
    ) {
        markCompletedCallCount++
        val existing = records[entryId] ?: return
        records[entryId] = existing.copy(
            timestampMs = timestampMs,
            durationPlayedMs = durationPlayedMs,
            completed = true,
            outputDeviceName = outputDeviceName,
            transportMode = transportMode,
        )
    }

    override suspend fun insertAll(entries: List<PlayHistoryEntity>) {
        entries.forEach { upsert(it) }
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

    override suspend fun getArtistsByIds(artistIds: List<String>): List<ArtistEntity> =
        artistIds.mapNotNull { artists[it] }

    override suspend fun getTracksPage(queryPattern: String?, limit: Int, offset: Int): List<TrackEntity> {
        val needle = queryPattern?.trim('%')?.lowercase()
        return tracks.values
            .filter { t ->
                needle.isNullOrEmpty() ||
                    t.title.lowercase().contains(needle) ||
                    artists[t.artistId]?.name.orEmpty().lowercase().contains(needle)
            }
            .sortedBy { it.title.lowercase() }
            .drop(offset.coerceAtLeast(0))
            .take(limit.coerceAtLeast(0))
    }

    override suspend fun countTracks(queryPattern: String?): Int =
        getTracksPage(queryPattern, Int.MAX_VALUE, 0).size

    override suspend fun getFavoriteTracksPage(queryPattern: String?, limit: Int, offset: Int): List<TrackEntity> {
        val needle = queryPattern?.trim('%')?.lowercase()
        return tracks.values
            .filter { t ->
                t.isFavorite && (
                    needle.isNullOrEmpty() ||
                        t.title.lowercase().contains(needle) ||
                        artists[t.artistId]?.name.orEmpty().lowercase().contains(needle)
                    )
            }
            .sortedBy { it.title.lowercase() }
            .drop(offset.coerceAtLeast(0))
            .take(limit.coerceAtLeast(0))
    }

    override suspend fun countFavoriteTracks(queryPattern: String?): Int =
        getFavoriteTracksPage(queryPattern, Int.MAX_VALUE, 0).size

    override suspend fun getArtistsPage(queryPattern: String?, limit: Int, offset: Int): List<ArtistEntity> {
        val needle = queryPattern?.trim('%')?.lowercase()
        return artists.values
            .filter { needle.isNullOrEmpty() || it.name.lowercase().contains(needle) }
            .sortedBy { (it.sortName ?: it.name).lowercase() }
            .drop(offset.coerceAtLeast(0))
            .take(limit.coerceAtLeast(0))
    }

    override suspend fun countArtists(queryPattern: String?): Int =
        getArtistsPage(queryPattern, Int.MAX_VALUE, 0).size

    override suspend fun getAlbumsPage(
        artistId: String?,
        queryPattern: String?,
        limit: Int,
        offset: Int,
    ): List<AlbumEntity> {
        val needle = queryPattern?.trim('%')?.lowercase()
        return albums.values
            .filter { al ->
                (artistId == null || al.artistId == artistId) && (
                    needle.isNullOrEmpty() ||
                        al.title.lowercase().contains(needle) ||
                        artists[al.artistId]?.name.orEmpty().lowercase().contains(needle)
                    )
            }
            .sortedBy { it.title.lowercase() }
            .drop(offset.coerceAtLeast(0))
            .take(limit.coerceAtLeast(0))
    }

    override suspend fun countAlbums(artistId: String?, queryPattern: String?): Int =
        getAlbumsPage(artistId, queryPattern, Int.MAX_VALUE, 0).size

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

    override suspend fun getAllFoldersOnce(): List<LibraryFolderEntity> =
        folders.values.toList()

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

    override suspend fun updateTrackMetadata(trackId: String, year: Int?, genre: String, artUri: String?) {
        val existing = tracks[trackId] ?: return
        tracks[trackId] = existing.copy(year = year, genre = genre, artUri = artUri)
    }

    override suspend fun updateAlbumMetadata(albumId: String, year: Int?, artUri: String?) {
        val existing = albums[albumId] ?: return
        albums[albumId] = existing.copy(year = year, artUri = artUri)
    }

    override suspend fun deleteFolder(folderId: String) {
        folders.remove(folderId)
    }

    override suspend fun deleteTracksByIds(trackIds: List<String>) {
        trackIds.forEach { tracks.remove(it) }
    }

    override suspend fun deleteOrphanAlbums() {
        val activeAlbumIds = tracks.values.map { it.albumId }.toSet()
        albums.keys.retainAll(activeAlbumIds)
    }

    override suspend fun deleteOrphanArtists() {
        val activeArtistIds = tracks.values.map { it.artistId }.toSet() + albums.values.map { it.artistId }.toSet()
        artists.keys.retainAll(activeArtistIds)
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
