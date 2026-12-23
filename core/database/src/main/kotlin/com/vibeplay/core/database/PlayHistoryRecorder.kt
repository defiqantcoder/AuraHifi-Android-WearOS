package com.vibeplay.core.database

import com.vibeplay.core.database.dao.LibraryDao
import com.vibeplay.core.database.dao.PlayHistoryDao
import com.vibeplay.core.database.entity.PlayHistoryEntity
import com.vibeplay.core.model.AudioOutputDefaults
import com.vibeplay.core.model.OutputTransportMode

/**
 * Pure threshold rule + Room recorder for On-Command Wrapped play history.
 * A listen counts as a play once accumulated playback time reaches >= 30 seconds OR >= 50% of
 * the track's total duration.
 */
class PlayHistoryRecorder(
    private val playHistoryDao: PlayHistoryDao? = null,
    private val libraryDao: LibraryDao? = null,
) {
    companion object {
        const val MIN_PLAY_THRESHOLD_MS = 30_000L

        fun qualifiesAsPlay(playedMs: Long, durationMs: Long): Boolean {
            if (playedMs <= 0L) return false
            if (playedMs >= MIN_PLAY_THRESHOLD_MS) return true
            if (durationMs > 0L && playedMs * 2L >= durationMs) return true
            return false
        }
    }

    private var activeTrackId: String? = null
    private var accumulatedMs: Long = 0L
    private var lastTickWallMs: Long = 0L
    private var recordedForCurrentSpin: Boolean = false
    private var recordedEntryId: Long? = null

    suspend fun onPlaybackTick(
        trackId: String,
        durationMs: Long,
        isPlaying: Boolean,
        outputDeviceName: String,
        transportMode: OutputTransportMode,
        nowWallMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (trackId != activeTrackId) {
            activeTrackId = trackId
            accumulatedMs = 0L
            lastTickWallMs = nowWallMs
            recordedForCurrentSpin = false
            recordedEntryId = null
        }

        if (!isPlaying) {
            lastTickWallMs = nowWallMs
            return false
        }

        val delta = (nowWallMs - lastTickWallMs).coerceIn(0L, 5_000L)
        lastTickWallMs = nowWallMs
        accumulatedMs += delta

        if (!recordedForCurrentSpin && qualifiesAsPlay(accumulatedMs, durationMs)) {
            recordedForCurrentSpin = true
            val entry = PlayHistoryEntity(
                trackId = trackId,
                timestampMs = nowWallMs,
                durationPlayedMs = accumulatedMs,
                completed = durationMs > 0L && accumulatedMs >= (durationMs * 9L / 10L),
                outputDeviceName = outputDeviceName.ifBlank { AudioOutputDefaults.PHONE_SPEAKER },
                transportMode = transportMode.name,
            )
            recordedEntryId = playHistoryDao?.insert(entry)
            libraryDao?.incrementPlayCount(trackId, nowWallMs)
            return true
        }
        return false
    }

    suspend fun onTrackCompleted(
        trackId: String,
        durationMs: Long,
        outputDeviceName: String,
        transportMode: OutputTransportMode,
        nowWallMs: Long = System.currentTimeMillis(),
    ) {
        val resolvedDeviceName = outputDeviceName.ifBlank { AudioOutputDefaults.PHONE_SPEAKER }
        val resolvedDurationMs = maxOf(accumulatedMs, durationMs)
        val existingEntryId = recordedEntryId
        if (trackId == activeTrackId && recordedForCurrentSpin && existingEntryId != null) {
            playHistoryDao?.markCompleted(
                entryId = existingEntryId,
                timestampMs = nowWallMs,
                durationPlayedMs = resolvedDurationMs,
                outputDeviceName = resolvedDeviceName,
                transportMode = transportMode.name,
            )
        } else if (qualifiesAsPlay(resolvedDurationMs, durationMs)) {
            playHistoryDao?.upsert(
                PlayHistoryEntity(
                    trackId = trackId,
                    timestampMs = nowWallMs,
                    durationPlayedMs = resolvedDurationMs,
                    completed = true,
                    outputDeviceName = resolvedDeviceName,
                    transportMode = transportMode.name,
                ),
            )
            libraryDao?.incrementPlayCount(trackId, nowWallMs)
        }
        resetSpin()
    }

    fun resetSpin() {
        activeTrackId = null
        accumulatedMs = 0L
        recordedForCurrentSpin = false
        recordedEntryId = null
    }
}
