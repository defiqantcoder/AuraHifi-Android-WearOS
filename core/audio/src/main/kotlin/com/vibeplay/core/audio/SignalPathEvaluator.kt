package com.vibeplay.core.audio

import com.vibeplay.core.model.AudioOutputDefaults

/**
 * Pure, honest telemetry evaluator that determines the exact [OutputTransportMode] and
 * builds structured [SignalPathStage] entries.
 *
 * Non-negotiable honesty rules:
 * - Any enabled DSP/EQ/Spatial add-on or software ReplayGain immediately forces
 *   [OutputTransportMode.DSP_PROCESSED] and `isBitPerfect = false`.
 * - USB DAC detach or failed exclusive claim drops immediately out of bit-perfect lock
 *   into [OutputTransportMode.FALLBACK_AAUDIO] or [OutputTransportMode.RESAMPLED].
 */
object SignalPathEvaluator {

    data class EvaluationInput(
        val sourceCodec: String,
        val sourceSampleRateHz: Int,
        val sourceBitDepth: Int,
        val activeDevice: DacDevice?,
        val exclusiveModeRequested: Boolean,
        val directUsbSessionActive: Boolean,
        val android14BitPerfectActive: Boolean,
        val activeDspStageNames: List<String>,
        val replayGainAppliedDb: Float = 0f,
        val uac2Telemetry: Uac2TelemetrySnapshot? = null,
    )

