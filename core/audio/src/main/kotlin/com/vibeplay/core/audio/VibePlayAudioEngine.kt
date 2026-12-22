package com.vibeplay.core.audio

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.vibeplay.core.model.RepeatMode
import com.vibeplay.core.model.Track
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.pow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class ReplayGainMode {
    OFF,
    TRACK,
    ALBUM,
}

/**
 * Post-decode Media3 [AudioProcessor] that:
 * 1. Remains 100% bit-exact passthrough when no DSP add-ons or ReplayGain are active.
 * 2. Executes modular [AudioDspAddon] stages + ReplayGain when enabled.
 * 3. Taps PCM straight into `:native:uac2-transport` when a direct USB FD session is open.
 */
@OptIn(UnstableApi::class)
internal class VibePlayPcmBridgeProcessor(
    private val activeDspAddons: () -> List<AudioDspAddon>,
    private val replayGainLinear: () -> Float,
    private val directUsbSessionProvider: () -> ActiveUsbDirectSession?,
) : BaseAudioProcessor() {

    private var scratchFloats = FloatArray(0)
    private var scratchPcmBytes = ByteArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val addons = activeDspAddons()
        addons.forEach { it.configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount) }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val addons = activeDspAddons().filter { it.isEnabled }
        val gain = replayGainLinear()
        val directSession = directUsbSessionProvider()
        val needsProcessing = addons.isNotEmpty() || kotlin.math.abs(gain - 1.0f) > 0.001f

        val outBuf = replaceOutputBuffer(remaining)

        if (!needsProcessing && directSession == null) {
            // 100% bit-exact passthrough
            outBuf.put(inputBuffer)
            outBuf.flip()
            return
        }

        if (scratchPcmBytes.size < remaining) {
            scratchPcmBytes = ByteArray(remaining)
        }
        inputBuffer.get(scratchPcmBytes, 0, remaining)

        if (needsProcessing) {
            val channelCount = inputAudioFormat.channelCount.coerceAtLeast(1)
            when (inputAudioFormat.encoding) {
                C.ENCODING_PCM_16BIT -> {
                    val sampleCount = remaining / 2
                    ensureFloatCapacity(sampleCount)
                    val leBuf = ByteBuffer.wrap(scratchPcmBytes, 0, remaining).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until sampleCount) {
                        scratchFloats[i] = (leBuf.short.toFloat() / 32768f) * gain
                    }
                    runDspChain(addons, sampleCount / channelCount)
                    leBuf.clear()
                    for (i in 0 until sampleCount) {
                        val clamped = (scratchFloats[i].coerceIn(-1.0f, 1.0f) * 32767f).toInt().toShort()
                        leBuf.putShort(clamped)
                    }
                }

                C.ENCODING_PCM_FLOAT -> {
                    val sampleCount = remaining / 4
                    ensureFloatCapacity(sampleCount)
                    val leBuf = ByteBuffer.wrap(scratchPcmBytes, 0, remaining).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until sampleCount) {
                        scratchFloats[i] = leBuf.float * gain
                    }
                    runDspChain(addons, sampleCount / channelCount)
                    leBuf.clear()
                    for (i in 0 until sampleCount) {
                        leBuf.putFloat(scratchFloats[i].coerceIn(-1.0f, 1.0f))
                    }
                }

                C.ENCODING_PCM_24BIT -> {
                    val sampleCount = remaining / 3
                    ensureFloatCapacity(sampleCount)
                    var offset = 0
                    for (i in 0 until sampleCount) {
                        val b0 = scratchPcmBytes[offset].toInt() and 0xFF
                        val b1 = scratchPcmBytes[offset + 1].toInt() and 0xFF
                        val b2 = scratchPcmBytes[offset + 2].toInt() // sign-extended MSB
                        val sample24 = (b2 shl 16) or (b1 shl 8) or b0
                        scratchFloats[i] = (sample24.toFloat() / 8_388_608f) * gain
                        offset += 3
                    }
                    runDspChain(addons, sampleCount / channelCount)
                    offset = 0
                    for (i in 0 until sampleCount) {
                        val out24 = (scratchFloats[i].coerceIn(-1.0f, 1.0f) * 8_388_607f).toInt()
                        scratchPcmBytes[offset] = (out24 and 0xFF).toByte()
                        scratchPcmBytes[offset + 1] = ((out24 ushr 8) and 0xFF).toByte()
                        scratchPcmBytes[offset + 2] = ((out24 ushr 16) and 0xFF).toByte()
                        offset += 3
                    }
                }

                C.ENCODING_PCM_32BIT -> {
                    val sampleCount = remaining / 4
                    ensureFloatCapacity(sampleCount)
                    val leBuf = ByteBuffer.wrap(scratchPcmBytes, 0, remaining).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until sampleCount) {
                        scratchFloats[i] = (leBuf.int.toDouble() / 2_147_483_648.0).toFloat() * gain
                    }
                    runDspChain(addons, sampleCount / channelCount)
                    leBuf.clear()
                    for (i in 0 until sampleCount) {
                        val out32 = (scratchFloats[i].coerceIn(-1.0f, 1.0f).toDouble() * 2_147_483_647.0).toInt()
                        leBuf.putInt(out32)
                    }
                }
            }
        }

        if (directSession != null) {
            NativeUac2Bridge.writePcm(directSession.nativeSessionHandle, scratchPcmBytes, remaining)
            // Keep system AudioTrack silent while direct USB DAC owns playback exclusively
            for (i in 0 until remaining) {
                outBuf.put(0)
            }
        } else {
            outBuf.put(scratchPcmBytes, 0, remaining)
        }
        outBuf.flip()
    }

    override fun onFlush() {
        activeDspAddons().forEach { it.reset() }
    }

    private fun ensureFloatCapacity(sampleCount: Int) {
        if (scratchFloats.size < sampleCount) {
            scratchFloats = FloatArray(sampleCount)
        }
    }

    private fun runDspChain(addons: List<AudioDspAddon>, frameCount: Int) {
        for (addon in addons) {
            addon.processInterleavedF32(scratchFloats, frameCount)
        }
    }
}

