package com.vibeplay.core.database

import com.vibeplay.core.database.entity.PlaybackSnapshotEntity
import com.vibeplay.core.database.entity.QueueEntryEntity
import com.vibeplay.core.model.RepeatMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueManagerTest {

    @Test
    fun setQueue_playNext_and_addToQueue_updateStateAndPersist() = runTest {
        val queueDao = FakeQueueDao()
        val manager = QueueManager(queueDao = queueDao)

        manager.setQueue(listOf("t1", "t2", "t3"), startIndex = 1)
        assertEquals(listOf("t1", "t2", "t3"), manager.state.value.trackIds)
        assertEquals(1, manager.state.value.currentIndex)
        assertEquals("t2", manager.state.value.currentTrackId)

        // Play Next inserts right after currentIndex (1 -> index 2).
        manager.playNext("t-next")
        assertEquals(listOf("t1", "t2", "t-next", "t3"), manager.state.value.trackIds)
        assertEquals(1, manager.state.value.currentIndex)
        assertEquals("t-next", manager.state.value.nextTrackId)

        // Add to Queue appends at end.
        manager.addToQueue(listOf("t4", "t5"))
        assertEquals(listOf("t1", "t2", "t-next", "t3", "t4", "t5"), manager.state.value.trackIds)
        assertEquals(1, manager.state.value.currentIndex)

        // Persisted entries match in-memory queue.
        assertEquals(
            listOf("t1", "t2", "t-next", "t3", "t4", "t5"),
            queueDao.getQueueEntries().map { it.trackId },
        )
        assertEquals(1, queueDao.getSnapshot()?.currentIndex)
    }

    @Test
    fun playNext_and_addToQueue_onEmptyQueueInitializeCurrentIndex() = runTest {
        val manager = QueueManager(queueDao = FakeQueueDao())

        manager.playNext("t1")
        assertEquals(listOf("t1"), manager.state.value.trackIds)
        assertEquals(0, manager.state.value.currentIndex)

        manager.clearQueue()
        assertTrue(manager.state.value.trackIds.isEmpty())
        assertEquals(-1, manager.state.value.currentIndex)

        manager.addToQueue(listOf("t2", "t3"))
        assertEquals(listOf("t2", "t3"), manager.state.value.trackIds)
        assertEquals(0, manager.state.value.currentIndex)
    }

    @Test
    fun removeAt_adjustsCurrentIndexAccurately() = runTest {
        val manager = QueueManager(queueDao = FakeQueueDao())
        manager.setQueue(listOf("t0", "t1", "t2", "t3"), startIndex = 2)

        // Remove before currentIndex -> decrements currentIndex.
        manager.removeAt(0)
        assertEquals(listOf("t1", "t2", "t3"), manager.state.value.trackIds)
        assertEquals(1, manager.state.value.currentIndex)
        assertEquals("t2", manager.state.value.currentTrackId)

        // Remove after currentIndex -> preserves currentIndex.
        manager.removeAt(2)
        assertEquals(listOf("t1", "t2"), manager.state.value.trackIds)
        assertEquals(1, manager.state.value.currentIndex)

        // Remove currentIndex at end -> clamps to new lastIndex.
        manager.removeAt(1)
        assertEquals(listOf("t1"), manager.state.value.trackIds)
        assertEquals(0, manager.state.value.currentIndex)

        // Remove last remaining track -> currentIndex becomes -1.
        manager.removeAt(0)
        assertTrue(manager.state.value.trackIds.isEmpty())
        assertEquals(-1, manager.state.value.currentIndex)
    }

    @Test
    fun reorder_tracksCurrentIndexAcrossAllMoveDirections() = runTest {
        val manager = QueueManager(queueDao = FakeQueueDao())
        manager.setQueue(listOf("t0", "t1", "t2", "t3"), startIndex = 1)

        // Move current item from 1 -> 3.
        manager.reorder(1, 3)
        assertEquals(listOf("t0", "t2", "t3", "t1"), manager.state.value.trackIds)
        assertEquals(3, manager.state.value.currentIndex)
        assertEquals("t1", manager.state.value.currentTrackId)

        // Move item from before current (0) to after/at current (3) -> currentIndex decrements.
        manager.reorder(0, 3)
        assertEquals(listOf("t2", "t3", "t1", "t0"), manager.state.value.trackIds)
        assertEquals(2, manager.state.value.currentIndex)
        assertEquals("t1", manager.state.value.currentTrackId)

        // Move item from after current (3) to before current (0) -> currentIndex increments.
        manager.reorder(3, 0)
        assertEquals(listOf("t0", "t2", "t3", "t1"), manager.state.value.trackIds)
        assertEquals(3, manager.state.value.currentIndex)
        assertEquals("t1", manager.state.value.currentTrackId)
    }

    @Test
    fun shuffle_keepsCurrentTrackAtFrontAndPreservesAllTracks() = runTest {
        val manager = QueueManager(queueDao = FakeQueueDao())
        val initial = listOf("t0", "t1", "t2", "t3", "t4", "t5")
        manager.setQueue(initial, startIndex = 2)

        val enabled = manager.toggleShuffle()
        assertTrue(enabled)
        assertTrue(manager.state.value.shuffleEnabled)
        assertEquals(0, manager.state.value.currentIndex)
        assertEquals("t2", manager.state.value.currentTrackId)
        assertEquals(initial.toSet(), manager.state.value.trackIds.toSet())
        assertEquals(initial.size, manager.state.value.trackIds.size)

        val disabled = manager.toggleShuffle()
        assertFalse(disabled)
        assertFalse(manager.state.value.shuffleEnabled)
    }

    @Test
    fun repeatModes_governAdvanceNextAndStepPrevious() = runTest {
        val manager = QueueManager(queueDao = FakeQueueDao())
        manager.setQueue(listOf("t0", "t1"), startIndex = 0)

        // RepeatMode.OFF
        assertEquals(RepeatMode.OFF, manager.state.value.repeatMode)
        assertEquals("t1", manager.advanceNext())
        assertNull(manager.state.value.nextTrackId)
        assertNull(manager.advanceNext())
        assertEquals(1, manager.state.value.currentIndex)
        assertEquals("t0", manager.stepPrevious())
        assertEquals("t0", manager.stepPrevious()) // stays at 0 when OFF

        // Cycle OFF -> ALL
        assertEquals(RepeatMode.ALL, manager.cycleRepeatMode())
        assertEquals("t1", manager.stepPrevious()) // wraps from 0 -> lastIndex
        assertEquals("t0", manager.state.value.nextTrackId)
        assertEquals("t0", manager.advanceNext()) // wraps from lastIndex -> 0

        // Cycle ALL -> ONE
        assertEquals(RepeatMode.ONE, manager.cycleRepeatMode())
        assertEquals("t0", manager.state.value.nextTrackId)
        assertEquals("t0", manager.advanceNext())
        assertEquals(0, manager.state.value.currentIndex)

        // Cycle ONE -> OFF
        assertEquals(RepeatMode.OFF, manager.cycleRepeatMode())
    }

    @Test
    fun snapshotPersistence_andRestoreFromDatabase_roundTripState() = runTest {
        val queueDao = FakeQueueDao()
        val writer = QueueManager(queueDao = queueDao)
        writer.setQueue(listOf("a", "b", "c"), startIndex = 1)
        writer.cycleRepeatMode() // ALL
        val clearsBeforePos = queueDao.clearEntriesCallCount
        writer.updateSavedPosition(42_500L)

        // Updating saved position should only persist snapshot, not rewrite queue entries.
        assertEquals(clearsBeforePos, queueDao.clearEntriesCallCount)

        val reader = QueueManager(queueDao = queueDao)
        val restored = reader.restoreFromDatabase()
        assertEquals(listOf("a", "b", "c"), restored.trackIds)
        assertEquals(1, restored.currentIndex)
        assertEquals(RepeatMode.ALL, restored.repeatMode)
        assertEquals(42_500L, restored.savedPositionMs)
        assertFalse(restored.shuffleEnabled)
    }

    @Test
    fun restoreFromDatabase_handlesCorruptRepeatModeAndOutOfRangeIndex() = runTest {
        val queueDao = FakeQueueDao()
        queueDao.insertQueueEntries(listOf(QueueEntryEntity(0, "t0"), QueueEntryEntity(1, "t1")))
        queueDao.saveSnapshot(
            PlaybackSnapshotEntity(
                id = 0,
                currentIndex = 99,
                positionMs = 1_234L,
                shuffleEnabled = true,
                repeatMode = "INVALID_MODE",
                updatedAtMs = 100L,
            ),
        )

        val manager = QueueManager(queueDao = queueDao)
        val restored = manager.restoreFromDatabase()
        assertEquals(1, restored.currentIndex)
        assertEquals(RepeatMode.OFF, restored.repeatMode)
        assertTrue(restored.shuffleEnabled)
        assertEquals(1_234L, restored.savedPositionMs)
    }

    @Test
    fun restoreFromDatabase_handlesEmptyQueueSafely() = runTest {
        // 1. Completely empty database (no entries, no snapshot)
        val emptyDao = FakeQueueDao()
        val manager1 = QueueManager(queueDao = emptyDao)
        val restoredEmpty = manager1.restoreFromDatabase()
        assertTrue(restoredEmpty.trackIds.isEmpty())
        assertEquals(-1, restoredEmpty.currentIndex)
        assertNull(restoredEmpty.currentTrackId)
        assertNull(restoredEmpty.nextTrackId)
        assertEquals(0L, restoredEmpty.savedPositionMs)
        assertEquals(RepeatMode.OFF, restoredEmpty.repeatMode)

        // 2. Empty queue entries with a stale non-zero snapshot
        val staleDao = FakeQueueDao()
        staleDao.saveSnapshot(
            PlaybackSnapshotEntity(
                id = 0,
                currentIndex = 5,
                positionMs = 12_000L,
                shuffleEnabled = true,
                repeatMode = RepeatMode.ALL.name,
                updatedAtMs = 500L,
            ),
        )
        val manager2 = QueueManager(queueDao = staleDao)
        val restoredStale = manager2.restoreFromDatabase()
        assertTrue(restoredStale.trackIds.isEmpty())
        assertEquals(-1, restoredStale.currentIndex)
        assertEquals(0L, restoredStale.savedPositionMs)
        assertEquals(RepeatMode.ALL, restoredStale.repeatMode)
        assertTrue(restoredStale.shuffleEnabled)
    }

    @Test
    fun saveQueueAsPlaylist_persistsEntriesAndRejectsBlankOrEmpty() = runTest {
        val queueDao = FakeQueueDao()
        val playlistDao = FakePlaylistDao()
        val manager = QueueManager(queueDao = queueDao, playlistDao = playlistDao)

        assertNull(manager.saveQueueAsPlaylist("Empty Queue"))

        manager.setQueue(listOf("t1", "t2"))
        assertNull(manager.saveQueueAsPlaylist("   "))

        val playlistId = manager.saveQueueAsPlaylist("  Late Night  ")
        assertNotNull(playlistId)
        assertEquals("Late Night", playlistDao.getPlaylistById(playlistId!!)?.name)
        assertEquals(
            listOf("t1", "t2"),
            playlistDao.entriesByPlaylist[playlistId]?.sortedBy { it.position }?.map { it.trackId },
        )
    }
}