    fun evaluate(input: EvaluationInput): SignalPath {
        val deviceName = input.activeDevice?.name ?: AudioOutputDefaults.PHONE_SPEAKER
        val dspNames = buildList {
            addAll(input.activeDspStageNames)
            if (kotlin.math.abs(input.replayGainAppliedDb) > 0.05f) {
                add("ReplayGain (%+.1f dB)".format(input.replayGainAppliedDb))
            }
        }
        val hasDsp = dspNames.isNotEmpty()
        val isUsb = input.activeDevice?.type == OutputType.USB_DAC
        val usbDetached = input.uac2Telemetry?.detached == true

        val transportMode: OutputTransportMode
        val outputSampleRateHz: Int
        val outputBitDepth: Int
        val isBitPerfect: Boolean

        when {
            hasDsp -> {
                transportMode = OutputTransportMode.DSP_PROCESSED
                outputSampleRateHz = if (input.directUsbSessionActive && !usbDetached) {
                    input.uac2Telemetry?.sampleRateHz?.takeIf { it > 0 } ?: input.sourceSampleRateHz
                } else {
                    selectSystemOutputRate(input.sourceSampleRateHz, input.activeDevice)
                }
                outputBitDepth = input.sourceBitDepth
                isBitPerfect = false
            }

            isUsb && input.exclusiveModeRequested && input.directUsbSessionActive && !usbDetached -> {
                transportMode = OutputTransportMode.DIRECT_USB_BIT_PERFECT
                outputSampleRateHz =
                    input.uac2Telemetry?.sampleRateHz?.takeIf { it > 0 } ?: input.sourceSampleRateHz
                outputBitDepth =
                    input.uac2Telemetry?.bitDepth?.takeIf { it > 0 } ?: input.sourceBitDepth
                isBitPerfect = outputSampleRateHz == input.sourceSampleRateHz &&
                    outputBitDepth >= input.sourceBitDepth
            }

            isUsb && input.exclusiveModeRequested && input.android14BitPerfectActive -> {
                transportMode = OutputTransportMode.ANDROID14_BIT_PERFECT
                outputSampleRateHz = input.sourceSampleRateHz
                outputBitDepth = input.sourceBitDepth
                isBitPerfect = true
            }

            else -> {
                outputSampleRateHz = selectSystemOutputRate(input.sourceSampleRateHz, input.activeDevice)
                outputBitDepth = input.sourceBitDepth
                isBitPerfect = false
                transportMode = if (outputSampleRateHz != input.sourceSampleRateHz) {
                    OutputTransportMode.RESAMPLED
                } else {
                    OutputTransportMode.FALLBACK_AAUDIO
                }
            }
        }

        val stages = buildList {
            add(
                SignalPathStage(
                    id = "source",
                    order = 1,
                    name = "Source",
                    kind = "DECODER",
                    detail = "${input.sourceCodec.uppercase()} · ${input.sourceBitDepth}-bit / ${formatKhz(input.sourceSampleRateHz)}",
                    status = SignalStageStatus.LOSSLESS,
                    telemetryText = "${input.sourceCodec.uppercase()} · ${input.sourceBitDepth}/${input.sourceSampleRateHz / 1000}",
                ),
            )
            add(
                SignalPathStage(
                    id = "dsp",
                    order = 2,
                    name = "DSP / Add-Ons",
                    kind = "DSP",
                    detail = if (hasDsp) dspNames.joinToString(" → ") else "Bypassed (Bit-Exact)",
                    status = if (hasDsp) SignalStageStatus.SPATIAL else SignalStageStatus.BYPASSED,
                    telemetryText = if (hasDsp) "${dspNames.size} ACTIVE" else "BYPASSED",
                ),
            )
            val outputStatus = when (transportMode) {
                OutputTransportMode.DIRECT_USB_BIT_PERFECT,
                OutputTransportMode.ANDROID14_BIT_PERFECT,
                -> SignalStageStatus.LOSSLESS
                OutputTransportMode.DSP_PROCESSED -> SignalStageStatus.SPATIAL
                OutputTransportMode.RESAMPLED,
                OutputTransportMode.FALLBACK_AAUDIO,
                -> SignalStageStatus.WARNING
            }
            val transportLabel = when (transportMode) {
                OutputTransportMode.DIRECT_USB_BIT_PERFECT -> "UAC2 FD Direct · Bit-Perfect"
                OutputTransportMode.ANDROID14_BIT_PERFECT -> "Android 14 AudioMixer · Bit-Perfect"
                OutputTransportMode.DSP_PROCESSED -> "DSP Processed · ${formatKhz(outputSampleRateHz)}"
                OutputTransportMode.RESAMPLED -> "Android Mixer Resampled · ${formatKhz(outputSampleRateHz)}"
                OutputTransportMode.FALLBACK_AAUDIO -> "AAudio Fallback · ${formatKhz(outputSampleRateHz)}"
            }
            add(
                SignalPathStage(
                    id = "output",
                    order = 3,
                    name = "Output",
                    kind = "OUTPUT",
                    detail = "$deviceName · $transportLabel",
                    status = outputStatus,
                    telemetryText = transportLabel,
                ),
            )
        }

        return SignalPath(
            sourceCodec = input.sourceCodec,
            sourceSampleRateHz = input.sourceSampleRateHz,
            sourceBitDepth = input.sourceBitDepth,
            activeAddOns = dspNames,
            outputDeviceName = deviceName,
            outputSampleRateHz = outputSampleRateHz,
            outputBitDepth = outputBitDepth,
            isBitPerfect = isBitPerfect,
            transportMode = transportMode,
            activeAltSetting = input.uac2Telemetry?.altSetting?.takeIf { it > 0 },
            asyncFeedbackActive = input.uac2Telemetry?.asyncFeedback == true,
            xrunCount = input.uac2Telemetry?.xruns ?: 0L,
            droppedFrames = input.uac2Telemetry?.droppedFrames ?: 0L,
            stages = stages,
        )
    }

    private fun selectSystemOutputRate(sourceRate: Int, device: DacDevice?): Int {
        val supported = device?.supportedSampleRatesHz.orEmpty()
        return if (sourceRate in supported) sourceRate else 48_000
    }

    private fun formatKhz(rateHz: Int): String = "%.1f kHz".format(rateHz / 1000.0)
}
