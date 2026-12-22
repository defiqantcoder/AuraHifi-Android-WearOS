package com.vibeplay.core.audio

/**
 * JNI bridge for the optional pure-Rust modular spatial DSP add-on (`libvibeplay_spatial_addon.so`).
 *
 * Exposes controls for:
 * - BS2B headphone crossfeed (DEFAULT / CMOY / JMEIER)
 * - SADIE D1 SOFA HRTF virtualization (room radius, azimuth, elevation, custom `.sofa` bytes)
 * - 10-band f64 Parametric EQ & AutoEQ presets (Oratory1990 Harman + EqualizerAPO text import)
 *
 * Gracefully reports [isNativeLoaded] == false on ABIs where the library is not bundled
 * (e.g., `x86_64` emulators when compiled for `arm64-v8a` only).
 */
object NativeSpatialBridge {

    val isNativeLoaded: Boolean = try {
        System.loadLibrary("vibeplay_spatial_addon")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    fun create(sampleRateHz: Int): Long {
        if (!isNativeLoaded) return 0L
        return nativeCreate(sampleRateHz.coerceIn(8_000, 384_000))
    }

    fun destroy(handle: Long) {
        if (!isNativeLoaded || handle <= 0L) return
        nativeDestroy(handle)
    }

    fun configure(handle: Long, sampleRateHz: Int) {
        if (!isNativeLoaded || handle <= 0L) return
        nativeConfigure(handle, sampleRateHz.coerceIn(8_000, 384_000))
    }

    fun reset(handle: Long) {
        if (!isNativeLoaded || handle <= 0L) return
        nativeReset(handle)
    }

    fun setBs2b(handle: Long, enabled: Boolean, presetId: Int) {
        if (!isNativeLoaded || handle <= 0L) return
        nativeSetBs2b(handle, enabled, presetId)
    }

    fun setSofaHrtf(
        handle: Long,
        enabled: Boolean,
        roomRadiusMeters: Float,
        azimuthDeg: Float,
        elevationDeg: Float,
    ) {
        if (!isNativeLoaded || handle <= 0L) return
        nativeSetSofaHrtf(handle, enabled, roomRadiusMeters, azimuthDeg, elevationDeg)
    }

    fun loadSofaBytes(handle: Long, bytes: ByteArray, profileName: String): Boolean {
        if (!isNativeLoaded || handle <= 0L || bytes.isEmpty()) return false
        return nativeLoadSofaBytes(handle, bytes, profileName)
    }

    fun setPeq(
        handle: Long,
        enabled: Boolean,
        preampDb: Double,
        freqs: DoubleArray,
        gainsDb: DoubleArray,
        qFactors: DoubleArray,
        filterTypes: IntArray,
        bandEnabled: BooleanArray,
    ) {
        if (!isNativeLoaded || handle <= 0L) return
        nativeSetPeq(handle, enabled, preampDb, freqs, gainsDb, qFactors, filterTypes, bandEnabled)
    }

    fun loadAutoEqPreset(handle: Long, profileName: String): String? {
        if (!isNativeLoaded || handle <= 0L) return null
        return nativeLoadAutoEqPreset(handle, profileName)
    }

    fun applyAutoEqTxt(handle: Long, profileName: String, presetTxt: String): String? {
        if (!isNativeLoaded || handle <= 0L) return null
        return nativeApplyAutoEqTxt(handle, profileName, presetTxt)
    }

    fun processInterleavedF32(handle: Long, samples: FloatArray, frameCount: Int, channels: Int) {
        if (!isNativeLoaded || handle <= 0L || frameCount <= 0 || channels != 2) return
        nativeProcessInterleavedF32(handle, samples, frameCount, channels)
    }

    fun activeStagesSummary(handle: Long): String {
        if (!isNativeLoaded || handle <= 0L) return ""
        return nativeActiveStagesSummary(handle)
    }

    @JvmStatic private external fun nativeCreate(sampleRateHz: Int): Long
    @JvmStatic private external fun nativeDestroy(handle: Long)
    @JvmStatic private external fun nativeConfigure(handle: Long, sampleRateHz: Int)
    @JvmStatic private external fun nativeReset(handle: Long)
    @JvmStatic private external fun nativeSetBs2b(handle: Long, enabled: Boolean, presetId: Int)
    @JvmStatic private external fun nativeSetSofaHrtf(
        handle: Long,
        enabled: Boolean,
        roomRadiusMeters: Float,
        azimuthDeg: Float,
        elevationDeg: Float,
    )
    @JvmStatic private external fun nativeLoadSofaBytes(handle: Long, bytes: ByteArray, profileName: String): Boolean
    @JvmStatic private external fun nativeSetPeq(
        handle: Long,
        enabled: Boolean,
        preampDb: Double,
        freqs: DoubleArray,
        gainsDb: DoubleArray,
        qFactors: DoubleArray,
        filterTypes: IntArray,
        bandEnabled: BooleanArray,
    )
    @JvmStatic private external fun nativeLoadAutoEqPreset(handle: Long, profileName: String): String?
    @JvmStatic private external fun nativeApplyAutoEqTxt(handle: Long, profileName: String, presetTxt: String): String?
    @JvmStatic private external fun nativeProcessInterleavedF32(
        handle: Long,
        samples: FloatArray,
        frameCount: Int,
        channels: Int,
    )
    @JvmStatic private external fun nativeActiveStagesSummary(handle: Long): String
}
