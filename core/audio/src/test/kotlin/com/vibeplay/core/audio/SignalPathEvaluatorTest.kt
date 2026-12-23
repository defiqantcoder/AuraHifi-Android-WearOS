package com.vibeplay.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalPathEvaluatorTest {

    private fun usbDac(
        name: String = "FiiO KA17",
        rates: List<Int> = listOf(44_100, 48_000, 96_000, 192_000),
    ) = DacDevice(
        id = "usb-1",
        name = name,
        type = OutputType.USB_DAC,
        supportedSampleRatesHz = rates,
        supportsExclusiveMode = true,
        isUsbPermissionGranted = true,
    )

    private fun speakerDevice(
        rates: List<Int> = listOf(48_000),
    ) = DacDevice(
        id = "speaker-1",
        name = "Internal Speaker",
        type = OutputType.SPEAKER,
        supportedSampleRatesHz = rates,
        supportsExclusiveMode = false,
    )

    @Test
    fun directUsbBitPerfect_whenUsbExclusiveDirectSessionActiveAndNoDsp() {
        val telemetry = Uac2TelemetrySnapshot(
            handle = 42L,
            sampleRateHz = 192_000,
            bitDepth = 24,
            altSetting = 2,
            asyncFeedback = true,
            xruns = 1L,
            droppedFrames = 3L,
            detached = false,
        )
        val result = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "flac",
                sourceSampleRateHz = 192_000,
                sourceBitDepth = 24,
                activeDevice = usbDac(),
                exclusiveModeRequested = true,
                directUsbSessionActive = true,
                android14BitPerfectActive = false,
                activeDspStageNames = emptyList(),
                replayGainAppliedDb = 0f,
                uac2Telemetry = telemetry,
            ),
        )

        assertEquals(OutputTransportMode.DIRECT_USB_BIT_PERFECT, result.transportMode)
        assertTrue(result.isBitPerfect)
        assertEquals(192_000, result.outputSampleRateHz)
        assertEquals(24, result.outputBitDepth)
        assertEquals("FiiO KA17", result.outputDeviceName)
        assertEquals(2, result.activeAltSetting)
        assertTrue(result.asyncFeedbackActive)
        assertEquals(1L, result.xrunCount)
        assertEquals(3L, result.droppedFrames)
        assertTrue(result.activeAddOns.isEmpty())

        assertEquals(3, result.stages.size)
        assertEquals(SignalStageStatus.LOSSLESS, result.stages[0].status)
        assertEquals(SignalStageStatus.BYPASSED, result.stages[1].status)
        assertEquals(SignalStageStatus.LOSSLESS, result.stages[2].status)
    }

    @Test
    fun directUsbSession_notBitPerfectWhenTelemetryBitDepthLowerThanSource() {
        val telemetry = Uac2TelemetrySnapshot(
            sampleRateHz = 96_000,
            bitDepth = 16,
            detached = false,
        )
        val result = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "flac",
                sourceSampleRateHz = 96_000,
                sourceBitDepth = 24,
                activeDevice = usbDac(),
                exclusiveModeRequested = true,
                directUsbSessionActive = true,
                android14BitPerfectActive = false,
                activeDspStageNames = emptyList(),
                uac2Telemetry = telemetry,
            ),
        )

        assertEquals(OutputTransportMode.DIRECT_USB_BIT_PERFECT, result.transportMode)
        assertFalse(result.isBitPerfect)
        assertEquals(16, result.outputBitDepth)
    }

    @Test
    fun android14BitPerfect_whenUsbExclusiveAndAndroid14MixerActive() {
        val result = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "alac",
                sourceSampleRateHz = 96_000,
                sourceBitDepth = 24,
                activeDevice = usbDac(),
                exclusiveModeRequested = true,
                directUsbSessionActive = false,
                android14BitPerfectActive = true,
                activeDspStageNames = emptyList(),
            ),
        )

        assertEquals(OutputTransportMode.ANDROID14_BIT_PERFECT, result.transportMode)
        assertTrue(result.isBitPerfect)
        assertEquals(96_000, result.outputSampleRateHz)
        assertEquals(24, result.outputBitDepth)
        assertNull(result.activeAltSetting)
        assertEquals(SignalStageStatus.LOSSLESS, result.stages[2].status)
    }

    @Test
    fun dspProcessed_overridesDirectUsbBitPerfectWhenAddonEnabled() {
        val result = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "flac",
                sourceSampleRateHz = 96_000,
                sourceBitDepth = 24,
                activeDevice = usbDac(),
                exclusiveModeRequested = true,
                directUsbSessionActive = true,
                android14BitPerfectActive = true,
                activeDspStageNames = listOf("Parametric EQ", "BS2B Crossfeed"),
                uac2Telemetry = Uac2TelemetrySnapshot(sampleRateHz = 96_000, bitDepth = 24),
            ),
        )

        assertEquals(OutputTransportMode.DSP_PROCESSED, result.transportMode)
        assertFalse(result.isBitPerfect)
        assertEquals(listOf("Parametric EQ", "BS2B Crossfeed"), result.activeAddOns)
        assertEquals(96_000, result.outputSampleRateHz)
        assertEquals(SignalStageStatus.SPATIAL, result.stages[1].status)
        assertEquals(SignalStageStatus.SPATIAL, result.stages[2].status)
    }

    @Test
    fun dspProcessed_triggeredByNonZeroReplayGainEvenWithoutDspAddons() {
        val result = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "flac",
                sourceSampleRateHz = 44_100,
                sourceBitDepth = 16,
                activeDevice = usbDac(),
                exclusiveModeRequested = true,
                directUsbSessionActive = true,
                android14BitPerfectActive = false,
                activeDspStageNames = emptyList(),
                replayGainAppliedDb = -4.5f,
            ),
        )

        assertEquals(OutputTransportMode.DSP_PROCESSED, result.transportMode)
        assertFalse(result.isBitPerfect)
        assertEquals(1, result.activeAddOns.size)
        assertTrue(result.activeAddOns.first().startsWith("ReplayGain"))
    }

    @Test
    fun tinyReplayGainWithinTolerance_doesNotTriggerDsp() {
        val result = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "flac",
                sourceSampleRateHz = 44_100,
                sourceBitDepth = 16,
                activeDevice = usbDac(),
                exclusiveModeRequested = true,
                directUsbSessionActive = true,
                android14BitPerfectActive = false,
                activeDspStageNames = emptyList(),
                replayGainAppliedDb = 0.04f,
            ),
        )

        assertEquals(OutputTransportMode.DIRECT_USB_BIT_PERFECT, result.transportMode)
        assertTrue(result.isBitPerfect)
        assertTrue(result.activeAddOns.isEmpty())
    }

    @Test
    fun resampled_whenSourceRateNotSupportedBySystemOutputDevice() {
        val result = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "flac",
                sourceSampleRateHz = 96_000,
                sourceBitDepth = 24,
                activeDevice = speakerDevice(rates = listOf(48_000)),
                exclusiveModeRequested = false,
                directUsbSessionActive = false,
                android14BitPerfectActive = false,
                activeDspStageNames = emptyList(),
            ),
        )

        assertEquals(OutputTransportMode.RESAMPLED, result.transportMode)
        assertFalse(result.isBitPerfect)
        assertEquals(48_000, result.outputSampleRateHz)
        assertEquals(SignalStageStatus.WARNING, result.stages[2].status)
    }

    @Test
    fun fallbackAaudio_whenSourceRateMatchesDeviceWithoutExclusiveLock() {
        val result = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "flac",
                sourceSampleRateHz = 48_000,
                sourceBitDepth = 24,
                activeDevice = null,
                exclusiveModeRequested = false,
                directUsbSessionActive = false,
                android14BitPerfectActive = false,
                activeDspStageNames = emptyList(),
            ),
        )

        assertEquals(OutputTransportMode.FALLBACK_AAUDIO, result.transportMode)
        assertFalse(result.isBitPerfect)
        assertEquals("Phone Speaker", result.outputDeviceName)
        assertEquals(48_000, result.outputSampleRateHz)
        assertEquals(SignalStageStatus.WARNING, result.stages[2].status)
    }

    @Test
    fun usbDetach_dropsOutOfBitPerfectIntoFallbackOrResampled() {
        val result = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "flac",
                sourceSampleRateHz = 192_000,
                sourceBitDepth = 24,
                activeDevice = usbDac(rates = listOf(48_000)),
                exclusiveModeRequested = true,
                directUsbSessionActive = true,
                android14BitPerfectActive = false,
                activeDspStageNames = emptyList(),
                uac2Telemetry = Uac2TelemetrySnapshot(detached = true),
            ),
        )

        assertEquals(OutputTransportMode.RESAMPLED, result.transportMode)
        assertFalse(result.isBitPerfect)
        assertEquals(48_000, result.outputSampleRateHz)
    }

    @Test
    fun disablingDirectUsbfs_fallsBackToAndroid14BitPerfectWhenSupported() {
        val result = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = "flac",
                sourceSampleRateHz = 96_000,
                sourceBitDepth = 24,
                activeDevice = usbDac(),
                exclusiveModeRequested = true,
                directUsbSessionActive = false,
                android14BitPerfectActive = true,
                activeDspStageNames = emptyList(),
                uac2Telemetry = null,
            ),
        )

        assertEquals(OutputTransportMode.ANDROID14_BIT_PERFECT, result.transportMode)
        assertTrue(result.isBitPerfect)
        assertEquals(96_000, result.outputSampleRateHz)
        assertNull(result.activeAltSetting)
    }
}
