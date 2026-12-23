package com.vibeplay.core.model

import kotlinx.serialization.Serializable

/**
 * Shared fallback display names for audio output hardware across non-UI modules
 * (`:core:audio`, `:core:database`).
 */
object AudioOutputDefaults {
    const val PHONE_SPEAKER: String = "Phone Speaker"
    const val USB_AUDIO_DAC: String = "USB Audio DAC"
    const val WIRED_HEADPHONES: String = "Wired Headphones"
    const val BLUETOOTH_AUDIO: String = "Bluetooth Audio"
}

@Serializable
enum class OutputType {
    SPEAKER,
    WIRED_HEADSET,
    BLUETOOTH,
    USB_DAC,
}

@Serializable
enum class OutputTransportMode {
    DIRECT_USB_BIT_PERFECT,
    ANDROID14_BIT_PERFECT,
    DSP_PROCESSED,
    RESAMPLED,
    FALLBACK_AAUDIO,
}

@Serializable
enum class SignalStageStatus {
    LOSSLESS,
    SPATIAL,
    WARNING,
    ERROR,
    BYPASSED,
}

@Serializable
data class DacDevice(
    val id: String,
    val name: String,
    val type: OutputType,
    val supportedSampleRatesHz: List<Int>,
    val supportsExclusiveMode: Boolean,
    val isUsbPermissionGranted: Boolean = false,
    val vendorName: String? = null,
    val usbVidPid: String? = null,
    val supportedBitDepths: List<Int> = listOf(16, 24),
    val supportsHardwareVolume: Boolean = false,
)

@Serializable
data class SignalPathStage(
    val id: String,
    val order: Int,
    val name: String,
    val kind: String,
    val detail: String,
    val status: SignalStageStatus,
    val telemetryText: String,
)

@Serializable
data class SignalPath(
    val sourceCodec: String,
    val sourceSampleRateHz: Int,
    val sourceBitDepth: Int,
    val activeAddOns: List<String> = emptyList(),
    val outputDeviceName: String,
    val outputSampleRateHz: Int,
    val isBitPerfect: Boolean,
    val outputBitDepth: Int = sourceBitDepth,
    val transportMode: OutputTransportMode = if (isBitPerfect) {
        OutputTransportMode.DIRECT_USB_BIT_PERFECT
    } else {
        OutputTransportMode.FALLBACK_AAUDIO
    },
    val activeAltSetting: Int? = null,
    val asyncFeedbackActive: Boolean = false,
    val xrunCount: Long = 0L,
    val droppedFrames: Long = 0L,
    val stages: List<SignalPathStage> = emptyList(),
)

@Serializable
enum class PlaybackStatus {
    IDLE,
    BUFFERING,
    PLAYING,
    PAUSED,
    STOPPED,
    ERROR,
}

@Serializable
enum class RepeatMode {
    OFF,
    ALL,
    ONE,
}

@Serializable
data class PlaybackState(
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    val currentTrackId: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val playbackSpeed: Float = 1.0f,
    val queueTrackIds: List<String> = emptyList(),
    val currentQueueIndex: Int = -1,
    val signalPath: SignalPath? = null,
)
