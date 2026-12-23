package com.vibeplay.core.database

import com.vibeplay.core.database.entity.TrackEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistManagerTest {

    @Test
    fun reorderAndRemoveTrack_persistUpdatedOrder() = runTest {
        val libDao = FakeLibraryDao()
        listOf("t1", "t2", "t3").forEach { id ->
            libDao.tracks[id] = TrackEntity(
                id = id,
                uri = "content://music/$id.flac",
                title = id,
                artistId = "ar1",
                albumId = "al1",
                durationMs = 180_000L,
                addedAtMs = 1L,
            )
        }
        val plDao = FakePlaylistDao(trackProvider = { libDao.tracks })
        val manager = PlaylistManager(plDao, libDao)

        val pid = manager.createPlaylist("Manual Mix", listOf("t1", "t2", "t3"))
        manager.reorderPlaylistTrack(pid, fromIndex = 2, toIndex = 0)
        assertEquals(listOf("t3", "t1", "t2"), plDao.getPlaylistTracksOnce(pid).map { it.id })

        manager.removeTrackAt(pid, index = 1)
        assertEquals(listOf("t3", "t2"), plDao.getPlaylistTracksOnce(pid).map { it.id })
    }
}
