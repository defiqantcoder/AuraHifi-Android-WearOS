package com.vibeplay.core.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class SleepTimerPreset(val durationMs: Long?) {
    OFF(null),
    MINUTES_15(15 * 60_000L),
    MINUTES_30(30 * 60_000L),
    HOUR_1(60 * 60_000L),
    END_OF_TRACK(null),
}

data class SleepTimerState(
    val preset: SleepTimerPreset = SleepTimerPreset.OFF,
    val remainingMs: Long = 0L,
) {
    val isActive: Boolean get() = preset != SleepTimerPreset.OFF
}

class SleepTimerController(
    private val onTimerElapsed: () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var countdownJob: Job? = null

    private val _state = MutableStateFlow(SleepTimerState())
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    fun selectPreset(preset: SleepTimerPreset) {
        countdownJob?.cancel()
        countdownJob = null

        when (preset) {
            SleepTimerPreset.OFF -> {
                _state.value = SleepTimerState(SleepTimerPreset.OFF, 0L)
            }
            SleepTimerPreset.END_OF_TRACK -> {
                _state.value = SleepTimerState(SleepTimerPreset.END_OF_TRACK, 0L)
            }
            else -> {
                val totalMs = preset.durationMs ?: return
                val endWallMs = System.currentTimeMillis() + totalMs
                _state.value = SleepTimerState(preset, totalMs)
                countdownJob = scope.launch {
                    while (isActive) {
                        val rem = (endWallMs - System.currentTimeMillis()).coerceAtLeast(0L)
                        _state.value = SleepTimerState(preset, rem)
                        if (rem <= 0L) {
                            _state.value = SleepTimerState(SleepTimerPreset.OFF, 0L)
                            onTimerElapsed()
                            break
                        }
                        delay(1_000L)
                    }
                }
            }
        }
    }

    /** Call when the current track finishes playing to honor [SleepTimerPreset.END_OF_TRACK]. */
    fun notifyTrackEnded(): Boolean {
        if (_state.value.preset == SleepTimerPreset.END_OF_TRACK) {
            _state.value = SleepTimerState(SleepTimerPreset.OFF, 0L)
            onTimerElapsed()
            return true
        }
        return false
    }

    fun release() {
        countdownJob?.cancel()
        scope.cancel()
    }
}