/**
 * Core Android [AudioEngine] combining Media3 ExoPlayer, Android 14+ AudioMixerAttributes,
 * direct UsbManager UAC2 transport, ReplayGain, gapless playback, optional crossfade (0-12s),
 * playback speed, audio focus/ducking, and honest [SignalPath] telemetry.
 */
@OptIn(UnstableApi::class)
class VibePlayAudioEngine(
    context: Context,
    val dacMonitor: AndroidDacMonitor = AndroidDacMonitor(context),
    private val onTrackCompleted: (trackId: String) -> Unit = {},
    private val onPlaybackTick: (trackId: String, positionMs: Long, durationMs: Long, isPlaying: Boolean) -> Unit = { _, _, _, _ -> },
) : AudioEngine {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mixerConfigurator = Android14MixerConfigurator(appContext)
    private val dspAddons = CopyOnWriteArrayList<AudioDspAddon>()

    private val _isPlaying = MutableStateFlow(false)
    override val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    override val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    override val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _signalPath = MutableStateFlow<SignalPath?>(null)
    override val signalPath: StateFlow<SignalPath?> = _signalPath.asStateFlow()

    @Volatile private var exclusiveModeEnabled: Boolean = true
    @Volatile private var android14BitPerfectActive: Boolean = false
    @Volatile private var replayGainMode: ReplayGainMode = ReplayGainMode.OFF
    @Volatile private var crossfadeDurationSec: Int = 0
    @Volatile private var currentTrack: Track? = null

    private val pcmBridgeProcessor = VibePlayPcmBridgeProcessor(
        activeDspAddons = { dspAddons.toList() },
        replayGainLinear = { computeReplayGainLinear() },
        directUsbSessionProvider = {
            // Keep feeding the direct UAC2 ring buffer even when DSP is enabled so
            // PEQ/BS2B/SOFA HRTF work on USB-C DACs (SignalPath reports DSP_PROCESSED honestly).
            if (exclusiveModeEnabled) {
                dacMonitor.currentDirectSession()
            } else {
                null
            }
        },
    )

    val spatialDspAddon: SpatialDspAddon = SpatialDspAddon(
        sampleRateHz = 48_000,
        onStateChanged = {
            reconcileHardwareRouting()
            refreshSignalPath()
        },
    )

    val player: ExoPlayer

    private var telemetryJob: Job? = null

    init {
        val renderersFactory = object : DefaultRenderersFactory(appContext) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(pcmBridgeProcessor))
                    .build()
            }
        }

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        player = ExoPlayer.Builder(appContext, renderersFactory)
            .setAudioAttributes(audioAttrs, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        player.addListener(
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _isPlaying.value = isPlaying
                    refreshSignalPath()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        _durationMs.value = player.duration.coerceAtLeast(0L)
                    } else if (playbackState == Player.STATE_ENDED) {
                        currentTrack?.id?.let(onTrackCompleted)
                    }
                    refreshSignalPath()
                }
            },
        )

        dspAddons.add(spatialDspAddon)
        dacMonitor.startMonitoring()
        startTelemetryPolling()
    }

    fun registerDspAddon(addon: AudioDspAddon) {
        dspAddons.removeAll { it.id == addon.id }
        dspAddons.add(addon)
        reconcileHardwareRouting()
        refreshSignalPath()
    }

    fun unregisterDspAddon(addonId: String) {
        dspAddons.removeAll { it.id == addonId }
        reconcileHardwareRouting()
        refreshSignalPath()
    }

    fun setReplayGainMode(mode: ReplayGainMode) {
        replayGainMode = mode
        reconcileHardwareRouting()
        refreshSignalPath()
    }

    fun setCrossfadeSeconds(seconds: Int) {
        crossfadeDurationSec = seconds.coerceIn(0, 12)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        player.playbackParameters = PlaybackParameters(clamped)
    }

    fun setRepeatMode(mode: RepeatMode) {
        player.repeatMode = when (mode) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
    }

    fun setShuffleEnabled(enabled: Boolean) {
        player.shuffleModeEnabled = enabled
    }

    fun setHardwareVolumeDb(attenuationDb: Float): Boolean {
        val direct = dacMonitor.currentDirectSession() ?: return false
        return NativeUac2Bridge.setVolumeDb(direct.nativeSessionHandle, attenuationDb)
    }

    /**
     * Loads a rich [Track] with exact codec/sampleRate/bitDepth/ReplayGain metadata.
     */
    suspend fun loadTrack(track: Track, autoPlay: Boolean = true) {
        currentTrack = track
        reconcileHardwareRouting()
        load(track.id, track.uri, autoPlay)
    }

    override suspend fun load(trackId: String, uri: String, autoPlay: Boolean) {
        if (currentTrack?.id != trackId) {
            currentTrack = Track(
                id = trackId,
                uri = uri,
                title = trackId,
                artistId = "",
                albumId = "",
                durationMs = 0L,
                sampleRateHz = 48_000,
                bitDepth = 16,
                codec = "PCM",
                addedAtMs = System.currentTimeMillis(),
            )
        }
        val mediaItem = MediaItem.Builder()
            .setMediaId(trackId)
            .setUri(Uri.parse(uri))
            .build()
        player.setMediaItem(mediaItem)
        player.prepare()
        if (autoPlay) {
            player.play()
        }
        refreshSignalPath()
    }

    /**
     * Queues the next track into ExoPlayer for true gapless playback transitions.
     */
    fun prepareGaplessNext(nextTrack: Track) {
        val item = MediaItem.Builder()
            .setMediaId(nextTrack.id)
            .setUri(Uri.parse(nextTrack.uri))
            .build()
        if (player.mediaItemCount <= 1) {
            player.addMediaItem(item)
        } else {
            player.replaceMediaItem(1, item)
        }
    }

    override fun play() {
        player.play()
    }

    override fun pause() {
        player.pause()
    }

    override fun seekTo(positionMs: Long) {
        player.seekTo(positionMs.coerceAtLeast(0L))
        _positionMs.value = positionMs.coerceAtLeast(0L)
    }

    override suspend fun setOutputDevice(deviceId: String): Boolean {
        val chosen = dacMonitor.selectActiveDevice(deviceId) ?: return false
        if (chosen.type != OutputType.USB_DAC) {
            dacMonitor.closeDirectUsbSession()
            android14BitPerfectActive = false
        }
        reconcileHardwareRouting()
        refreshSignalPath()
        return true
    }

    override suspend fun setExclusiveMode(enabled: Boolean): Boolean {
        exclusiveModeEnabled = enabled
        reconcileHardwareRouting()
        refreshSignalPath()
        return true
    }

    fun onHardwareDisconnected() {
        player.pause()
        dacMonitor.closeDirectUsbSession()
        android14BitPerfectActive = false
        refreshSignalPath()
    }

    override fun release() {
        telemetryJob?.cancel()
        scope.cancel()
        spatialDspAddon.release()
        dacMonitor.stopMonitoring()
        player.release()
    }

    private fun hasAnyDspActive(): Boolean =
        dspAddons.any { it.isEnabled } || kotlin.math.abs(computeReplayGainDb()) > 0.05f

    private fun collectActiveDspStageNames(): List<String> = buildList {
        for (addon in dspAddons) {
            if (!addon.isEnabled) continue
            if (addon is SpatialDspAddon) {
                addAll(addon.activeStageNames())
            } else {
                add(addon.displayName)
            }
        }
    }

    private fun computeReplayGainDb(): Float {
        if (replayGainMode == ReplayGainMode.OFF) return 0f
        return currentTrack?.replayGainTrackDb ?: 0f
    }

    private fun computeReplayGainLinear(): Float {
        val db = computeReplayGainDb()
        if (kotlin.math.abs(db) <= 0.05f) return 1.0f
        return 10.0.pow(db.toDouble() / 20.0).toFloat().coerceIn(0.1f, 2.0f)
    }

    private fun reconcileHardwareRouting() {
        val active = dacMonitor.activeDevice.value
        val track = currentTrack
        val targetRate = track?.sampleRateHz ?: 48_000
        val targetBits = track?.bitDepth ?: 24
        val dspActive = hasAnyDspActive()

        // Keep an already-open direct USB DAC session alive across DSP toggles so
        // enabling/bypassing spatial or EQ DSP transitions DIRECT_USB_BIT_PERFECT <-> DSP_PROCESSED
        // cleanly without interrupting audio streaming.
        if (!exclusiveModeEnabled || active?.type != OutputType.USB_DAC) {
            dacMonitor.closeDirectUsbSession()
            mixerConfigurator.clearPreferredMixer(active?.let { dacMonitor.findAudioDeviceInfo(it.id) })
            android14BitPerfectActive = false
            return
        }

        if (dspActive) {
            // Drop Android 14 bit-perfect mixer lock when DSP is active; direct USB stays open
            // and receives post-DSP PCM via VibePlayPcmBridgeProcessor.
            mixerConfigurator.clearPreferredMixer(dacMonitor.findAudioDeviceInfo(active.id))
            android14BitPerfectActive = false
            return
        }

        // Priority 1: Direct UAC2 FD transport via :native:uac2-transport
        if (active.isUsbPermissionGranted && NativeUac2Bridge.isNativeLoaded) {
            val session = dacMonitor.openDirectUsbSession(active.id, targetRate, targetBits)
            if (session != null) {
                android14BitPerfectActive = false
                return
            }
        }

        // Priority 2: Android 14+ AudioMixerAttributes bit-perfect USB path
        val audioInfo = dacMonitor.findAudioDeviceInfo(active.id)
        android14BitPerfectActive =
            mixerConfigurator.tryEnableBitPerfect(audioInfo, targetRate, targetBits)
    }

    private fun refreshSignalPath() {
        val track = currentTrack
        val directSession = dacMonitor.currentDirectSession()
        val uac2Telemetry = directSession?.let { NativeUac2Bridge.readTelemetry(it.nativeSessionHandle) }

        if (uac2Telemetry?.detached == true) {
            onHardwareDisconnected()
            return
        }

        _signalPath.value = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = track?.codec ?: "PCM",
                sourceSampleRateHz = track?.sampleRateHz ?: 48_000,
                sourceBitDepth = track?.bitDepth ?: 16,
                activeDevice = dacMonitor.activeDevice.value,
                exclusiveModeRequested = exclusiveModeEnabled,
                directUsbSessionActive = directSession != null,
                android14BitPerfectActive = android14BitPerfectActive,
                activeDspStageNames = collectActiveDspStageNames(),
                replayGainAppliedDb = computeReplayGainDb(),
                uac2Telemetry = uac2Telemetry,
            ),
        )
    }

    private fun startTelemetryPolling() {
        telemetryJob = scope.launch {
            while (isActive) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.coerceAtLeast(0L)
                _positionMs.value = pos
                if (dur > 0L) _durationMs.value = dur

                // Optional smooth crossfade tail ramp when crossfadeDurationSec > 0
                if (crossfadeDurationSec > 0 && dur > 0L && player.isPlaying) {
                    val remainingMs = dur - pos
                    val fadeMs = crossfadeDurationSec * 1000L
                    player.volume = if (remainingMs in 1..fadeMs) {
                        (remainingMs.toFloat() / fadeMs.toFloat()).coerceIn(0.05f, 1.0f)
                    } else {
                        1.0f
                    }
                } else {
                    player.volume = 1.0f
                }

                currentTrack?.id?.let { tid ->
                    onPlaybackTick(tid, pos, dur, player.isPlaying)
                }

                if (dacMonitor.currentDirectSession() != null) {
                    refreshSignalPath()
                }
                delay(500L)
            }
        }
    }
}
