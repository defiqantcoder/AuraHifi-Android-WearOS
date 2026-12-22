package com.vibeplay.core.database

import com.vibeplay.core.database.entity.AlbumEntity
import com.vibeplay.core.database.entity.ArtistEntity
import com.vibeplay.core.database.entity.PlayHistoryEntity
import com.vibeplay.core.database.entity.TrackEntity
import com.vibeplay.core.model.OutputTransportMode
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WrappedRepositoryTest {

    private fun dayMs(year: Int, month: Int, day: Int, hour: Int = 18): Long =
        LocalDate.of(year, month, day)
            .atTime(hour, 0)
            .toInstant(ZoneOffset.UTC)
            .toEpochMilli()

    @Test
    fun aggregatesStreaksLosslessBitPerfectHardwareAndAcousticProfile() = runTest {
        val libDao = FakeLibraryDao()
        val histDao = FakePlayHistoryDao()
        val plDao = FakePlaylistDao()

        libDao.upsertArtists(
            listOf(
                ArtistEntity("ar1", "Artist A", trackCount = 1),
                ArtistEntity("ar2", "Artist B", trackCount = 1),
            ),
        )
        libDao.upsertAlbums(
            listOf(
                AlbumEntity("al1", "Album One", "ar1", trackCount = 1),
                AlbumEntity("al2", "Album Two", "ar2", trackCount = 1),
            ),
        )
        libDao.upsertTracks(
            listOf(
                TrackEntity(
                    id = "t1",
                    uri = "content://t1",
                    title = "Hi-Res Track",
                    artistId = "ar1",
                    albumId = "al1",
                    durationMs = 240_000L,
                    sampleRateHz = 96_000,
                    bitDepth = 24,
                    codec = "FLAC",
                    bpm = 120f,
                    musicalKey = "A",
                    musicalScale = "minor",
                    addedAtMs = 1L,
                ),
                TrackEntity(
                    id = "t2",
                    uri = "content://t2",
                    title = "Lossy Track",
                    artistId = "ar2",
                    albumId = "al2",
                    durationMs = 180_000L,
                    sampleRateHz = 44_100,
                    bitDepth = 16,
                    codec = "MP3",
                    bpm = 100f,
                    musicalKey = "C",
                    musicalScale = "major",
                    addedAtMs = 2L,
                ),
            ),
        )

        val now = dayMs(2026, 12, 22, 20)
        histDao.insertAll(
            listOf(
                PlayHistoryEntity(
                    trackId = "t1",
                    timestampMs = dayMs(2026, 12, 19, 19),
                    durationPlayedMs = 240_000L,
                    completed = true,
                    outputDeviceName = "FiiO KA15",
                    transportMode = OutputTransportMode.DIRECT_USB_BIT_PERFECT.name,
                ),
                PlayHistoryEntity(
                    trackId = "t1",
                    timestampMs = dayMs(2026, 12, 20, 19),
                    durationPlayedMs = 240_000L,
                    completed = true,
                    outputDeviceName = "FiiO KA15",
                    transportMode = OutputTransportMode.DSP_PROCESSED.name,
                ),
                PlayHistoryEntity(
                    trackId = "t2",
                    timestampMs = dayMs(2026, 12, 21, 21),
                    durationPlayedMs = 180_000L,
                    completed = true,
                    outputDeviceName = "Pixel Buds Pro 2",
                    transportMode = OutputTransportMode.RESAMPLED.name,
                ),
                PlayHistoryEntity(
                    trackId = "t1",
                    timestampMs = dayMs(2026, 12, 22, 19),
                    durationPlayedMs = 240_000L,
                    completed = true,
                    outputDeviceName = "FiiO KA15",
                    transportMode = OutputTransportMode.DIRECT_USB_BIT_PERFECT.name,
                ),
            ),
        )

        val repo = WrappedRepository(
            playHistoryDao = histDao,
            libraryDao = libDao,
            playlistDao = plDao,
            zoneId = ZoneOffset.UTC,
            clockMs = { now },
        )

        val report = repo.generateReport(WrappedTimeframe.LAST_7_DAYS)
        assertEquals(4, report.totalPlays)
        assertEquals(900_000L, report.totalDurationMs)
        assertEquals(2, report.uniqueArtists)
        assertEquals(2, report.uniqueAlbums)
        assertEquals(4, report.longestStreakDays)

        assertEquals(75f, report.losslessPercent, 0.01f)
        assertEquals(75f, report.hiResPercent, 0.01f)
        assertEquals(50f, report.bitPerfectPercent, 0.01f)
        assertEquals(50f, report.dspOrResampledPercent, 0.01f)

        assertEquals("FiiO KA15", report.hardwareBreakdown.first().deviceName)
        assertEquals(75f, report.hardwareBreakdown.first().percentage, 0.01f)

        assertEquals("t1", report.topTracks.first().id)
        assertEquals(3, report.topTracks.first().playCount)
        assertEquals(115f, report.averageBpm ?: 0f, 0.01f)
        assertEquals("A minor", report.topMusicalKey)
        assertEquals(3, report.playsByHour[19])
        assertEquals(1, report.playsByHour[21])

        // Save top tracks as playlist
        val plId = repo.saveTopTracksAsPlaylist(report, "Wrapped Top Tracks")
        assertNotNull(plId)
        assertTrue(plId!!.startsWith("wrapped-"))
    }

    @Test
    fun emptyHistoryReturnsZeroedReport() = runTest {
        val repo = WrappedRepository(
            playHistoryDao = FakePlayHistoryDao(),
            libraryDao = FakeLibraryDao(),
            playlistDao = FakePlaylistDao(),
            zoneId = ZoneOffset.UTC,
        )
        val report = repo.generateReport(WrappedTimeframe.ALL_TIME)
        assertEquals(0, report.totalPlays)
        assertEquals(0, report.longestStreakDays)
        assertTrue(report.topTracks.isEmpty())
    }
}
