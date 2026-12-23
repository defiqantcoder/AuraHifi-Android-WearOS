package com.vibeplay.core.database

import com.vibeplay.core.database.dao.LibraryDao
import com.vibeplay.core.database.dao.PlayHistoryDao
import com.vibeplay.core.database.dao.PlaylistDao
import com.vibeplay.core.database.entity.PlayHistoryEntity
import com.vibeplay.core.database.entity.PlaylistEntity
import com.vibeplay.core.database.entity.PlaylistEntryEntity
import com.vibeplay.core.database.entity.TrackEntity
import com.vibeplay.core.model.AudioOutputDefaults
import com.vibeplay.core.model.OutputTransportMode
import com.vibeplay.core.model.Track
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class WrappedTimeframe {
    LAST_7_DAYS,
    LAST_30_DAYS,
    THIS_YEAR,
    ALL_TIME,
    CUSTOM,
}

data class WrappedTopItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val playCount: Int,
    val durationPlayedMs: Long,
)

data class WrappedHardwareSlice(
    val deviceName: String,
    val playCount: Int,
    val percentage: Float,
)

data class WrappedReport(
    val timeframe: WrappedTimeframe,
    val startMs: Long,
    val endMs: Long,
    val totalDurationMs: Long = 0L,
    val totalPlays: Int = 0,
    val uniqueArtists: Int = 0,
    val uniqueAlbums: Int = 0,
    val longestStreakDays: Int = 0,
    val topArtists: List<WrappedTopItem> = emptyList(),
    val topAlbums: List<WrappedTopItem> = emptyList(),
    val topTracks: List<WrappedTopItem> = emptyList(),
    val losslessPercent: Float = 0f,
    val hiResPercent: Float = 0f,
    val bitPerfectPercent: Float = 0f,
    val dspOrResampledPercent: Float = 0f,
    val hardwareBreakdown: List<WrappedHardwareSlice> = emptyList(),
    val averageBpm: Float? = null,
    val topMusicalKey: String? = null,
    val playsByHour: List<Int> = List(24) { 0 },
    val playsByDayOfWeek: List<Int> = List(7) { 0 }, // 0 = Mon .. 6 = Sun
)

