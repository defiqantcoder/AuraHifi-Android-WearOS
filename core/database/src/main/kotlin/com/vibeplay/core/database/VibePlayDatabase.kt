package com.vibeplay.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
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
    exportSchema = true,
)
abstract class VibePlayDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun playHistoryDao(): PlayHistoryDao
    abstract fun queueDao(): QueueDao

    companion object {
        const val DATABASE_NAME = "vibeplay_library.db"
        const val SCHEMA_VERSION = 1

        /**
         * Explicit Room schema migrations preserving user play history, playlists, and library data.
         * Never use `fallbackToDestructiveMigration()` here; add an explicit `Migration(n, n + 1)`
         * whenever [SCHEMA_VERSION] is bumped.
         */
        val MIGRATIONS: Array<Migration> = emptyArray()

        fun build(context: Context): VibePlayDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                VibePlayDatabase::class.java,
                DATABASE_NAME,
            )
                .addMigrations(*MIGRATIONS)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
