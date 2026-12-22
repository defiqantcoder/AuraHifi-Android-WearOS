package com.vibeplay.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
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

@Database(
    entities = [
        ArtistEntity::class,
        AlbumEntity::class,
        TrackEntity::class,
        PlaylistEntity::class,
        PlaylistEntryEntity::class,
        PlayHistoryEntity::class,
        LibraryFolderEntity::class,
        LyricsCacheEntity::class,
        QueueEntryEntity::class,
        PlaybackSnapshotEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class VibePlayDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun playHistoryDao(): PlayHistoryDao
    abstract fun queueDao(): QueueDao

    companion object {
        const val DATABASE_NAME = "vibeplay_library.db"

        fun build(context: Context): VibePlayDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                VibePlayDatabase::class.java,
                DATABASE_NAME,
            )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
