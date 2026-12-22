package com.vibeplay.core.audio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerControllerTest {

    private val testDispatcher = StandardTestDispatcher()
    private var elapsedCount = 0
    private lateinit var controller: SleepTimerController

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        elapsedCount = 0
        controller = SleepTimerController(onTimerElapsed = { elapsedCount++ })
    }

    @After
    fun tearDown() {
        controller.release()
        Dispatchers.resetMain()
    }

    @Test
    fun initialState_isOffAndInactive() {
        val state = controller.state.value
        assertEquals(SleepTimerPreset.OFF, state.preset)
        assertEquals(0L, state.remainingMs)
        assertFalse(state.isActive)
    }

    @Test
    fun selectPreset_minutes15_setsActiveStateWithExpectedDuration() {
        controller.selectPreset(SleepTimerPreset.MINUTES_15)
        testDispatcher.scheduler.runCurrent()

        val state = controller.state.value
        assertEquals(SleepTimerPreset.MINUTES_15, state.preset)
        assertTrue(state.isActive)
        assertTrue(state.remainingMs in 1L..SleepTimerPreset.MINUTES_15.durationMs!!)
        assertEquals(0, elapsedCount)
    }

    @Test
    fun selectPreset_minutes30_setsActiveStateWithExpectedDuration() {
        controller.selectPreset(SleepTimerPreset.MINUTES_30)
        testDispatcher.scheduler.runCurrent()

        val state = controller.state.value
        assertEquals(SleepTimerPreset.MINUTES_30, state.preset)
        assertTrue(state.isActive)
        assertTrue(state.remainingMs in 1L..SleepTimerPreset.MINUTES_30.durationMs!!)
        assertEquals(0, elapsedCount)
    }

    @Test
    fun selectPreset_hour1_setsActiveStateWithExpectedDuration() {
        controller.selectPreset(SleepTimerPreset.HOUR_1)
        testDispatcher.scheduler.runCurrent()

        val state = controller.state.value
        assertEquals(SleepTimerPreset.HOUR_1, state.preset)
        assertTrue(state.isActive)
        assertTrue(state.remainingMs in 1L..SleepTimerPreset.HOUR_1.durationMs!!)
        assertEquals(0, elapsedCount)
    }

    @Test
    fun selectPreset_off_cancelsRunningTimerWithoutFiringCallback() {
        controller.selectPreset(SleepTimerPreset.MINUTES_15)
        testDispatcher.scheduler.runCurrent()

        controller.selectPreset(SleepTimerPreset.OFF)
        testDispatcher.scheduler.runCurrent()

        val state = controller.state.value
        assertEquals(SleepTimerPreset.OFF, state.preset)
        assertEquals(0L, state.remainingMs)
        assertFalse(state.isActive)
        assertEquals(0, elapsedCount)
    }

    @Test
    fun switchingPresets_replacesPreviousPresetCleanly() {
        controller.selectPreset(SleepTimerPreset.MINUTES_15)
        testDispatcher.scheduler.runCurrent()

        controller.selectPreset(SleepTimerPreset.HOUR_1)
        testDispatcher.scheduler.runCurrent()

        val state = controller.state.value
        assertEquals(SleepTimerPreset.HOUR_1, state.preset)
        assertTrue(state.remainingMs > SleepTimerPreset.MINUTES_15.durationMs!!)
        assertEquals(0, elapsedCount)
    }

    @Test
    fun endOfTrackPreset_triggersOnceOnTrackEndedAndResetsToOff() {
        controller.selectPreset(SleepTimerPreset.END_OF_TRACK)

        val activeState = controller.state.value
        assertEquals(SleepTimerPreset.END_OF_TRACK, activeState.preset)
        assertEquals(0L, activeState.remainingMs)
        assertTrue(activeState.isActive)

        val firstHandled = controller.notifyTrackEnded()
        assertTrue(firstHandled)
        assertEquals(1, elapsedCount)
        assertEquals(SleepTimerPreset.OFF, controller.state.value.preset)
        assertFalse(controller.state.value.isActive)

        // Second notification should be ignored once reset to OFF.
        val secondHandled = controller.notifyTrackEnded()
        assertFalse(secondHandled)
        assertEquals(1, elapsedCount)
    }

    @Test
    fun notifyTrackEnded_returnsFalseWhenPresetIsOffOrTimed() {
        assertFalse(controller.notifyTrackEnded())
        assertEquals(0, elapsedCount)

        controller.selectPreset(SleepTimerPreset.MINUTES_30)
        testDispatcher.scheduler.runCurrent()

        assertFalse(controller.notifyTrackEnded())
        assertEquals(0, elapsedCount)
        assertEquals(SleepTimerPreset.MINUTES_30, controller.state.value.preset)
    }

    @Test
    fun release_cancelsTimerWithoutInvokingCallback() {
        controller.selectPreset(SleepTimerPreset.MINUTES_15)
        testDispatcher.scheduler.runCurrent()

        controller.release()
        testDispatcher.scheduler.runCurrent()

        assertEquals(0, elapsedCount)
    }
}
