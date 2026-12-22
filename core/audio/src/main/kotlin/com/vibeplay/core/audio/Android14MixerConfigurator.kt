package com.vibeplay.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build

/**
 * Configures Android 14+ (API 34+) `AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT`
 * for USB audio outputs when direct `usbfs` exclusive claim is not active and no DSP add-ons
 * are enabled.
 */
class Android14MixerConfigurator(context: Context) {

    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val mediaAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    fun tryEnableBitPerfect(
        deviceInfo: AudioDeviceInfo?,
        sampleRateHz: Int,
        bitDepth: Int,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || deviceInfo == null) {
            return false
        }
        val targetEncoding = when (bitDepth) {
            16 -> AudioFormat.ENCODING_PCM_16BIT
            24 -> AudioFormat.ENCODING_PCM_24BIT_PACKED
            32 -> AudioFormat.ENCODING_PCM_32BIT
            else -> AudioFormat.ENCODING_PCM_24BIT_PACKED
        }

        val supported = runCatching {
            audioManager.getSupportedMixerAttributes(deviceInfo)
        }.getOrDefault(emptyList())

        val matching = supported.firstOrNull { attrs ->
            attrs.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                attrs.format.sampleRate == sampleRateHz &&
                attrs.format.encoding == targetEncoding
        } ?: supported.firstOrNull { attrs ->
            attrs.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                attrs.format.sampleRate == sampleRateHz
        } ?: return false

        return runCatching {
            audioManager.setPreferredMixerAttributes(mediaAudioAttributes, deviceInfo, matching)
        }.getOrDefault(false)
    }

    fun clearPreferredMixer(deviceInfo: AudioDeviceInfo?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || deviceInfo == null) {
            return
        }
        runCatching {
            audioManager.clearPreferredMixerAttributes(mediaAudioAttributes, deviceInfo)
        }
    }
}
