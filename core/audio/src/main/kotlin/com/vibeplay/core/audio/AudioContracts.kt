package com.vibeplay.core.audio

import kotlinx.coroutines.flow.StateFlow

typealias DacDevice = com.vibeplay.core.model.DacDevice
typealias OutputType = com.vibeplay.core.model.OutputType
typealias OutputTransportMode = com.vibeplay.core.model.OutputTransportMode
typealias SignalPath = com.vibeplay.core.model.SignalPath
typealias SignalPathStage = com.vibeplay.core.model.SignalPathStage
typealias SignalStageStatus = com.vibeplay.core.model.SignalStageStatus

/**
 * Monitors connected audio outputs (speaker, wired headset, Bluetooth, external USB DACs)
 * via Android AudioManager + UsbManager without claiming USB interfaces in Kotlin.
 */
interface DacMonitor {
    val devices: StateFlow<List<DacDevice>>
    val activeDevice: StateFlow<DacDevice?>

    fun requestUsbPermission(deviceId: String)
    fun refresh()
}

/**
 * Core audio playback engine contract supporting direct UAC2 USB DAC output,
 * Android 14+ AudioMixerAttributes bit-perfect routing, and AAudio/Oboe fallback.
 */
interface AudioEngine {
    val isPlaying: StateFlow<Boolean>
    val positionMs: StateFlow<Long>
    val durationMs: StateFlow<Long>
    val signalPath: StateFlow<SignalPath?>

    suspend fun load(trackId: String, uri: String, autoPlay: Boolean = true)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    suspend fun setOutputDevice(deviceId: String): Boolean
    suspend fun setExclusiveMode(enabled: Boolean): Boolean
    fun release()
}

/**
 * Modular post-decode, pre-output DSP add-on hook (PEQ, AutoEQ, BS2B, SOFA HRTF).
 * Enabling any add-on transitions SignalPath from bit-perfect to DspProcessed.
 */
interface AudioDspAddon {
    val id: String
    val displayName: String
    val isEnabled: Boolean

    fun configure(sampleRateHz: Int, channels: Int)
    fun processInterleavedF32(buffer: FloatArray, frameCount: Int)
    fun reset()
}
