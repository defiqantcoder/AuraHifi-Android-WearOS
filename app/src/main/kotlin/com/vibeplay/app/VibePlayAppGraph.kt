package com.vibeplay.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.vibeplay.app.data.AddonRegistry
import com.vibeplay.app.data.KeystoreSecretStore
import com.vibeplay.app.data.LocalAiConfigStore
import com.vibeplay.app.data.MetadataAndLyricsEnricher
import com.vibeplay.core.audio.AndroidDacMonitor
import com.vibeplay.core.audio.SleepTimerController
import com.vibeplay.core.audio.VibePlayAudioEngine
import com.vibeplay.core.database.PlayHistoryRecorder
import com.vibeplay.core.database.PlaylistManager
import com.vibeplay.core.database.QueueManager
import com.vibeplay.core.database.RoomSmartPlaylistEngine
import com.vibeplay.core.database.SafLibraryScanner
import com.vibeplay.core.database.VibePlayDatabase
import com.vibeplay.core.database.WrappedRepository
import com.vibeplay.core.database.toDomain
import com.vibeplay.core.model.OutputTransportMode
import com.vibeplay.core.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Lightweight application-scoped dependency graph for VibePlay Android.
 * Holds Room persistence, SAF library scanner, queue/playlist/history managers,
 * hardware DAC monitor, sleep timer, and the core Media3/UAC2 audio engine.
 */
class VibePlayAppGraph private constructor(context: Context) {

    val appContext: Context = context.applicationContext

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val historyMutex = Mutex()

    @Volatile
    private var lastPersistedPositionMs: Long = -1L

    @Volatile
    private var engineRef: VibePlayAudioEngine? = null

    val database: VibePlayDatabase = VibePlayDatabase.build(appContext)
    val secretStore: KeystoreSecretStore = KeystoreSecretStore(appContext)
    val localAiConfigStore: LocalAiConfigStore = LocalAiConfigStore(appContext)
    val addonRegistry: AddonRegistry = AddonRegistry()
    val enricher: MetadataAndLyricsEnricher = MetadataAndLyricsEnricher(
        context = appContext,
        libraryDao = database.libraryDao(),
        secretStore = secretStore,
        addonRegistry = addonRegistry,
    )
    val smartPlaylistEngine: RoomSmartPlaylistEngine = RoomSmartPlaylistEngine(database.libraryDao())
    val queueManager: QueueManager = QueueManager(database.queueDao(), database.playlistDao())
    val playlistManager: PlaylistManager = PlaylistManager(database.playlistDao(), database.libraryDao())
    val playHistoryRecorder: PlayHistoryRecorder = PlayHistoryRecorder(
        playHistoryDao = database.playHistoryDao(),
        libraryDao = database.libraryDao(),
    )
    val wrappedRepository: WrappedRepository = WrappedRepository(
        playHistoryDao = database.playHistoryDao(),
        libraryDao = database.libraryDao(),
        playlistDao = database.playlistDao(),
    )
    val safLibraryScanner: SafLibraryScanner = SafLibraryScanner(appContext, database.libraryDao())

    val dacMonitor: AndroidDacMonitor = AndroidDacMonitor(
        context = appContext,
        onOutputDisconnected = { _ ->
            mainHandler.post {
                engineRef?.onHardwareDisconnected()
            }
        },
    )

    val sleepTimerController: SleepTimerController = SleepTimerController(
        onTimerElapsed = {
            mainHandler.post {
                engineRef?.pause()
            }
        },
    )

    val audioEngine: VibePlayAudioEngine = VibePlayAudioEngine(
        context = appContext,
        dacMonitor = dacMonitor,
        onTrackCompleted = { trackId ->
            handleTrackCompleted(trackId)
        },
        onGaplessTransition = { completedTrackId, nextTrackId ->
            handleGaplessTransition(completedTrackId, nextTrackId)
        },
        onPlaybackTick = { trackId, positionMs, durationMs, isPlaying ->
            handlePlaybackTick(trackId, positionMs, durationMs, isPlaying)
        },
    ).also { engine ->
        engineRef = engine
    }

    suspend fun restorePersistedQueue() {
        val restored = queueManager.restoreFromDatabase()
        withContext(Dispatchers.Main.immediate) {
            audioEngine.setRepeatMode(restored.repeatMode)
            audioEngine.setShuffleEnabled(restored.shuffleEnabled)
        }
    }

    suspend fun resolveDomainTrack(trackId: String): Track? = withContext(Dispatchers.IO) {
        val dao = database.libraryDao()
        val entity = dao.getTrackById(trackId) ?: return@withContext null
        val artistName = dao.getAllArtistsOnce().firstOrNull { it.id == entity.artistId }?.name.orEmpty()
        val albumTitle = dao.getAllAlbumsOnce().firstOrNull { it.id == entity.albumId }?.title.orEmpty()
        entity.toDomain(artistName = artistName, albumTitle = albumTitle)
    }

