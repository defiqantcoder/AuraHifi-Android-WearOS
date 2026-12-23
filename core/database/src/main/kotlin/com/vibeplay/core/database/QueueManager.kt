package com.vibeplay.core.database

import com.vibeplay.core.database.dao.PlaylistDao
import com.vibeplay.core.database.dao.QueueDao
import com.vibeplay.core.database.entity.PlaybackSnapshotEntity
import com.vibeplay.core.database.entity.PlaylistEntity
import com.vibeplay.core.database.entity.PlaylistEntryEntity
import com.vibeplay.core.database.entity.QueueEntryEntity
import com.vibeplay.core.model.RepeatMode
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class QueueState(
    val trackIds: List<String> = emptyList(),
    val currentIndex: Int = -1,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val savedPositionMs: Long = 0L,
) {
    val currentTrackId: String?
        get() = trackIds.getOrNull(currentIndex)

    val nextTrackId: String?
        get() = when {
            trackIds.isEmpty() -> null
            repeatMode == RepeatMode.ONE -> currentTrackId
            currentIndex + 1 < trackIds.size -> trackIds[currentIndex + 1]
            repeatMode == RepeatMode.ALL -> trackIds.firstOrNull()
            else -> null
        }
}

/**
 * Manages the persistent "Up Next" playback queue:
 * - Drag-to-reorder, Play Next, Add to Queue, Remove, Clear, Save Queue as Playlist
 * - Shuffle, Repeat (OFF / ALL / ONE), and automatic Room persistence across app restarts
 */
