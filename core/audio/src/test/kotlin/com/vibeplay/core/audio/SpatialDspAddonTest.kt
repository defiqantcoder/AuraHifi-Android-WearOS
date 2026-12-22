package com.vibeplay.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialDspAddonTest {

    private val fiioKa15 = DacDevice(
        id = "usb:1",
        name = "FiiO KA15",
        type = OutputType.USB_DAC,
        supportedSampleRatesHz = listOf(44_100, 48_000, 96_000, 192_000),
        supportsExclusiveMode = true,
        isUsbPermissionGranted = true,
        supportedBitDepths = listOf(16, 24, 32),
        supportsHardwareVolume = true,
    )

    @Test
    fun spatialAddonStartsBypassedAndTransitionsDirectUsbToDspProcessedAndBack() {
        var notifications = 0
        val addon = SpatialDspAddon(
            sampleRateHz = 96_000,
            nativeHandleFactory = { 0L },
            onStateChanged = { notifications++ },
        )

        assertFalse(addon.isEnabled)
        assertTrue(addon.activeStageNames().isEmpty())

        // Baseline: direct USB bit-perfect
        val basePath = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "FLAC",
                sourceSampleRateHz = 96_000,
                sourceBitDepth = 24,
                activeDevice = fiioKa15,
                exclusiveModeRequested = true,
                directUsbSessionActive = true,
                android14BitPerfectActive = false,
                activeDspStageNames = addon.activeStageNames(),
                uac2Telemetry = Uac2TelemetrySnapshot(
                    sampleRateHz = 96_000,
                    bitDepth = 24,
                    altSetting = 2,
                    asyncFeedback = true,
                    xruns = 0L,
                    droppedFrames = 0L,
                    detached = false,
                ),
            ),
        )
        assertEquals(OutputTransportMode.DIRECT_USB_BIT_PERFECT, basePath.transportMode)
        assertTrue(basePath.isBitPerfect)

        // Enable BS2B -> transitions to DSP_PROCESSED while preserving USB sample rate
        addon.setBs2b(enabled = true, preset = Bs2bPreset.CMOY)
        assertTrue(addon.isEnabled)
        assertEquals(listOf("BS2B (CMoy)"), addon.activeStageNames())
        assertEquals(1, notifications)

        // Enable SOFA HRTF & PEQ -> exact stage list reported
        addon.setSofaHrtf(enabled = true, roomRadiusMeters = 3.2f, azimuthDeg = 42f, elevationDeg = 18f)
        val customBands = PeqBandConfig.defaultTenBands().toMutableList()
        customBands[0] = customBands[0].copy(gainDb = 4.5)
        customBands[5] = customBands[5].copy(gainDb = -2.0)
        addon.setPeq(enabled = true, preampDb = -4.5, bands = customBands)

        val dspPath = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "FLAC",
                sourceSampleRateHz = 96_000,
                sourceBitDepth = 24,
                activeDevice = fiioKa15,
                exclusiveModeRequested = true,
                directUsbSessionActive = true,
                android14BitPerfectActive = false,
                activeDspStageNames = addon.activeStageNames(),
                uac2Telemetry = Uac2TelemetrySnapshot(
                    sampleRateHz = 96_000,
                    bitDepth = 24,
                    altSetting = 2,
                    asyncFeedback = true,
                    xruns = 0L,
                    droppedFrames = 0L,
                    detached = false,
                ),
            ),
        )
        assertEquals(OutputTransportMode.DSP_PROCESSED, dspPath.transportMode)
        assertFalse(dspPath.isBitPerfect)
        assertEquals(96_000, dspPath.outputSampleRateHz)
        assertEquals(3, dspPath.activeAddOns.size)
        assertTrue(dspPath.activeAddOns.any { it.contains("10-Band PEQ (2 active)") })
        assertTrue(dspPath.activeAddOns.any { it.contains("BS2B (CMoy)") })
        assertTrue(dspPath.activeAddOns.any { it.contains("SOFA HRTF (SADIE D1 Neutral)") })

        // Bypass all -> immediately restores DIRECT_USB_BIT_PERFECT
        addon.bypassAll()
        assertFalse(addon.isEnabled)
        assertTrue(addon.activeStageNames().isEmpty())

        val restoredPath = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "FLAC",
                sourceSampleRateHz = 96_000,
                sourceBitDepth = 24,
                activeDevice = fiioKa15,
                exclusiveModeRequested = true,
                directUsbSessionActive = true,
                android14BitPerfectActive = false,
                activeDspStageNames = addon.activeStageNames(),
                uac2Telemetry = Uac2TelemetrySnapshot(
                    sampleRateHz = 96_000,
                    bitDepth = 24,
                    altSetting = 2,
                    asyncFeedback = true,
                    xruns = 0L,
                    droppedFrames = 0L,
                    detached = false,
                ),
            ),
        )
        assertEquals(OutputTransportMode.DIRECT_USB_BIT_PERFECT, restoredPath.transportMode)
        assertTrue(restoredPath.isBitPerfect)
        assertTrue(restoredPath.activeAddOns.isEmpty())
    }

    @Test
    fun sofaGeometryParametersAreSafelyClamped() {
        val addon = SpatialDspAddon(nativeHandleFactory = { 0L })
        addon.setSofaHrtf(enabled = true, roomRadiusMeters = 50f, azimuthDeg = 300f, elevationDeg = -100f)
        val s = addon.state.value
        assertEquals(8.0f, s.roomRadiusMeters, 0.001f)
        assertEquals(175.0f, s.azimuthDeg, 0.001f)
        assertEquals(-45.0f, s.elevationDeg, 0.001f)
    }
}