    suspend fun playTrackById(
        trackId: String,
        queueTrackIds: List<String>? = null,
        startIndex: Int = 0,
        autoPlay: Boolean = true,
    ): Boolean {
        val track = resolveDomainTrack(trackId) ?: return false
        if (queueTrackIds != null && queueTrackIds.isNotEmpty()) {
            queueManager.setQueue(queueTrackIds, startIndex)
        } else if (queueManager.state.value.currentTrackId != trackId) {
            queueManager.setQueue(listOf(trackId), 0)
        }
        withContext(Dispatchers.Main.immediate) {
            ensureMediaServiceStarted()
            audioEngine.loadTrack(track, autoPlay = autoPlay)
        }
        prepareNextTrackForGapless()
        return true
    }

    fun ensureMediaServiceStarted() {
        runCatching {
            val intent = android.content.Intent(
                appContext,
                com.vibeplay.app.service.VibePlayMediaLibraryService::class.java,
            )
            // Use startService (not startForegroundService) so Android 12–15 does not kill
            // the app with ForegroundServiceDidNotStartInTimeException when idle at launch.
            // Media3 automatically promotes the service to foreground when playback begins.
            appContext.startService(intent)
        }
    }

    suspend fun playNextInQueue(): Boolean {
        val nextId = queueManager.advanceNext() ?: return false
        val nextTrack = resolveDomainTrack(nextId) ?: return false
        withContext(Dispatchers.Main.immediate) {
            audioEngine.loadTrack(nextTrack, autoPlay = true)
        }
        prepareNextTrackForGapless()
        return true
    }

    suspend fun playPreviousInQueue(): Boolean {
        val prevId = queueManager.stepPrevious() ?: return false
        val prevTrack = resolveDomainTrack(prevId) ?: return false
        withContext(Dispatchers.Main.immediate) {
            audioEngine.loadTrack(prevTrack, autoPlay = true)
        }
        prepareNextTrackForGapless()
        return true
    }

    private suspend fun prepareNextTrackForGapless() {
        val nextId = queueManager.state.value.nextTrackId ?: return
        val nextTrack = resolveDomainTrack(nextId) ?: return
        withContext(Dispatchers.Main.immediate) {
            audioEngine.prepareGaplessNext(nextTrack)
        }
    }

    private fun handlePlaybackTick(
        trackId: String,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
    ) {
        val signalPath = engineRef?.signalPath?.value
        val outputName = signalPath?.outputDeviceName
            ?: dacMonitor.activeDevice.value?.name
            ?: ""
        val transportMode = signalPath?.transportMode ?: OutputTransportMode.FALLBACK_AAUDIO

        ioScope.launch {
            historyMutex.withLock {
                playHistoryRecorder.onPlaybackTick(
                    trackId = trackId,
                    durationMs = durationMs,
                    isPlaying = isPlaying,
                    outputDeviceName = outputName,
                    transportMode = transportMode,
                )
            }
            if (kotlin.math.abs(positionMs - lastPersistedPositionMs) >= 5_000L) {
                lastPersistedPositionMs = positionMs
                queueManager.updateSavedPosition(positionMs)
                com.vibeplay.app.service.PhoneWearSyncService.publishPlaybackState(
                    appContext,
                    this@VibePlayAppGraph,
                )
            }
        }
    }

    private fun handleGaplessTransition(completedTrackId: String, nextTrackId: String) {
        val signalPath = engineRef?.signalPath?.value
        val outputName = signalPath?.outputDeviceName
            ?: dacMonitor.activeDevice.value?.name
            ?: ""
        val transportMode = signalPath?.transportMode ?: OutputTransportMode.FALLBACK_AAUDIO
        val durationMs = engineRef?.durationMs?.value ?: 0L

        ioScope.launch {
            historyMutex.withLock {
                playHistoryRecorder.onTrackCompleted(
                    trackId = completedTrackId,
                    durationMs = durationMs,
                    outputDeviceName = outputName,
                    transportMode = transportMode,
                )
            }
            val sleepStopped = withContext(Dispatchers.Main.immediate) {
                sleepTimerController.notifyTrackEnded()
            }
            if (sleepStopped) {
                withContext(Dispatchers.Main.immediate) {
                    engineRef?.pause()
                }
                return@launch
            }
            queueManager.syncToTrackId(nextTrackId)
            prepareNextTrackForGapless()
            com.vibeplay.app.service.PhoneWearSyncService.publishPlaybackState(
                appContext,
                this@VibePlayAppGraph,
            )
        }
    }

    private fun handleTrackCompleted(trackId: String) {
        val signalPath = engineRef?.signalPath?.value
        val outputName = signalPath?.outputDeviceName
            ?: dacMonitor.activeDevice.value?.name
            ?: ""
        val transportMode = signalPath?.transportMode ?: OutputTransportMode.FALLBACK_AAUDIO
        val durationMs = engineRef?.durationMs?.value ?: 0L

        ioScope.launch {
            historyMutex.withLock {
                playHistoryRecorder.onTrackCompleted(
                    trackId = trackId,
                    durationMs = durationMs,
                    outputDeviceName = outputName,
                    transportMode = transportMode,
                )
            }
            val sleepStopped = withContext(Dispatchers.Main.immediate) {
                sleepTimerController.notifyTrackEnded()
            }
            if (!sleepStopped) {
                playNextInQueue()
            }
        }
    }

    companion object {
        @Volatile
        private var instance: VibePlayAppGraph? = null

        fun getInstance(context: Context): VibePlayAppGraph =
            instance ?: synchronized(this) {
                instance ?: VibePlayAppGraph(context.applicationContext).also { instance = it }
            }
    }
}