class QueueManager(
    private val queueDao: QueueDao? = null,
    private val playlistDao: PlaylistDao? = null,
) {
    private val _state = MutableStateFlow(QueueState())
    val state: StateFlow<QueueState> = _state.asStateFlow()

    suspend fun restoreFromDatabase(): QueueState {
        val dao = queueDao ?: return _state.value
        val entries = dao.getQueueEntries().map { it.trackId }
        val snap = dao.getSnapshot()
        val safeIndex = if (entries.isEmpty()) -1 else (snap?.currentIndex ?: -1).coerceIn(-1, entries.lastIndex)
        val safePositionMs = if (entries.isEmpty()) 0L else (snap?.positionMs ?: 0L).coerceAtLeast(0L)
        val restored = QueueState(
            trackIds = entries,
            currentIndex = safeIndex,
            shuffleEnabled = snap?.shuffleEnabled ?: false,
            repeatMode = runCatching { RepeatMode.valueOf(snap?.repeatMode ?: "OFF") }
                .getOrDefault(RepeatMode.OFF),
            savedPositionMs = safePositionMs,
        )
        _state.value = restored
        return restored
    }

    suspend fun setQueue(trackIds: List<String>, startIndex: Int = 0) {
        val idx = if (trackIds.isEmpty()) -1 else startIndex.coerceIn(0, trackIds.lastIndex)
        _state.value = _state.value.copy(
            trackIds = trackIds,
            currentIndex = idx,
            savedPositionMs = 0L,
        )
        persist()
    }

    suspend fun playNext(trackId: String) {
        val cur = _state.value
        val updated = cur.trackIds.toMutableList()
        if (updated.isEmpty()) {
            updated.add(trackId)
            _state.value = cur.copy(trackIds = updated, currentIndex = 0)
        } else {
            val insertAt = (cur.currentIndex + 1).coerceIn(0, updated.size)
            updated.add(insertAt, trackId)
            _state.value = cur.copy(trackIds = updated)
        }
        persist()
    }

    suspend fun addToQueue(trackIds: List<String>) {
        if (trackIds.isEmpty()) return
        val cur = _state.value
        val updated = cur.trackIds + trackIds
        val nextIdx = if (cur.currentIndex < 0 && updated.isNotEmpty()) 0 else cur.currentIndex
        _state.value = cur.copy(trackIds = updated, currentIndex = nextIdx)
        persist()
    }

    suspend fun removeAt(index: Int) {
        val cur = _state.value
        if (index !in cur.trackIds.indices) return
        val updated = cur.trackIds.toMutableList().apply { removeAt(index) }
        val nextIdx = when {
            updated.isEmpty() -> -1
            index < cur.currentIndex -> cur.currentIndex - 1
            index == cur.currentIndex -> cur.currentIndex.coerceAtMost(updated.lastIndex)
            else -> cur.currentIndex
        }
        _state.value = cur.copy(trackIds = updated, currentIndex = nextIdx)
        persist()
    }

    suspend fun reorder(fromIndex: Int, toIndex: Int) {
        val cur = _state.value
        if (fromIndex !in cur.trackIds.indices || toIndex !in cur.trackIds.indices || fromIndex == toIndex) {
            return
        }
        val updated = cur.trackIds.toMutableList()
        val moved = updated.removeAt(fromIndex)
        updated.add(toIndex, moved)

        val newCurrent = when {
            cur.currentIndex == fromIndex -> toIndex
            fromIndex < cur.currentIndex && toIndex >= cur.currentIndex -> cur.currentIndex - 1
            fromIndex > cur.currentIndex && toIndex <= cur.currentIndex -> cur.currentIndex + 1
            else -> cur.currentIndex
        }
        _state.value = cur.copy(trackIds = updated, currentIndex = newCurrent)
        persist()
    }

    suspend fun clearQueue() {
        _state.value = _state.value.copy(trackIds = emptyList(), currentIndex = -1, savedPositionMs = 0L)
        persist()
    }

    suspend fun jumpToIndex(index: Int): String? {
        val cur = _state.value
        if (index !in cur.trackIds.indices) return null
        _state.value = cur.copy(currentIndex = index, savedPositionMs = 0L)
        persist()
        return cur.trackIds[index]
    }

    /**
     * Syncs [currentIndex] to [trackId] after ExoPlayer completes an automatic gapless transition
     * without clearing/rebuilding the queue table.
     */
    suspend fun syncToTrackId(trackId: String): Int? {
        val cur = _state.value
        if (cur.trackIds.isEmpty()) return null
        val targetIdx = when {
            cur.currentIndex + 1 in cur.trackIds.indices && cur.trackIds[cur.currentIndex + 1] == trackId ->
                cur.currentIndex + 1
            else -> cur.trackIds.indexOf(trackId).takeIf { it >= 0 } ?: return null
        }
        _state.value = cur.copy(currentIndex = targetIdx, savedPositionMs = 0L)
        persistSnapshotOnly()
        return targetIdx
    }

    suspend fun advanceNext(): String? {
        val cur = _state.value
        if (cur.trackIds.isEmpty()) return null
        val nextIdx = when {
            cur.repeatMode == RepeatMode.ONE -> cur.currentIndex.coerceAtLeast(0)
            cur.currentIndex + 1 < cur.trackIds.size -> cur.currentIndex + 1
            cur.repeatMode == RepeatMode.ALL -> 0
            else -> return null
        }
        _state.value = cur.copy(currentIndex = nextIdx, savedPositionMs = 0L)
        persist()
        return cur.trackIds[nextIdx]
    }

    suspend fun stepPrevious(): String? {
        val cur = _state.value
        if (cur.trackIds.isEmpty()) return null
        val prevIdx = when {
            cur.currentIndex - 1 >= 0 -> cur.currentIndex - 1
            cur.repeatMode == RepeatMode.ALL -> cur.trackIds.lastIndex
            else -> 0
        }
        _state.value = cur.copy(currentIndex = prevIdx, savedPositionMs = 0L)
        persist()
        return cur.trackIds[prevIdx]
    }

    suspend fun toggleShuffle(): Boolean {
        val cur = _state.value
        val nextShuffle = !cur.shuffleEnabled
        val updatedIds = if (nextShuffle && cur.trackIds.size > 1) {
            val currentId = cur.currentTrackId
            val remaining = cur.trackIds.filterIndexed { idx, _ -> idx != cur.currentIndex }.shuffled()
            if (currentId != null) listOf(currentId) + remaining else remaining
        } else {
            cur.trackIds
        }
        val nextIdx = if (nextShuffle && updatedIds.isNotEmpty()) 0 else cur.currentIndex
        _state.value = cur.copy(
            trackIds = updatedIds,
            currentIndex = nextIdx,
            shuffleEnabled = nextShuffle,
        )
        persist()
        return nextShuffle
    }

    suspend fun cycleRepeatMode(): RepeatMode {
        val cur = _state.value
        val next = when (cur.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _state.value = cur.copy(repeatMode = next)
        persist()
        return next
    }

    suspend fun updateSavedPosition(positionMs: Long) {
        _state.value = _state.value.copy(savedPositionMs = positionMs.coerceAtLeast(0L))
        persistSnapshotOnly()
    }

    suspend fun saveQueueAsPlaylist(name: String): String? {
        val pDao = playlistDao ?: return null
        val ids = _state.value.trackIds
        if (ids.isEmpty() || name.isBlank()) return null
        val playlistId = "pl-${UUID.randomUUID()}"
        val now = System.currentTimeMillis()
        pDao.upsertPlaylist(
            PlaylistEntity(
                id = playlistId,
                name = name.trim(),
                isSmart = false,
                updatedAtMs = now,
            ),
        )
        pDao.insertPlaylistEntries(
            ids.mapIndexed { index, trackId ->
                PlaylistEntryEntity(playlistId = playlistId, trackId = trackId, position = index)
            },
        )
        return playlistId
    }

    private suspend fun persist() {
        val dao = queueDao ?: return
        val cur = _state.value
        dao.clearQueueEntries()
        if (cur.trackIds.isNotEmpty()) {
            dao.insertQueueEntries(
                cur.trackIds.mapIndexed { idx, id -> QueueEntryEntity(position = idx, trackId = id) },
            )
        }
        persistSnapshotOnly()
    }

    private suspend fun persistSnapshotOnly() {
        val dao = queueDao ?: return
        val cur = _state.value
        dao.saveSnapshot(
            PlaybackSnapshotEntity(
                id = 0,
                currentIndex = cur.currentIndex,
                positionMs = cur.savedPositionMs,
                shuffleEnabled = cur.shuffleEnabled,
                repeatMode = cur.repeatMode.name,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }
}
