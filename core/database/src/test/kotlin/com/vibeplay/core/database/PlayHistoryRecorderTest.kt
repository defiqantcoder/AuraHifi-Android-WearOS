package com.vibeplay.core.database

import com.vibeplay.core.database.entity.TrackEntity
import com.vibeplay.core.model.AudioOutputDefaults
import com.vibeplay.core.model.OutputTransportMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayHistoryRecorderTest {

    @Test
    fun qualifiesAsPlay_enforces30SecondOr50PercentThreshold() {
        // Zero or negative played time never qualifies.
        assertFalse(PlayHistoryRecorder.qualifiesAsPlay(playedMs = 0L, durationMs = 180_000L))
        assertFalse(PlayHistoryRecorder.qualifiesAsPlay(playedMs = -1_000L, durationMs = 180_000L))
        assertFalse(PlayHistoryRecorder.qualifiesAsPlay(playedMs = 0L, durationMs = 0L))

        // Long track (180s): requires 30s.
        assertFalse(PlayHistoryRecorder.qualifiesAsPlay(playedMs = 29_999L, durationMs = 180_000L))
        assertTrue(PlayHistoryRecorder.qualifiesAsPlay(playedMs = 30_000L, durationMs = 180_000L))

        // Short track (20s): qualifies at 50% (10s).
        assertFalse(PlayHistoryRecorder.qualifiesAsPlay(playedMs = 9_999L, durationMs = 20_000L))
        assertTrue(PlayHistoryRecorder.qualifiesAsPlay(playedMs = 10_000L, durationMs = 20_000L))

        // Unknown duration (0ms): falls back to 30s rule.
        assertFalse(PlayHistoryRecorder.qualifiesAsPlay(playedMs = 29_999L, durationMs = 0L))
        assertTrue(PlayHistoryRecorder.qualifiesAsPlay(playedMs = 30_000L, durationMs = 0L))
    }

    @Test
    fun shortSkip_doesNotRecordPlayHistoryOrIncrementPlayCount() = runTest {
        val historyDao = FakePlayHistoryDao()
        val libraryDao = FakeLibraryDao()
        val recorder = PlayHistoryRecorder(playHistoryDao = historyDao, libraryDao = libraryDao)

        var now = 10_000L
        // 15 seconds of playback on a 180s track (5 ticks of 3s).
        repeat(6) {
            val recorded = recorder.onPlaybackTick(
                trackId = "t1",
                durationMs = 180_000L,
                isPlaying = true,
                outputDeviceName = "FiiO KA17",
                transportMode = OutputTransportMode.DIRECT_USB_BIT_PERFECT,
                nowWallMs = now,
            )
            assertFalse(recorded)
            now += 3_000L
        }

        // Skip to another track before reaching 30s.
        val recordedOnNext = recorder.onPlaybackTick(
            trackId = "t2",
            durationMs = 200_000L,
            isPlaying = true,
            outputDeviceName = "FiiO KA17",
            transportMode = OutputTransportMode.DIRECT_USB_BIT_PERFECT,
            nowWallMs = now,
        )
        assertFalse(recordedOnNext)
        assertEquals(0, historyDao.countAll())
        assertTrue(libraryDao.playCountIncrements.isEmpty())
    }

    @Test
    fun qualifyingListen_recordsOncePerTrackSessionAndIgnoresPausedTime() = runTest {
        val historyDao = FakePlayHistoryDao()
        val libraryDao = FakeLibraryDao()
        libraryDao.upsertTracks(
            listOf(
                TrackEntity(
                    id = "t1",
                    uri = "content://t1",
                    title = "Track 1",
                    artistId = "a1",
                    albumId = "al1",
                    durationMs = 180_000L,
                    addedAtMs = 1L,
                ),
            ),
        )
        val recorder = PlayHistoryRecorder(playHistoryDao = historyDao, libraryDao = libraryDao)

        var now = 1_000L
        // Initial tick establishes baseline (0ms accumulated).
        assertFalse(
            recorder.onPlaybackTick("t1", 180_000L, true, "USB DAC", OutputTransportMode.DIRECT_USB_BIT_PERFECT, now),
        )

        // Pause for 60s — must NOT accumulate toward threshold.
        now += 60_000L
        assertFalse(
            recorder.onPlaybackTick("t1", 180_000L, false, "USB DAC", OutputTransportMode.DIRECT_USB_BIT_PERFECT, now),
        )

        // Resume and tick 25s in 5s steps -> still below 30s.
        repeat(5) {
            now += 5_000L
            assertFalse(
                recorder.onPlaybackTick("t1", 180_000L, true, "USB DAC", OutputTransportMode.DIRECT_USB_BIT_PERFECT, now),
            )
        }
        assertEquals(0, historyDao.countAll())

        // Next 5s tick reaches 30s -> records once.
        now += 5_000L
        assertTrue(
            recorder.onPlaybackTick("t1", 180_000L, true, "USB DAC", OutputTransportMode.DIRECT_USB_BIT_PERFECT, now),
        )
        assertEquals(1, historyDao.countAll())
        assertEquals(1, libraryDao.playCountIncrements.size)
        assertEquals(1, libraryDao.getTrackById("t1")?.playCount)

        // Further ticks in the same session do NOT record again.
        repeat(5) {
            now += 5_000L
            assertFalse(
                recorder.onPlaybackTick("t1", 180_000L, true, "USB DAC", OutputTransportMode.DIRECT_USB_BIT_PERFECT, now),
            )
        }
        assertEquals(1, historyDao.countAll())
        assertEquals(1, libraryDao.playCountIncrements.size)
    }

    @Test
    fun shortTrack_qualifiesAt50PercentDuration() = runTest {
        val historyDao = FakePlayHistoryDao()
        val libraryDao = FakeLibraryDao()
        val recorder = PlayHistoryRecorder(playHistoryDao = historyDao, libraryDao = libraryDao)

        var now = 0L
        // 20-second track -> qualifies at 10 seconds.
        assertFalse(recorder.onPlaybackTick("short", 20_000L, true, "", OutputTransportMode.FALLBACK_AAUDIO, now))
        now += 5_000L
        assertFalse(recorder.onPlaybackTick("short", 20_000L, true, "", OutputTransportMode.FALLBACK_AAUDIO, now))
        now += 5_000L
        assertTrue(recorder.onPlaybackTick("short", 20_000L, true, "", OutputTransportMode.FALLBACK_AAUDIO, now))

        assertEquals(1, historyDao.countAll())
        val entry = historyDao.records.values.first()
        assertEquals(AudioOutputDefaults.PHONE_SPEAKER, entry.outputDeviceName)
        assertEquals(OutputTransportMode.FALLBACK_AAUDIO.name, entry.transportMode)
        assertFalse(entry.completed)
    }

    @Test
    fun onTrackCompleted_updatesExistingRecordWithoutDoubleIncrementingPlayCount() = runTest {
        val historyDao = FakePlayHistoryDao()
        val libraryDao = FakeLibraryDao()
        val recorder = PlayHistoryRecorder(playHistoryDao = historyDao, libraryDao = libraryDao)

        var now = 0L
        // Accumulate 30s on a 180s track so it records during ticks.
        repeat(7) {
            recorder.onPlaybackTick("t1", 180_000L, true, "USB DAC", OutputTransportMode.ANDROID14_BIT_PERFECT, now)
            now += 5_000L
        }
        assertEquals(1, historyDao.countAll())
        assertEquals(1, libraryDao.playCountIncrements.size)
        assertFalse(historyDao.records.values.first().completed)

        // Completing the track updates the same record to completed=true without incrementing playCount again.
        recorder.onTrackCompleted(
            trackId = "t1",
            durationMs = 180_000L,
            outputDeviceName = "USB DAC",
            transportMode = OutputTransportMode.ANDROID14_BIT_PERFECT,
            nowWallMs = now + 150_000L,
        )

        assertEquals(1, historyDao.countAll())
        assertEquals(1, historyDao.insertCallCount)
        assertEquals(1, historyDao.markCompletedCallCount)
        assertEquals(0, historyDao.upsertCallCount)
        assertEquals(1, libraryDao.playCountIncrements.size)
        val updated = historyDao.records.values.first()
        assertTrue(updated.completed)
        assertEquals(180_000L, updated.durationPlayedMs)
    }

    @Test
    fun onTrackCompleted_withoutPriorTickRecording_insertsCompletedPlayOnce() = runTest {
        val historyDao = FakePlayHistoryDao()
        val libraryDao = FakeLibraryDao()
        val recorder = PlayHistoryRecorder(playHistoryDao = historyDao, libraryDao = libraryDao)

        recorder.onTrackCompleted(
            trackId = "t-short",
            durationMs = 12_000L,
            outputDeviceName = "Bluetooth",
            transportMode = OutputTransportMode.RESAMPLED,
            nowWallMs = 50_000L,
        )

        assertEquals(1, historyDao.countAll())
        assertEquals(0, historyDao.insertCallCount)
        assertEquals(0, historyDao.markCompletedCallCount)
        assertEquals(1, historyDao.upsertCallCount)
        assertEquals(1, libraryDao.playCountIncrements.size)
        val entry = historyDao.records.values.first()
        assertTrue(entry.completed)
        assertEquals(12_000L, entry.durationPlayedMs)
    }
}
