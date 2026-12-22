package com.vibeplay.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "artists",
    indices = [Index(value = ["name"])],
)
data class ArtistEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "sort_name")
    val sortName: String? = null,
    @ColumnInfo(name = "album_count")
    val albumCount: Int = 0,
    @ColumnInfo(name = "track_count")
    val trackCount: Int = 0,
)

@Entity(
    tableName = "albums",
    foreignKeys = [
        ForeignKey(
            entity = ArtistEntity::class,
            parentColumns = ["id"],
            childColumns = ["artist_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["title"]),
        Index(value = ["artist_id"]),
    ],
)
data class AlbumEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "artist_id")
    val artistId: String,
    @ColumnInfo(name = "year")
    val year: Int? = null,
    @ColumnInfo(name = "art_uri")
    val artUri: String? = null,
    @ColumnInfo(name = "track_count")
    val trackCount: Int = 0,
)

@Entity(
    tableName = "tracks",
    foreignKeys = [
        ForeignKey(
            entity = ArtistEntity::class,
            parentColumns = ["id"],
            childColumns = ["artist_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = AlbumEntity::class,
            parentColumns = ["id"],
            childColumns = ["album_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["artist_id"]),
        Index(value = ["album_id"]),
        Index(value = ["title"]),
        Index(value = ["bpm"]),
        Index(value = ["musical_key"]),
        Index(value = ["added_at"]),
    ],
)
data class TrackEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "uri")
    val uri: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "artist_id")
    val artistId: String,
    @ColumnInfo(name = "album_id")
    val albumId: String,
    @ColumnInfo(name = "genre")
    val genre: String = "",
    @ColumnInfo(name = "year")
    val year: Int? = null,
    @ColumnInfo(name = "track_number")
    val trackNumber: Int? = null,
    @ColumnInfo(name = "disc_number")
    val discNumber: Int? = null,
    @ColumnInfo(name = "duration_ms")
    val durationMs: Long,
    @ColumnInfo(name = "sample_rate_hz")
    val sampleRateHz: Int? = null,
    @ColumnInfo(name = "bit_depth")
    val bitDepth: Int? = null,
    @ColumnInfo(name = "codec")
    val codec: String? = null,
    @ColumnInfo(name = "bitrate_kbps")
    val bitrateKbps: Int? = null,
    @ColumnInfo(name = "channels")
    val channels: Int? = 2,
    @ColumnInfo(name = "is_dsd")
    val isDsd: Boolean = false,
    @ColumnInfo(name = "is_atmos")
    val isAtmos: Boolean = false,
    @ColumnInfo(name = "art_uri")
    val artUri: String? = null,
    @ColumnInfo(name = "bpm")
    val bpm: Float? = null,
    @ColumnInfo(name = "danceability")
    val danceability: Float? = null,
    @ColumnInfo(name = "energy")
    val energy: Float? = null,
    @ColumnInfo(name = "musical_key")
    val musicalKey: String? = null,
    @ColumnInfo(name = "musical_scale")
    val musicalScale: String? = null,
    @ColumnInfo(name = "camelot_key")
    val camelotKey: String? = null,
    @ColumnInfo(name = "replaygain_track_db")
    val replayGainTrackDb: Float? = null,
    @ColumnInfo(name = "is_favorite")
    val isFavorite: Boolean = false,
    @ColumnInfo(name = "play_count")
    val playCount: Int = 0,
    @ColumnInfo(name = "last_played_at")
    val lastPlayedAtMs: Long? = null,
    @ColumnInfo(name = "added_at")
    val addedAtMs: Long,
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "is_smart")
    val isSmart: Boolean = false,
    @ColumnInfo(name = "rule_json")
    val ruleJson: String? = null,
    @ColumnInfo(name = "natural_query")
    val naturalQuery: String? = null,
    @ColumnInfo(name = "updated_at")
    val updatedAtMs: Long,
)

@Entity(
    tableName = "playlist_entries",
    primaryKeys = ["playlist_id", "position"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlist_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["track_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["track_id"])],
)
data class PlaylistEntryEntity(
    @ColumnInfo(name = "playlist_id")
    val playlistId: String,
    @ColumnInfo(name = "track_id")
    val trackId: String,
    @ColumnInfo(name = "position")
    val position: Int,
)

@Entity(
    tableName = "play_history",
    foreignKeys = [
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["track_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["track_id"]),
        Index(value = ["timestamp_ms"]),
        Index(value = ["output_device_name"]),
    ],
)
data class PlayHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,
    @ColumnInfo(name = "track_id")
    val trackId: String,
    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long,
    @ColumnInfo(name = "duration_played_ms")
    val durationPlayedMs: Long,
    @ColumnInfo(name = "completed")
    val completed: Boolean,
    @ColumnInfo(name = "output_device_name")
    val outputDeviceName: String,
    @ColumnInfo(name = "transport_mode")
    val transportMode: String = "FALLBACK_AAUDIO",
)

@Entity(
    tableName = "library_folders",
    indices = [Index(value = ["tree_uri"], unique = true)],
)
data class LibraryFolderEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "tree_uri")
    val treeUri: String,
    @ColumnInfo(name = "display_name")
    val displayName: String,
    @ColumnInfo(name = "watch_enabled")
    val watchEnabled: Boolean = true,
    @ColumnInfo(name = "track_count")
    val trackCount: Int = 0,
    @ColumnInfo(name = "last_scanned_at")
    val lastScannedAtMs: Long? = null,
)

@Entity(tableName = "lyrics_cache")
data class LyricsCacheEntity(
    @PrimaryKey
    @ColumnInfo(name = "track_id")
    val trackId: String,
    @ColumnInfo(name = "source")
    val source: String,
    @ColumnInfo(name = "lines_json")
    val linesJson: String,
    @ColumnInfo(name = "updated_at")
    val updatedAtMs: Long,
)

@Entity(
    tableName = "queue_entries",
    indices = [Index(value = ["track_id"])],
)
data class QueueEntryEntity(
    @PrimaryKey
    @ColumnInfo(name = "position")
    val position: Int,
    @ColumnInfo(name = "track_id")
    val trackId: String,
)

@Entity(tableName = "playback_snapshot")
data class PlaybackSnapshotEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: Int = 0,
    @ColumnInfo(name = "current_index")
    val currentIndex: Int = -1,
    @ColumnInfo(name = "position_ms")
    val positionMs: Long = 0L,
    @ColumnInfo(name = "shuffle_enabled")
    val shuffleEnabled: Boolean = false,
    @ColumnInfo(name = "repeat_mode")
    val repeatMode: String = "OFF",
    @ColumnInfo(name = "updated_at")
    val updatedAtMs: Long = 0L,
)
