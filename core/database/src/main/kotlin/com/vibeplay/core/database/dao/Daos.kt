package com.vibeplay.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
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

@Dao
interface LibraryDao {
    @Query("SELECT * FROM tracks ORDER BY title COLLATE NOCASE ASC")
    fun observeAllTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE is_favorite = 1 ORDER BY title COLLATE NOCASE ASC")
    fun observeFavoriteTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE id IN (:trackIds)")
    suspend fun getTracksByIds(trackIds: List<String>): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE uri = :uri LIMIT 1")
    suspend fun getTrackByUri(uri: String): TrackEntity?

    @Query("SELECT * FROM tracks ORDER BY title COLLATE NOCASE ASC")
    suspend fun getAllTracksOnce(): List<TrackEntity>

    @Query("SELECT * FROM artists ORDER BY COALESCE(sort_name, name) COLLATE NOCASE ASC")
    suspend fun getAllArtistsOnce(): List<ArtistEntity>

    @Query("SELECT * FROM albums ORDER BY title COLLATE NOCASE ASC")
    suspend fun getAllAlbumsOnce(): List<AlbumEntity>

    @Query("SELECT * FROM tracks WHERE album_id = :albumId ORDER BY COALESCE(disc_number, 1) ASC, COALESCE(track_number, 0) ASC, title COLLATE NOCASE ASC")
    suspend fun getTracksByAlbumOnce(albumId: String): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE artist_id = :artistId ORDER BY title COLLATE NOCASE ASC")
    suspend fun getTracksByArtistOnce(artistId: String): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE is_favorite = 1 ORDER BY title COLLATE NOCASE ASC")
    suspend fun getFavoriteTracksOnce(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE id = :trackId LIMIT 1")
    suspend fun getTrackById(trackId: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE album_id = :albumId ORDER BY COALESCE(disc_number, 1) ASC, COALESCE(track_number, 0) ASC, title COLLATE NOCASE ASC")
    fun observeTracksByAlbum(albumId: String): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE artist_id = :artistId ORDER BY title COLLATE NOCASE ASC")
    fun observeTracksByArtist(artistId: String): Flow<List<TrackEntity>>

    @Query("SELECT * FROM artists ORDER BY COALESCE(sort_name, name) COLLATE NOCASE ASC")
    fun observeArtists(): Flow<List<ArtistEntity>>

    @Query("SELECT * FROM albums ORDER BY title COLLATE NOCASE ASC")
    fun observeAlbums(): Flow<List<AlbumEntity>>

    @Query("SELECT * FROM albums WHERE artist_id = :artistId ORDER BY COALESCE(year, 0) DESC, title COLLATE NOCASE ASC")
    fun observeAlbumsByArtist(artistId: String): Flow<List<AlbumEntity>>

    @Query("SELECT * FROM library_folders ORDER BY display_name COLLATE NOCASE ASC")
    fun observeFolders(): Flow<List<LibraryFolderEntity>>

    @Query("SELECT COUNT(*) FROM tracks")
    fun observeTrackCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertArtists(artists: List<ArtistEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAlbums(albums: List<AlbumEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTracks(tracks: List<TrackEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(folder: LibraryFolderEntity)

    @Query("DELETE FROM library_folders WHERE id = :folderId")
    suspend fun deleteFolder(folderId: String)

    @Query("UPDATE tracks SET is_favorite = :isFavorite WHERE id = :trackId")
    suspend fun setFavorite(trackId: String, isFavorite: Boolean)

    @Query("UPDATE tracks SET play_count = play_count + 1, last_played_at = :playedAtMs WHERE id = :trackId")
    suspend fun incrementPlayCount(trackId: String, playedAtMs: Long)

    @RawQuery
    suspend fun queryTrackIdsRaw(query: SupportSQLiteQuery): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLyricsCache(cache: LyricsCacheEntity)

    @Query("SELECT * FROM lyrics_cache WHERE track_id = :trackId LIMIT 1")
    suspend fun getLyricsCache(trackId: String): LyricsCacheEntity?
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY updated_at DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists WHERE is_smart = 1 ORDER BY updated_at DESC")
    fun observeSmartPlaylists(): Flow<List<PlaylistEntity>>

    @Query(
        """
        SELECT t.* FROM tracks t
        INNER JOIN playlist_entries pe ON pe.track_id = t.id
        WHERE pe.playlist_id = :playlistId
        ORDER BY pe.position ASC
        """,
    )
    fun observePlaylistTracks(playlistId: String): Flow<List<TrackEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylist(playlist: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: String)

    @Query("DELETE FROM playlist_entries WHERE playlist_id = :playlistId")
    suspend fun clearPlaylistEntries(playlistId: String)

    @Query("SELECT * FROM playlists ORDER BY updated_at DESC")
    suspend fun getAllPlaylistsOnce(): List<PlaylistEntity>

    @Query("SELECT * FROM playlists WHERE id = :playlistId LIMIT 1")
    suspend fun getPlaylistById(playlistId: String): PlaylistEntity?

    @Query(
        """
        SELECT t.* FROM tracks t
        INNER JOIN playlist_entries pe ON pe.track_id = t.id
        WHERE pe.playlist_id = :playlistId
        ORDER BY pe.position ASC
        """,
    )
    suspend fun getPlaylistTracksOnce(playlistId: String): List<TrackEntity>

    @Query("UPDATE playlists SET name = :newName, updated_at = :updatedAtMs WHERE id = :playlistId")
    suspend fun renamePlaylist(playlistId: String, newName: String, updatedAtMs: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistEntries(entries: List<PlaylistEntryEntity>)
}

@Dao
interface QueueDao {
    @Query("SELECT * FROM queue_entries ORDER BY position ASC")
    suspend fun getQueueEntries(): List<QueueEntryEntity>

    @Query("SELECT * FROM queue_entries ORDER BY position ASC")
    fun observeQueueEntries(): Flow<List<QueueEntryEntity>>

    @Query("DELETE FROM queue_entries")
    suspend fun clearQueueEntries()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQueueEntries(entries: List<QueueEntryEntity>)

    @Query("SELECT * FROM playback_snapshot WHERE id = 0 LIMIT 1")
    suspend fun getSnapshot(): PlaybackSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveSnapshot(snapshot: PlaybackSnapshotEntity)
}

@Dao
interface PlayHistoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: PlayHistoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<PlayHistoryEntity>)

    @Query(
        """
        SELECT * FROM play_history
        WHERE timestamp_ms BETWEEN :startMs AND :endMs
        ORDER BY timestamp_ms DESC
        """,
    )
    fun observeRange(startMs: Long, endMs: Long): Flow<List<PlayHistoryEntity>>

    @Query(
        """
        SELECT * FROM play_history
        WHERE timestamp_ms BETWEEN :startMs AND :endMs
        ORDER BY timestamp_ms DESC
        """,
    )
    suspend fun getRange(startMs: Long, endMs: Long): List<PlayHistoryEntity>

    @Query("SELECT COUNT(*) FROM play_history")
    suspend fun countAll(): Int

    @Query("DELETE FROM play_history")
    suspend fun clearAll()
}
