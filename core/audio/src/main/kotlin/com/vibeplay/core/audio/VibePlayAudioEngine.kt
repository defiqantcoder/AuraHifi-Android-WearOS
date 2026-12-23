package com.vibeplay.core.audio

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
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
    private val isDirectUsbfsEnabled: () -> Boolean,
    private val directUsbSessionProvider: () -> DirectUsbSession?,
    private val directUsbWriter: (handle: Long, data: ByteArray, length: Int) -> Int = { handle, data, length ->
        NativeUac2Bridge.writePcm(handle, data, length)
    },
) : BaseAudioProcessor() {

    private var scratchFloats = FloatArray(0)
    private var scratchPcmBytes = ByteArray(0)
    private var scratchPackedUsb = ByteArray(0)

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
        val directSession = if (isDirectUsbfsEnabled()) directUsbSessionProvider() else null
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
            val encodedBytes = packPcmForUsbSession(
                src = scratchPcmBytes,
                srcLen = remaining,
                srcEncoding = inputAudioFormat.encoding,
                targetBitDepth = directSession.bitDepth,
            )
            if (encodedBytes.second > 0) {
                directUsbWriter(directSession.nativeSessionHandle, encodedBytes.first, encodedBytes.second)
            }
            // Keep system AudioTrack silent while direct USB DAC owns playback exclusively
            for (i in 0 until remaining) {
                outBuf.put(0)
            }
        } else {
            outBuf.put(scratchPcmBytes, 0, remaining)
        }
        outBuf.flip()
    }

    /**
     * Converts ExoPlayer's decoded PCM encoding into the exact little-endian subslot bit depth
     * negotiated by the direct UAC2 alt setting so audio never plays fast/garbled/skipping.
     */
    private fun packPcmForUsbSession(
        src: ByteArray,
        srcLen: Int,
        srcEncoding: Int,
        targetBitDepth: Int,
    ): Pair<ByteArray, Int> {
        val targetBytesPerSample = when (targetBitDepth) {
            16 -> 2
            32 -> 4
            else -> 3
        }
        val srcBytesPerSample = when (srcEncoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> return src to srcLen
        }
        if (srcBytesPerSample == targetBytesPerSample && srcEncoding != C.ENCODING_PCM_FLOAT) {
            return src to srcLen
        }
        val sampleCount = srcLen / srcBytesPerSample
        val outLen = sampleCount * targetBytesPerSample
        if (scratchPackedUsb.size < outLen) {
            scratchPackedUsb = ByteArray(outLen)
        }
        var srcOff = 0
        var dstOff = 0
        for (i in 0 until sampleCount) {
            val s32: Int = when (srcEncoding) {
                C.ENCODING_PCM_16BIT -> {
                    val lo = src[srcOff].toInt() and 0xFF
                    val hi = src[srcOff + 1].toInt()
                    ((hi shl 8) or lo) shl 16
                }
                C.ENCODING_PCM_24BIT -> {
                    val b0 = src[srcOff].toInt() and 0xFF
                    val b1 = src[srcOff + 1].toInt() and 0xFF
                    val b2 = src[srcOff + 2].toInt()
                    ((b2 shl 16) or (b1 shl 8) or b0) shl 8
                }
                C.ENCODING_PCM_32BIT -> {
                    (src[srcOff].toInt() and 0xFF) or
                        ((src[srcOff + 1].toInt() and 0xFF) shl 8) or
                        ((src[srcOff + 2].toInt() and 0xFF) shl 16) or
                        (src[srcOff + 3].toInt() shl 24)
                }
                else -> {
                    val bits = (src[srcOff].toInt() and 0xFF) or
                        ((src[srcOff + 1].toInt() and 0xFF) shl 8) or
                        ((src[srcOff + 2].toInt() and 0xFF) shl 16) or
                        (src[srcOff + 3].toInt() shl 24)
                    val f = Float.fromBits(bits).coerceIn(-1.0f, 1.0f)
                    (f.toDouble() * 2_147_483_647.0).toInt()
                }
            }
            srcOff += srcBytesPerSample
            when (targetBytesPerSample) {
                2 -> {
                    val s16 = s32 ushr 16
                    scratchPackedUsb[dstOff] = (s16 and 0xFF).toByte()
                    scratchPackedUsb[dstOff + 1] = ((s16 ushr 8) and 0xFF).toByte()
                }
                3 -> {
                    val s24 = s32 ushr 8
                    scratchPackedUsb[dstOff] = (s24 and 0xFF).toByte()
                    scratchPackedUsb[dstOff + 1] = ((s24 ushr 8) and 0xFF).toByte()
                    scratchPackedUsb[dstOff + 2] = ((s24 ushr 16) and 0xFF).toByte()
                }
                else -> {
                    scratchPackedUsb[dstOff] = (s32 and 0xFF).toByte()
                    scratchPackedUsb[dstOff + 1] = ((s32 ushr 8) and 0xFF).toByte()
                    scratchPackedUsb[dstOff + 2] = ((s32 ushr 16) and 0xFF).toByte()
                    scratchPackedUsb[dstOff + 3] = ((s32 ushr 24) and 0xFF).toByte()
                }
            }
            dstOff += targetBytesPerSample
        }
        return scratchPackedUsb to outLen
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
    private val onGaplessTransition: (completedTrackId: String, nextTrackId: String) -> Unit = { _, _ -> },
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
    @Volatile private var experimentalDirectUsbfsEnabled: Boolean = false
    @Volatile private var android14BitPerfectActive: Boolean = false
    @Volatile private var replayGainMode: ReplayGainMode = ReplayGainMode.OFF
    @Volatile private var crossfadeDurationSec: Int = 0
    @Volatile private var currentTrack: Track? = null
    @Volatile private var pendingNextTrack: Track? = null
    @Volatile private var observedFormatSampleRateHz: Int? = null
    @Volatile private var observedFormatBitDepth: Int? = null

    private var crossfadePlayer: ExoPlayer? = null
    @Volatile private var activeCrossfadeTrackId: String? = null
    @Volatile private var handoffTrackId: String? = null
    @Volatile private var handoffPositionMs: Long = 0L
    @Volatile private var completedTrackIdDispatched: String? = null

    private val mediaAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    private val pcmBridgeProcessor = VibePlayPcmBridgeProcessor(
        activeDspAddons = { dspAddons.toList() },
        replayGainLinear = { computeReplayGainLinear() },
        isDirectUsbfsEnabled = { exclusiveModeEnabled && experimentalDirectUsbfsEnabled },
        directUsbSessionProvider = {
            // Only tap PCM into direct UAC2 when BOTH exclusiveModeEnabled and
            // experimentalDirectUsbfsEnabled are active AND a live direct USB session exists.
            if (exclusiveModeEnabled && experimentalDirectUsbfsEnabled) {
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

        player = ExoPlayer.Builder(appContext, renderersFactory)
            .setAudioAttributes(mediaAudioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        player.addListener(
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _isPlaying.value = isPlaying
                    if (!isPlaying && activeCrossfadeTrackId != null) {
                        stopCrossfadeOverlap()
                    }
                    refreshSignalPath()
                }

                override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                    if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                        stopCrossfadeOverlap()
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        _durationMs.value = player.duration.coerceAtLeast(0L)
                    } else if (playbackState == Player.STATE_ENDED) {
                        currentTrack?.id?.let(::dispatchTrackCompletedOnce)
                    }
                    refreshSignalPath()
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    // Reset cached format and completion guard on gapless/queue transitions so routing aligns with the new track.
                    observedFormatSampleRateHz = null
                    observedFormatBitDepth = null
                    completedTrackIdDispatched = null

                    val next = pendingNextTrack
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                        mediaItem != null &&
                        next != null &&
                        mediaItem.mediaId == next.id
                    ) {
                        val completedId = currentTrack?.id
                        currentTrack = next
                        pendingNextTrack = null
                        reconcileHardwareRouting()
                        refreshSignalPath()
                        if (completedId != null) {
                            onGaplessTransition(completedId, next.id)
                        }
                        return
                    }

                    reconcileHardwareRouting()
                    refreshSignalPath()
                }

                override fun onTracksChanged(tracks: Tracks) {
                    var detectedRate: Int? = null
                    var detectedBits: Int? = null
                    for (group in tracks.groups) {
                        if (group.type != C.TRACK_TYPE_AUDIO || !group.isSelected) continue
                        for (i in 0 until group.length) {
                            if (!group.isTrackSelected(i)) continue
                            val fmt = group.getTrackFormat(i)
                            if (fmt.sampleRate > 0) detectedRate = fmt.sampleRate
                            detectedBits = when (fmt.pcmEncoding) {
                                C.ENCODING_PCM_16BIT -> 16
                                C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
                                C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
                                else -> null
                            }
                            break
                        }
                        if (detectedRate != null || detectedBits != null) break
                    }
                    val changed = (detectedRate != null && detectedRate != observedFormatSampleRateHz) ||
                        (detectedBits != null && detectedBits != observedFormatBitDepth)
                    if (detectedRate != null) observedFormatSampleRateHz = detectedRate
                    if (detectedBits != null) observedFormatBitDepth = detectedBits
                    if (changed) {
                        reconcileHardwareRouting()
                        refreshSignalPath()
                    }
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
        if (crossfadeDurationSec == 0) {
            stopCrossfadeOverlap()
            player.volume = 1.0f
        }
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
        // QueueManager owns shuffled queue order. Keeping ExoPlayer's internal shuffle disabled
        // prevents ExoPlayer from reshuffling the 2-item [currentTrack, pendingNextTrack] window
        // and repeating the same song over and over.
        player.shuffleModeEnabled = false
    }

    fun setHardwareVolumeDb(attenuationDb: Float): Boolean {
        val direct = dacMonitor.currentDirectSession() ?: return false
        return NativeUac2Bridge.setVolumeDb(direct.nativeSessionHandle, attenuationDb)
    }

    /**
     * Loads a rich [Track] with exact codec/sampleRate/bitDepth/ReplayGain metadata.
     */
    suspend fun loadTrack(track: Track, autoPlay: Boolean = true) {
        val isCrossfadeHandoff = handoffTrackId == track.id
        val resumeOverlapPos = if (isCrossfadeHandoff) handoffPositionMs else 0L
        handoffTrackId = null
        handoffPositionMs = 0L
        completedTrackIdDispatched = null
        stopCrossfadeOverlap()

        currentTrack = track
        pendingNextTrack = null
        observedFormatSampleRateHz = null
        observedFormatBitDepth = null
        reconcileHardwareRouting()
        val metadataBuilder = androidx.media3.common.MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artistName)
            .setAlbumTitle(track.albumTitle)
            .setGenre(track.genre)
            .setTrackNumber(track.trackNumber)
        track.artUri?.takeIf { it.isNotBlank() }?.let {
            metadataBuilder.setArtworkUri(Uri.parse(it))
        }
        val mediaItem = MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(Uri.parse(track.uri))
            .setMediaMetadata(metadataBuilder.build())
            .build()
        if (isCrossfadeHandoff) {
            // Re-verify audio focus & ducking on the primary player when taking over from crossfadePlayer.
            player.setAudioAttributes(mediaAudioAttributes, /* handleAudioFocus = */ true)
        }
        player.volume = 1.0f
        player.setMediaItem(mediaItem, resumeOverlapPos)
        player.prepare()
        if (autoPlay) {
            player.play()
        }
        refreshSignalPath()
    }

    override suspend fun load(trackId: String, uri: String, autoPlay: Boolean) {
        completedTrackIdDispatched = null
        pendingNextTrack = null
        stopCrossfadeOverlap()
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
     * Queues the next track into ExoPlayer for true gapless playback transitions
     * and caches it for dual-track overlap crossfading when bit-perfect lock is inactive.
     */
    fun prepareGaplessNext(nextTrack: Track) {
        // Keep ExoPlayer's window trimmed to [currentTrack, nextTrack] after a gapless auto-advance.
        if (player.currentMediaItemIndex > 0) {
            player.removeMediaItems(0, player.currentMediaItemIndex)
        }
        pendingNextTrack = nextTrack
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
        stopCrossfadeOverlap()
        player.volume = 1.0f
        player.pause()
    }

    override fun seekTo(positionMs: Long) {
        stopCrossfadeOverlap()
        player.volume = 1.0f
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

    /**
     * Controls whether experimental raw `usbfs` FD takeover is attempted for USB DACs.
     * Defaults to `false` so Android 14+ `AudioMixerAttributes` bit-perfect routing (and
     * glitch-free system USB audio) handles DACs reliably without skipping.
     */
    fun setExperimentalDirectUsbfs(enabled: Boolean) {
        experimentalDirectUsbfsEnabled = enabled
        if (!enabled) {
            dacMonitor.closeDirectUsbSession()
        }
        reconcileHardwareRouting()
        refreshSignalPath()
    }

    fun isExperimentalDirectUsbfsEnabled(): Boolean = experimentalDirectUsbfsEnabled

    fun onHardwareDisconnected() {
        stopCrossfadeOverlap()
        player.volume = 1.0f
        player.pause()
        dacMonitor.closeDirectUsbSession()
        android14BitPerfectActive = false
        refreshSignalPath()
    }

    override fun release() {
        telemetryJob?.cancel()
        scope.cancel()
        stopCrossfadeOverlap()
        crossfadePlayer?.release()
        crossfadePlayer = null
        spatialDspAddon.release()
        dacMonitor.stopMonitoring()
        player.release()
    }

    private fun isCrossfadeOverlapPermitted(): Boolean =
        crossfadeDurationSec > 0 &&
            !android14BitPerfectActive &&
            player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            completedTrackIdDispatched != currentTrack?.id &&
            !(exclusiveModeEnabled && experimentalDirectUsbfsEnabled && dacMonitor.currentDirectSession() != null)

    private fun dispatchTrackCompletedOnce(trackId: String) {
        if (completedTrackIdDispatched == trackId) return
        completedTrackIdDispatched = trackId
        onTrackCompleted(trackId)
    }

    private fun ensureCrossfadePlayer(): ExoPlayer {
        crossfadePlayer?.let { return it }
        return ExoPlayer.Builder(appContext)
            .setAudioAttributes(mediaAudioAttributes, /* handleAudioFocus = */ false)
            .build()
            .also { crossfadePlayer = it }
    }

    private fun stopCrossfadeOverlap() {
        activeCrossfadeTrackId = null
        crossfadePlayer?.let { cf ->
            cf.stop()
            cf.clearMediaItems()
            cf.volume = 0f
        }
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
        val targetRate = observedFormatSampleRateHz ?: track?.sampleRateHz ?: 48_000
        val targetBits = observedFormatBitDepth ?: track?.bitDepth ?: 24
        val dspActive = hasAnyDspActive()

        // Teardown guard 1: when exclusive mode is disabled or output is not a USB DAC (including unplug),
        // always close any direct USB session and clear Android 14 mixer state before AudioTrack resumes.
        if (!exclusiveModeEnabled || active?.type != OutputType.USB_DAC) {
            dacMonitor.closeDirectUsbSession()
            mixerConfigurator.clearPreferredMixer(active?.let { dacMonitor.findAudioDeviceInfo(it.id) })
            android14BitPerfectActive = false
            return
        }

        // Teardown guard 2: whenever experimental direct usbfs is disabled, unconditionally close any
        // lingering direct USB session first (even if DSP is active) so the USB interface is released
        // and AudioTrack resumes normal non-zeroed output.
        if (!experimentalDirectUsbfsEnabled && dacMonitor.currentDirectSession() != null) {
            dacMonitor.closeDirectUsbSession()
        }

        if (dspActive) {
            // Drop Android 14 bit-perfect mixer lock when DSP is active; if experimentalDirectUsbfsEnabled
            // is true, an existing live direct USB session stays open and receives post-DSP PCM.
            mixerConfigurator.clearPreferredMixer(dacMonitor.findAudioDeviceInfo(active.id))
            android14BitPerfectActive = false
            return
        }

        // Priority 1: Android 14+ AudioMixerAttributes bit-perfect USB path (glitch-free, zero skipping!)
        val audioInfo = dacMonitor.findAudioDeviceInfo(active.id)
        val a14Ok = mixerConfigurator.tryEnableBitPerfect(audioInfo, targetRate, targetBits)
        if (a14Ok) {
            // Ensure any prior direct USB session is closed before AudioTrack resumes on A14 mixer.
            dacMonitor.closeDirectUsbSession()
            android14BitPerfectActive = true
            return
        }
        android14BitPerfectActive = false

        // Priority 2: Experimental Direct UAC2 FD transport (explicit opt-in only)
        if (experimentalDirectUsbfsEnabled && active.isUsbPermissionGranted && NativeUac2Bridge.isNativeLoaded) {
            dacMonitor.openDirectUsbSession(active.id, targetRate, targetBits)
        } else {
            dacMonitor.closeDirectUsbSession()
        }
    }

    private fun refreshSignalPath() {
        val track = currentTrack
        val directSession = if (exclusiveModeEnabled && experimentalDirectUsbfsEnabled) {
            dacMonitor.currentDirectSession()
        } else {
            null
        }
        val uac2Telemetry = directSession?.let { NativeUac2Bridge.readTelemetry(it.nativeSessionHandle) }

        if (uac2Telemetry?.detached == true) {
            onHardwareDisconnected()
            return
        }

        _signalPath.value = SignalPathEvaluator.evaluate(
            SignalPathEvaluator.EvaluationInput(
                sourceCodec = track?.codec ?: "PCM",
                sourceSampleRateHz = observedFormatSampleRateHz ?: track?.sampleRateHz ?: 48_000,
                sourceBitDepth = observedFormatBitDepth ?: track?.bitDepth ?: 16,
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

                // Dual-track overlap crossfade (0–12s); falls back automatically to clean gapless
                // handoff whenever Android 14 bit-perfect or direct usbfs is active.
                var pollDelayMs = 500L
                val nextTrack = pendingNextTrack
                if (isCrossfadeOverlapPermitted() && nextTrack != null && dur > 0L && player.isPlaying) {
                    val fadeMs = crossfadeDurationSec * 1000L
                    val remainingMs = dur - pos
                    if (remainingMs in 1..fadeMs) {
                        pollDelayMs = 100L
                        val cf = ensureCrossfadePlayer()
                        if (activeCrossfadeTrackId != nextTrack.id) {
                            activeCrossfadeTrackId = nextTrack.id
                            cf.setMediaItem(
                                MediaItem.Builder()
                                    .setMediaId(nextTrack.id)
                                    .setUri(Uri.parse(nextTrack.uri))
                                    .build(),
                            )
                            cf.volume = 0f
                            cf.prepare()
                            cf.play()
                        }
                        val progress = (1f - (remainingMs.toFloat() / fadeMs.toFloat())).coerceIn(0f, 1f)
                        player.volume = (1f - progress).coerceIn(0f, 1f)
                        cf.volume = progress

                        if (remainingMs <= 220L) {
                            handoffTrackId = nextTrack.id
                            handoffPositionMs = cf.currentPosition.coerceAtLeast(0L)
                            stopCrossfadeOverlap()
                            player.pause()
                            player.volume = 1.0f
                            currentTrack?.id?.let(::dispatchTrackCompletedOnce)
                        }
                    } else {
                        if (activeCrossfadeTrackId != null) {
                            stopCrossfadeOverlap()
                        }
                        player.volume = 1.0f
                    }
                } else {
                    if (activeCrossfadeTrackId != null) {
                        stopCrossfadeOverlap()
                    }
                    player.volume = 1.0f
                }

                currentTrack?.id?.let { tid ->
                    onPlaybackTick(tid, pos, dur, player.isPlaying)
                }

                if (dacMonitor.currentDirectSession() != null) {
                    refreshSignalPath()
                }
                delay(pollDelayMs)
            }
        }
    }
}
