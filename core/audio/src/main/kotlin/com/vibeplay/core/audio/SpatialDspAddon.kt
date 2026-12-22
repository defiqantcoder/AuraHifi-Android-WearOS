package com.vibeplay.core.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Bs2bPreset(val id: Int, val label: String) {
    DEFAULT(0, "Default"),
    CMOY(1, "CMoy"),
    JMEIER(2, "Jan Meier"),
}

enum class PeqFilterType(val id: Int) {
    PEAKING(0),
    LOW_SHELF(1),
    HIGH_SHELF(2),
}

data class PeqBandConfig(
    val frequencyHz: Double,
    val gainDb: Double = 0.0,
    val qFactor: Double = 1.41,
    val filterType: PeqFilterType = PeqFilterType.PEAKING,
    val enabled: Boolean = true,
) {
    companion object {
        fun defaultTenBands(): List<PeqBandConfig> = listOf(
            PeqBandConfig(32.0, 0.0, 0.71, PeqFilterType.LOW_SHELF, true),
            PeqBandConfig(64.0, 0.0, 1.41, PeqFilterType.PEAKING, true),
            PeqBandConfig(125.0, 0.0, 1.41, PeqFilterType.PEAKING, true),
            PeqBandConfig(250.0, 0.0, 1.41, PeqFilterType.PEAKING, true),
            PeqBandConfig(500.0, 0.0, 1.41, PeqFilterType.PEAKING, true),
            PeqBandConfig(1_000.0, 0.0, 1.41, PeqFilterType.PEAKING, true),
            PeqBandConfig(2_000.0, 0.0, 1.41, PeqFilterType.PEAKING, true),
            PeqBandConfig(4_000.0, 0.0, 1.41, PeqFilterType.PEAKING, true),
            PeqBandConfig(8_000.0, 0.0, 1.41, PeqFilterType.PEAKING, true),
            PeqBandConfig(16_000.0, 0.0, 0.71, PeqFilterType.HIGH_SHELF, true),
        )
    }
}

data class SpatialDspState(
    val bs2bEnabled: Boolean = false,
    val bs2bPreset: Bs2bPreset = Bs2bPreset.DEFAULT,
    val sofaHrtfEnabled: Boolean = false,
    val sofaProfileName: String = "SADIE D1 Neutral",
    val roomRadiusMeters: Float = 2.4f,
    val azimuthDeg: Float = 30.0f,
    val elevationDeg: Float = 12.0f,
    val peqEnabled: Boolean = false,
    val preampDb: Double = 0.0,
    val peqBands: List<PeqBandConfig> = PeqBandConfig.defaultTenBands(),
    val activeAutoEqProfile: String? = null,
) {
    val isAnyEnabled: Boolean
        get() = bs2bEnabled || sofaHrtfEnabled || peqEnabled

    fun activeStageNames(): List<String> = buildList {
        if (peqEnabled) {
            val profile = activeAutoEqProfile
            if (profile != null) {
                add("AutoEQ ($profile)")
            } else {
                val activeCount = peqBands.count { it.enabled && kotlin.math.abs(it.gainDb) >= 0.05 }
                add("10-Band PEQ ($activeCount active)")
            }
        }
        if (bs2bEnabled) {
            add("BS2B (${bs2bPreset.label})")
        }
        if (sofaHrtfEnabled) {
            add("SOFA HRTF ($sofaProfileName)")
        }
    }
}

/**
 * Modular [AudioDspAddon] wrapping `:native:spatial-addon` (PEQ/AutoEQ + BS2B + SADIE D1 SOFA HRTF).
 *
 * Strictly bit-transparent when all stages are disabled. Enabling any stage immediately exposes
 * exact active stage metadata via [activeStageNames] and triggers [onStateChanged] so
 * [VibePlayAudioEngine] transitions [SignalPath] between `DIRECT_USB_BIT_PERFECT` and
 * `DSP_PROCESSED` without tearing down the active USB DAC ring buffer.
 */