class WrappedRepository(
    private val playHistoryDao: PlayHistoryDao,
    private val libraryDao: LibraryDao,
    private val playlistDao: PlaylistDao,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    fun resolveRange(
        timeframe: WrappedTimeframe,
        customStartMs: Long? = null,
        customEndMs: Long? = null,
    ): Pair<Long, Long> {
        val nowMs = clockMs()
        return when (timeframe) {
            WrappedTimeframe.LAST_7_DAYS -> (nowMs - 7L * DAY_MS) to nowMs
            WrappedTimeframe.LAST_30_DAYS -> (nowMs - 30L * DAY_MS) to nowMs
            WrappedTimeframe.THIS_YEAR -> {
                val startOfYear = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zoneId)
                    .withDayOfYear(1)
                    .toLocalDate()
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli()
                startOfYear to nowMs
            }
            WrappedTimeframe.ALL_TIME -> 0L to nowMs
            WrappedTimeframe.CUSTOM -> {
                val start = (customStartMs ?: 0L).coerceAtLeast(0L)
                val end = (customEndMs ?: nowMs).coerceAtLeast(start)
                start to end
            }
        }
    }

    fun observeReport(
        timeframe: WrappedTimeframe,
        customStartMs: Long? = null,
        customEndMs: Long? = null,
    ): Flow<WrappedReport> {
        val (startMs, endMs) = resolveRange(timeframe, customStartMs, customEndMs)
        return playHistoryDao.observeRange(startMs, endMs).map { events ->
            computeReport(timeframe, startMs, endMs, events)
        }
    }

    suspend fun generateReport(
        timeframe: WrappedTimeframe,
        customStartMs: Long? = null,
        customEndMs: Long? = null,
    ): WrappedReport {
        val (startMs, endMs) = resolveRange(timeframe, customStartMs, customEndMs)
        val events = playHistoryDao.getRange(startMs, endMs)
        return computeReport(timeframe, startMs, endMs, events)
    }

    suspend fun saveTopTracksAsPlaylist(report: WrappedReport, playlistName: String): String? {
        if (report.topTracks.isEmpty() || playlistName.isBlank()) return null
        val playlistId = "wrapped-${UUID.randomUUID()}"
        val nowMs = clockMs()
        playlistDao.upsertPlaylist(
            PlaylistEntity(
                id = playlistId,
                name = playlistName.trim(),
                isSmart = false,
                updatedAtMs = nowMs,
            ),
        )
        val entries = report.topTracks.mapIndexed { idx, item ->
            PlaylistEntryEntity(
                playlistId = playlistId,
                trackId = item.id,
                position = idx,
            )
        }
        playlistDao.insertPlaylistEntries(entries)
        return playlistId
    }

    /**
     * Manual debug helper triggered only from Settings to preview Wrapped cards when a user
     * has real indexed tracks in Room but no accumulated play history yet.
     */
    suspend fun seedSampleHistoryForExistingTracks(): Int {
        val tracks = libraryDao.getAllTracksOnce()
        if (tracks.isEmpty()) return 0
        val nowMs = clockMs()
        val devices = listOf(
            "FiiO KA15" to OutputTransportMode.DIRECT_USB_BIT_PERFECT.name,
            "FiiO KA15" to OutputTransportMode.DSP_PROCESSED.name,
            "Pixel Buds Pro 2" to OutputTransportMode.RESAMPLED.name,
            AudioOutputDefaults.PHONE_SPEAKER to OutputTransportMode.FALLBACK_AAUDIO.name,
        )
        val entries = buildList {
            for (dayOffset in 0 until 14) {
                val track = tracks[dayOffset % tracks.size]
                val dev = devices[dayOffset % devices.size]
                val hourOffsetMs = ((18 + (dayOffset % 5)) % 24) * 3_600_000L
                val dayStart = LocalDate.ofInstant(Instant.ofEpochMilli(nowMs), zoneId)
                    .minusDays(dayOffset.toLong())
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli()
                val playedMs = track.durationMs.takeIf { it > 0L } ?: 210_000L
                add(
                    PlayHistoryEntity(
                        trackId = track.id,
                        timestampMs = dayStart + hourOffsetMs,
                        durationPlayedMs = playedMs,
                        completed = true,
                        outputDeviceName = dev.first,
                        transportMode = dev.second,
                    ),
                )
            }
        }
        playHistoryDao.insertAll(entries)
        return entries.size
    }

    suspend fun clearAllHistory() {
        playHistoryDao.clearAll()
    }

    private suspend fun computeReport(
        timeframe: WrappedTimeframe,
        startMs: Long,
        endMs: Long,
        events: List<PlayHistoryEntity>,
    ): WrappedReport {
        if (events.isEmpty()) {
            return WrappedReport(timeframe = timeframe, startMs = startMs, endMs = endMs)
        }

        val tracksById = libraryDao.getAllTracksOnce().associateBy { it.id }
        val artistsById = libraryDao.getAllArtistsOnce().associateBy { it.id }
        val albumsById = libraryDao.getAllAlbumsOnce().associateBy { it.id }

        var totalDurationMs = 0L
        var losslessPlays = 0
        var hiResPlays = 0
        var bitPerfectPlays = 0
        var dspOrResampledPlays = 0
        val bpmValues = mutableListOf<Float>()
        val keyCounts = mutableMapOf<String, Int>()
        val hourBins = IntArray(24)
        val dayBins = IntArray(7)
        val activeDates = mutableSetOf<LocalDate>()

        val artistAgg = mutableMapOf<String, Pair<Int, Long>>()
        val albumAgg = mutableMapOf<String, Pair<Int, Long>>()
        val trackAgg = mutableMapOf<String, Pair<Int, Long>>()
        val deviceCounts = mutableMapOf<String, Int>()

        for (event in events) {
            totalDurationMs += event.durationPlayedMs.coerceAtLeast(0L)
            val track = tracksById[event.trackId]

            if (track != null) {
                if (isLosslessTrack(track)) losslessPlays++
                if (isHiResTrack(track)) hiResPlays++
                track.bpm?.takeIf { it > 0f }?.let { bpmValues += it }
                val keyLabel = buildKeyLabel(track)
                if (keyLabel != null) {
                    keyCounts[keyLabel] = (keyCounts[keyLabel] ?: 0) + 1
                }
                val aPrev = artistAgg[track.artistId] ?: (0 to 0L)
                artistAgg[track.artistId] = (aPrev.first + 1) to (aPrev.second + event.durationPlayedMs)

                val alPrev = albumAgg[track.albumId] ?: (0 to 0L)
                albumAgg[track.albumId] = (alPrev.first + 1) to (alPrev.second + event.durationPlayedMs)
            }

            val tPrev = trackAgg[event.trackId] ?: (0 to 0L)
            trackAgg[event.trackId] = (tPrev.first + 1) to (tPrev.second + event.durationPlayedMs)

            when (event.transportMode) {
                OutputTransportMode.DIRECT_USB_BIT_PERFECT.name,
                OutputTransportMode.ANDROID14_BIT_PERFECT.name,
                -> bitPerfectPlays++
                OutputTransportMode.DSP_PROCESSED.name,
                OutputTransportMode.RESAMPLED.name,
                -> dspOrResampledPlays++
            }

            val devName = event.outputDeviceName.ifBlank { AudioOutputDefaults.PHONE_SPEAKER }
            deviceCounts[devName] = (deviceCounts[devName] ?: 0) + 1

            val zdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(event.timestampMs), zoneId)
            hourBins[zdt.hour]++
            dayBins[zdt.dayOfWeek.value - 1]++
            activeDates += zdt.toLocalDate()
        }

        val totalPlays = events.size.toFloat()

        val topArtists = artistAgg.entries
            .sortedByDescending { it.value.first }
            .take(5)
            .map { (id, agg) ->
                WrappedTopItem(
                    id = id,
                    title = artistsById[id]?.name ?: id,
                    subtitle = "",
                    playCount = agg.first,
                    durationPlayedMs = agg.second,
                )
            }

        val topAlbums = albumAgg.entries
            .sortedByDescending { it.value.first }
            .take(5)
            .map { (id, agg) ->
                val album = albumsById[id]
                val artistName = album?.let { artistsById[it.artistId]?.name }.orEmpty()
                WrappedTopItem(
                    id = id,
                    title = album?.title ?: id,
                    subtitle = artistName,
                    playCount = agg.first,
                    durationPlayedMs = agg.second,
                )
            }

        val topTracks = trackAgg.entries
            .sortedByDescending { it.value.first }
            .take(10)
            .map { (id, agg) ->
                val track = tracksById[id]
                val artistName = track?.let { artistsById[it.artistId]?.name }.orEmpty()
                WrappedTopItem(
                    id = id,
                    title = track?.title ?: id,
                    subtitle = artistName,
                    playCount = agg.first,
                    durationPlayedMs = agg.second,
                )
            }

        val hardwareBreakdown = deviceCounts.entries
            .sortedByDescending { it.value }
            .map { (name, count) ->
                WrappedHardwareSlice(
                    deviceName = name,
                    playCount = count,
                    percentage = (count / totalPlays) * 100f,
                )
            }

        return WrappedReport(
            timeframe = timeframe,
            startMs = startMs,
            endMs = endMs,
            totalDurationMs = totalDurationMs,
            totalPlays = events.size,
            uniqueArtists = artistAgg.size,
            uniqueAlbums = albumAgg.size,
            longestStreakDays = computeLongestStreak(activeDates),
            topArtists = topArtists,
            topAlbums = topAlbums,
            topTracks = topTracks,
            losslessPercent = (losslessPlays / totalPlays) * 100f,
            hiResPercent = (hiResPlays / totalPlays) * 100f,
            bitPerfectPercent = (bitPerfectPlays / totalPlays) * 100f,
            dspOrResampledPercent = (dspOrResampledPlays / totalPlays) * 100f,
            hardwareBreakdown = hardwareBreakdown,
            averageBpm = if (bpmValues.isNotEmpty()) bpmValues.average().toFloat() else null,
            topMusicalKey = keyCounts.maxByOrNull { it.value }?.key,
            playsByHour = hourBins.toList(),
            playsByDayOfWeek = dayBins.toList(),
        )
    }

    private fun computeLongestStreak(dates: Set<LocalDate>): Int {
        if (dates.isEmpty()) return 0
        val sorted = dates.sorted()
        var best = 1
        var current = 1
        for (i in 1 until sorted.size) {
            if (sorted[i] == sorted[i - 1].plusDays(1)) {
                current++
                if (current > best) best = current
            } else {
                current = 1
            }
        }
        return best
    }

    private fun isLosslessTrack(track: TrackEntity): Boolean =
        Track.isLosslessFormat(codec = track.codec, isDsd = track.isDsd)

    private fun isHiResTrack(track: TrackEntity): Boolean =
        Track.isHiResFormat(
            bitDepth = track.bitDepth,
            sampleRateHz = track.sampleRateHz,
            isDsd = track.isDsd,
        )

    private fun buildKeyLabel(track: TrackEntity): String? {
        val key = track.musicalKey?.takeIf { it.isNotBlank() } ?: return null
        val scale = track.musicalScale?.takeIf { it.isNotBlank() }
        return if (scale != null) "$key $scale" else key
    }

    companion object {
        private const val DAY_MS = 86_400_000L
    }
}
