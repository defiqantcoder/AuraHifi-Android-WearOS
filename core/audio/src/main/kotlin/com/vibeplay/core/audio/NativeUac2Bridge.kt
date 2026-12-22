package com.vibeplay.core.audio

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Uac2TelemetrySnapshot(
    val handle: Long = -1L,
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val volumeDb: Float = -40.0f,
    val altSetting: Int = 0,
    val asyncFeedback: Boolean = false,
    val feedbackPackets: Long = 0L,
    val urbsSubmitted: Long = 0L,
    val xruns: Long = 0L,
    val droppedFrames: Long = 0L,
    val detached: Boolean = false,
    val ringBufferedBytes: Int = 0,
)

/**
 * JNI bridge to `:native:uac2-transport` (`libvibeplay_uac2_transport.so`).
 *
 * Contract: Kotlin obtains a duplicated USB file descriptor from `UsbDeviceConnection.fileDescriptor`
 * WITHOUT calling `UsbDeviceConnection.claimInterface()` first, and keeps the `UsbDeviceConnection`
 * alive until [closeSession] finishes native URB teardown.
 */
object NativeUac2Bridge {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var loaded: Boolean = false

    val isNativeLoaded: Boolean
        get() {
            ensureLoaded()
            return loaded
        }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            loaded = try {
                System.loadLibrary("vibeplay_uac2_transport")
                true
            } catch (_: UnsatisfiedLinkError) {
                false
            }
        }
    }

    fun engineBanner(): String =
        if (isNativeLoaded) nativeEngineVersion() else "uac2-transport (not loaded)"

    fun openSession(usbFd: Int, sampleRateHz: Int, bitDepth: Int): Long {
        if (!isNativeLoaded) return -1L
        return nativeOpenSession(usbFd, sampleRateHz, bitDepth)
    }

    fun writePcm(sessionHandle: Long, pcmBytes: ByteArray, length: Int = pcmBytes.size): Int {
        if (!isNativeLoaded || sessionHandle <= 0L || length <= 0) return 0
        return nativeWritePcm(sessionHandle, pcmBytes, length)
    }

    fun setVolumeDb(sessionHandle: Long, attenuationDb: Float): Boolean {
        if (!isNativeLoaded || sessionHandle <= 0L) return false
        return nativeSetVolumeDb(sessionHandle, attenuationDb)
    }

    fun telemetryJson(sessionHandle: Long): String {
        if (!isNativeLoaded || sessionHandle <= 0L) return "{}"
        return nativeGetTelemetryJson(sessionHandle)
    }

    fun readTelemetry(sessionHandle: Long): Uac2TelemetrySnapshot? {
        if (!isNativeLoaded || sessionHandle <= 0L) return null
        return runCatching {
            json.decodeFromString<Uac2TelemetrySnapshot>(telemetryJson(sessionHandle))
        }.getOrNull()
    }

    fun closeSession(sessionHandle: Long) {
        if (!isNativeLoaded || sessionHandle <= 0L) return
        nativeCloseSession(sessionHandle)
    }

    @JvmStatic
    private external fun nativeEngineVersion(): String

    @JvmStatic
    private external fun nativeOpenSession(usbFd: Int, sampleRateHz: Int, bitDepth: Int): Long

    @JvmStatic
    private external fun nativeWritePcm(sessionHandle: Long, pcmBytes: ByteArray, length: Int): Int

    @JvmStatic
    private external fun nativeSetVolumeDb(sessionHandle: Long, attenuationDb: Float): Boolean

    @JvmStatic
    private external fun nativeGetTelemetryJson(sessionHandle: Long): String

    @JvmStatic
    private external fun nativeCloseSession(sessionHandle: Long)
}