class SpatialDspAddon(
    sampleRateHz: Int = 48_000,
    private val nativeHandleFactory: (Int) -> Long = NativeSpatialBridge::create,
    private val onStateChanged: () -> Unit = {},
) : AudioDspAddon {

    override val id: String = ADDON_ID
    override val displayName: String
        get() = _state.value.activeStageNames().joinToString(" → ").ifEmpty { "Spatial & PEQ" }

    override val isEnabled: Boolean
        get() = _state.value.isAnyEnabled

    private val _state = MutableStateFlow(SpatialDspState())
    val state: StateFlow<SpatialDspState> = _state.asStateFlow()

    @Volatile private var handle: Long = nativeHandleFactory(sampleRateHz)
    @Volatile private var currentChannels: Int = 2

    fun activeStageNames(): List<String> = _state.value.activeStageNames()

    fun setBs2b(enabled: Boolean, preset: Bs2bPreset = _state.value.bs2bPreset) {
        _state.value = _state.value.copy(bs2bEnabled = enabled, bs2bPreset = preset)
        NativeSpatialBridge.setBs2b(handle, enabled, preset.id)
        onStateChanged()
    }

    fun setSofaHrtf(
        enabled: Boolean,
        roomRadiusMeters: Float = _state.value.roomRadiusMeters,
        azimuthDeg: Float = _state.value.azimuthDeg,
        elevationDeg: Float = _state.value.elevationDeg,
    ) {
        val safeRadius = roomRadiusMeters.coerceIn(0.5f, 8.0f)
        val safeAz = azimuthDeg.coerceIn(5.0f, 175.0f)
        val safeEl = elevationDeg.coerceIn(-45.0f, 80.0f)
        _state.value = _state.value.copy(
            sofaHrtfEnabled = enabled,
            roomRadiusMeters = safeRadius,
            azimuthDeg = safeAz,
            elevationDeg = safeEl,
        )
        NativeSpatialBridge.setSofaHrtf(handle, enabled, safeRadius, safeAz, safeEl)
        onStateChanged()
    }

    fun loadCustomSofa(bytes: ByteArray, profileName: String): Boolean {
        val ok = NativeSpatialBridge.loadSofaBytes(handle, bytes, profileName)
        if (ok) {
            _state.value = _state.value.copy(sofaProfileName = profileName)
            onStateChanged()
        }
        return ok
    }

    fun setPeq(
        enabled: Boolean,
        preampDb: Double = _state.value.preampDb,
        bands: List<PeqBandConfig> = _state.value.peqBands,
    ) {
        val safePreamp = preampDb.coerceIn(-24.0, 12.0)
        _state.value = _state.value.copy(
            peqEnabled = enabled,
            preampDb = safePreamp,
            peqBands = bands,
            activeAutoEqProfile = null,
        )
        pushPeqToNative(enabled, safePreamp, bands)
        onStateChanged()
    }

    fun applyBuiltinAutoEq(profileName: String): Boolean {
        val resolved = NativeSpatialBridge.loadAutoEqPreset(handle, profileName)
        return if (resolved != null) {
            _state.value = _state.value.copy(
                peqEnabled = true,
                activeAutoEqProfile = resolved,
            )
            onStateChanged()
            true
        } else {
            false
        }
    }

    fun applyAutoEqTxt(profileName: String, presetTxt: String): Boolean {
        val resolved = NativeSpatialBridge.applyAutoEqTxt(handle, profileName, presetTxt)
        return if (resolved != null) {
            _state.value = _state.value.copy(
                peqEnabled = true,
                activeAutoEqProfile = resolved,
            )
            onStateChanged()
            true
        } else {
            false
        }
    }

    fun bypassAll() {
        val prev = _state.value
        _state.value = prev.copy(
            bs2bEnabled = false,
            sofaHrtfEnabled = false,
            peqEnabled = false,
            activeAutoEqProfile = null,
        )
        NativeSpatialBridge.setBs2b(handle, false, prev.bs2bPreset.id)
        NativeSpatialBridge.setSofaHrtf(
            handle,
            false,
            prev.roomRadiusMeters,
            prev.azimuthDeg,
            prev.elevationDeg,
        )
        pushPeqToNative(false, 0.0, emptyList())
        onStateChanged()
    }

    override fun configure(sampleRateHz: Int, channels: Int) {
        currentChannels = channels
        NativeSpatialBridge.configure(handle, sampleRateHz)
    }

    override fun processInterleavedF32(buffer: FloatArray, frameCount: Int) {
        if (!isEnabled || currentChannels != 2 || frameCount <= 0) return
        NativeSpatialBridge.processInterleavedF32(handle, buffer, frameCount, currentChannels)
    }

    override fun reset() {
        NativeSpatialBridge.reset(handle)
    }

    fun release() {
        val current = handle
        handle = 0L
        NativeSpatialBridge.destroy(current)
    }

    private fun pushPeqToNative(enabled: Boolean, preampDb: Double, bands: List<PeqBandConfig>) {
        val count = bands.size.coerceAtMost(10)
        val freqs = DoubleArray(count) { bands[it].frequencyHz }
        val gains = DoubleArray(count) { bands[it].gainDb }
        val qs = DoubleArray(count) { bands[it].qFactor }
        val types = IntArray(count) { bands[it].filterType.id }
        val flags = BooleanArray(count) { bands[it].enabled }
        NativeSpatialBridge.setPeq(handle, enabled, preampDb, freqs, gains, qs, types, flags)
    }

    companion object {
        const val ADDON_ID = "com.vibeplay.addon.spatial"
    }
}
