package com.vibeplay.app.service

import android.content.Context
import android.media.AudioManager
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.vibeplay.app.VibePlayAppGraph
import com.vibeplay.core.sync.BrowseType
import com.vibeplay.core.sync.DataLayerWearSyncClient
import com.vibeplay.core.sync.LibraryPageRequest
import com.vibeplay.core.sync.LibraryPageResponse
import com.vibeplay.core.sync.OutputDevicesResponse
import com.vibeplay.core.sync.PlayItemRequest
import com.vibeplay.core.sync.SetOutputDeviceRequest
import com.vibeplay.core.sync.TransportAction
import com.vibeplay.core.sync.TransportRequest
import com.vibeplay.core.sync.WearBrowseItem
import com.vibeplay.core.sync.WearOutputDevice
import com.vibeplay.core.sync.WearPlaybackState
import com.vibeplay.core.sync.WearSyncCodec
import com.vibeplay.core.sync.WearSyncPaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Phone-side Wearable Data Layer listener enabling phone-free browsing of
 * Songs, Artists, Albums, Playlists, Smart Playlists, Favorites, and Queue
 * plus direct playback/transport/output control from Pixel Watch.
 */
class PhoneWearSyncService : WearableListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onRequest(nodeId: String, path: String, data: ByteArray): Task<ByteArray> {
        val graph = VibePlayAppGraph.getInstance(applicationContext)
        return runCatching {
            val responseBytes = runBlocking(Dispatchers.IO) {
                when (path) {
                    WearSyncPaths.GET_PLAYBACK_STATE -> {
                        WearSyncCodec.encode(buildPlaybackStateSnapshot(graph))
                    }
                    WearSyncPaths.GET_LIBRARY_PAGE -> {
                        val req = WearSyncCodec.decodeOrNull<LibraryPageRequest>(data)
                            ?: return@runBlocking WearSyncCodec.encode(LibraryPageResponse())
                        WearSyncCodec.encode(queryLibraryPage(graph, req))
                    }
                    WearSyncPaths.GET_OUTPUT_DEVICES -> {
                        val activeId = graph.dacMonitor.activeDevice.value?.id
                        val devices = graph.dacMonitor.devices.value.map { dev ->
                            WearOutputDevice(
                                id = dev.id,
                                name = dev.name,
                                typeLabel = dev.type.name,
                                isActive = dev.id == activeId,
                            )
                        }
                        WearSyncCodec.encode(OutputDevicesResponse(devices))
                    }
                    else -> ByteArray(0)
                }
            }
            Tasks.forResult(responseBytes)
        }.getOrElse { Tasks.forResult(ByteArray(0)) }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        val graph = VibePlayAppGraph.getInstance(applicationContext)
        when (messageEvent.path) {
            WearSyncPaths.PLAY_ITEM -> {
                val req = WearSyncCodec.decodeOrNull<PlayItemRequest>(messageEvent.data) ?: return
                scope.launch {
                    handlePlayItem(graph, req)
                    publishPlaybackState(applicationContext, graph)
                }
            }
            WearSyncPaths.TRANSPORT_COMMAND -> {
                val req = WearSyncCodec.decodeOrNull<TransportRequest>(messageEvent.data) ?: return
                scope.launch {
                    handleTransport(applicationContext, graph, req)
                    publishPlaybackState(applicationContext, graph)
                }
            }
            WearSyncPaths.SET_OUTPUT_DEVICE -> {
                val req = WearSyncCodec.decodeOrNull<SetOutputDeviceRequest>(messageEvent.data) ?: return
                scope.launch {
                    graph.audioEngine.setOutputDevice(req.deviceId)
                    publishPlaybackState(applicationContext, graph)
                }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun handlePlayItem(graph: VibePlayAppGraph, req: PlayItemRequest) {
        val libDao = graph.database.libraryDao()
        val plDao = graph.database.playlistDao()
        val queueIds: List<String> = when (req.type) {
            BrowseType.SONGS, BrowseType.FAVORITES -> {
                when (req.contextType) {
                    BrowseType.ALBUMS -> req.contextId?.let { libDao.getTracksByAlbumOnce(it).map { t -> t.id } }
                    BrowseType.ARTISTS -> req.contextId?.let { libDao.getTracksByArtistOnce(it).map { t -> t.id } }
                    BrowseType.PLAYLISTS, BrowseType.SMART_PLAYLISTS ->
                        req.contextId?.let { plDao.getPlaylistTracksOnce(it).map { t -> t.id } }
                    BrowseType.FAVORITES -> libDao.getFavoriteTracksOnce().map { it.id }
                    else -> listOf(req.id)
                }.orEmpty()
            }
            BrowseType.ALBUMS -> libDao.getTracksByAlbumOnce(req.id).map { it.id }
            BrowseType.ARTISTS -> libDao.getTracksByArtistOnce(req.id).map { it.id }
            BrowseType.PLAYLISTS, BrowseType.SMART_PLAYLISTS -> plDao.getPlaylistTracksOnce(req.id).map { it.id }
            BrowseType.QUEUE -> graph.queueManager.state.value.trackIds
        }

        if (queueIds.isEmpty()) return
        val ordered = if (req.shuffle) queueIds.shuffled() else queueIds
        val targetId = if (req.type == BrowseType.SONGS || req.type == BrowseType.FAVORITES) req.id else ordered.first()
        val startIdx = ordered.indexOf(targetId).coerceAtLeast(0)
        graph.playTrackById(targetId, ordered, startIdx, autoPlay = true)
    }

    private suspend fun handleTransport(
        context: Context,
        graph: VibePlayAppGraph,
        req: TransportRequest,
    ) {
        when (req.action) {
            TransportAction.PLAY -> withContext(Dispatchers.Main.immediate) { graph.audioEngine.play() }
            TransportAction.PAUSE -> withContext(Dispatchers.Main.immediate) { graph.audioEngine.pause() }
            TransportAction.TOGGLE_PLAY_PAUSE -> withContext(Dispatchers.Main.immediate) {
                if (graph.audioEngine.isPlaying.value) graph.audioEngine.pause() else graph.audioEngine.play()
            }
            TransportAction.NEXT -> graph.playNextInQueue()
            TransportAction.PREV -> graph.playPreviousInQueue()
            TransportAction.SEEK -> req.seekPositionMs?.let { pos ->
                withContext(Dispatchers.Main.immediate) { graph.audioEngine.seekTo(pos) }
            }
            TransportAction.TOGGLE_SHUFFLE -> {
                val enabled = graph.queueManager.toggleShuffle()
                withContext(Dispatchers.Main.immediate) { graph.audioEngine.setShuffleEnabled(enabled) }
            }
            TransportAction.CYCLE_REPEAT -> {
                val mode = graph.queueManager.cycleRepeatMode()
                withContext(Dispatchers.Main.immediate) { graph.audioEngine.setRepeatMode(mode) }
            }
            TransportAction.VOLUME_UP -> adjustMediaVolume(context, AudioManager.ADJUST_RAISE)
            TransportAction.VOLUME_DOWN -> adjustMediaVolume(context, AudioManager.ADJUST_LOWER)
        }
    }

    private fun adjustMediaVolume(context: Context, direction: Int) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
    }

    private suspend fun queryLibraryPage(
        graph: VibePlayAppGraph,
        req: LibraryPageRequest,
    ): LibraryPageResponse {
        val libDao = graph.database.libraryDao()
        val plDao = graph.database.playlistDao()
        val artistsById = libDao.getAllArtistsOnce().associateBy { it.id }
        val q = req.query?.lowercase()

        val allItems: List<WearBrowseItem> = when (req.type) {
            BrowseType.SONGS -> {
                val tracks = when {
                    req.parentId?.startsWith("album:") == true ->
                        libDao.getTracksByAlbumOnce(req.parentId!!.removePrefix("album:"))
                    req.parentId?.startsWith("artist:") == true ->
                        libDao.getTracksByArtistOnce(req.parentId!!.removePrefix("artist:"))
                    req.parentId?.startsWith("playlist:") == true ->
                        plDao.getPlaylistTracksOnce(req.parentId!!.removePrefix("playlist:"))
                    else -> libDao.getAllTracksOnce()
                }
                tracks.map { t ->
                    WearBrowseItem(
                        id = t.id,
                        type = BrowseType.SONGS,
                        title = t.title,
                        subtitle = artistsById[t.artistId]?.name.orEmpty(),
                        isPlayable = true,
                        badgeText = "${t.codec ?: "PCM"} · ${t.bitDepth ?: 16}/${(t.sampleRateHz ?: 44_100) / 1000}",
                    )
                }
            }
            BrowseType.FAVORITES -> {
                libDao.getFavoriteTracksOnce().map { t ->
                    WearBrowseItem(
                        id = t.id,
                        type = BrowseType.FAVORITES,
                        title = t.title,
                        subtitle = artistsById[t.artistId]?.name.orEmpty(),
                        isPlayable = true,
                        badgeText = "${t.codec ?: "PCM"} · ${t.bitDepth ?: 16}/${(t.sampleRateHz ?: 44_100) / 1000}",
                    )
                }
            }
            BrowseType.ARTISTS -> {
                libDao.getAllArtistsOnce().map { a ->
                    WearBrowseItem(
                        id = a.id,
                        type = BrowseType.ARTISTS,
                        title = a.name,
                        subtitle = "${a.trackCount}",
                        isPlayable = false,
                    )
                }
            }
            BrowseType.ALBUMS -> {
                val albums = if (!req.parentId.isNullOrBlank()) {
                    libDao.getAllAlbumsOnce().filter { it.artistId == req.parentId }
                } else {
                    libDao.getAllAlbumsOnce()
                }
                albums.map { al ->
                    WearBrowseItem(
                        id = al.id,
                        type = BrowseType.ALBUMS,
                        title = al.title,
                        subtitle = artistsById[al.artistId]?.name.orEmpty(),
                        isPlayable = false,
                    )
                }
            }
            BrowseType.PLAYLISTS -> {
                plDao.getAllPlaylistsOnce().filter { !it.isSmart }.map { p ->
                    WearBrowseItem(
                        id = p.id,
                        type = BrowseType.PLAYLISTS,
                        title = p.name,
                        subtitle = "PLAYLIST",
                        isPlayable = false,
                    )
                }
            }
            BrowseType.SMART_PLAYLISTS -> {
                plDao.getAllPlaylistsOnce().filter { it.isSmart }.map { p ->
                    WearBrowseItem(
                        id = p.id,
                        type = BrowseType.SMART_PLAYLISTS,
                        title = p.name,
                        subtitle = "SMART",
                        isPlayable = false,
                    )
                }
            }
            BrowseType.QUEUE -> {
                val tracksById = libDao.getAllTracksOnce().associateBy { it.id }
                graph.queueManager.state.value.trackIds.mapNotNull { id ->
                    val t = tracksById[id] ?: return@mapNotNull null
                    WearBrowseItem(
                        id = t.id,
                        type = BrowseType.SONGS,
                        title = t.title,
                        subtitle = artistsById[t.artistId]?.name.orEmpty(),
                        isPlayable = true,
                    )
                }
            }
        }

        val filtered = if (q.isNullOrBlank()) {
            allItems
        } else {
            allItems.filter { it.title.lowercase().contains(q) || it.subtitle.lowercase().contains(q) }
        }
        val page = filtered.drop(req.offset.coerceAtLeast(0)).take(req.limit.coerceIn(1, 100))
        return LibraryPageResponse(items = page, totalCount = filtered.size)
    }

    companion object {
        suspend fun buildPlaybackStateSnapshot(graph: VibePlayAppGraph): WearPlaybackState {
            val qState = graph.queueManager.state.value
            val currentId = qState.currentTrackId
            val track = currentId?.let { graph.resolveDomainTrack(it) }
            val sig = graph.audioEngine.signalPath.value
            val outName = sig?.outputDeviceName ?: graph.dacMonitor.activeDevice.value?.name.orEmpty()
            val badge = if (track != null) {
                val rateKhz = (sig?.outputSampleRateHz ?: track.sampleRateHz ?: 44_100) / 1000
                val bits = sig?.outputBitDepth ?: track.bitDepth ?: 16
                if (outName.isNotBlank()) "$bits/$rateKhz · $outName" else "$bits/$rateKhz"
            } else {
                ""
            }
            return WearPlaybackState(
                trackId = currentId,
                title = track?.title.orEmpty(),
                artist = track?.artistName.orEmpty(),
                album = track?.albumTitle.orEmpty(),
                isPlaying = graph.audioEngine.isPlaying.value,
                positionMs = graph.audioEngine.positionMs.value,
                durationMs = graph.audioEngine.durationMs.value,
                shuffleEnabled = qState.shuffleEnabled,
                repeatMode = qState.repeatMode.name,
                activeOutputName = outName,
                formatBadge = badge,
                isBitPerfect = sig?.isBitPerfect == true,
                isConnected = true,
            )
        }

        fun isAutoLaunchEnabled(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(WEAR_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO_LAUNCH_WEAR, true)

        fun setAutoLaunchEnabled(context: Context, enabled: Boolean) {
            context.applicationContext
                .getSharedPreferences(WEAR_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_AUTO_LAUNCH_WEAR, enabled)
                .apply()
        }

        /**
         * Launches the Wear OS companion app automatically on connected watches using BOTH:
         * 1. Official `RemoteActivityHelper` (`vibeplay://watch/open` deep link — bypasses Wear OS BAL restrictions)
         * 2. Direct `MessageClient` `/vibeplay/launch_wear` trigger (handled by `WearLaunchListenerService`)
         */
        fun launchWearCompanion(context: Context) {
            val appCtx = context.applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                val nodes = runCatching {
                    Wearable.getNodeClient(appCtx).connectedNodes.await()
                }.getOrDefault(emptyList())

                if (nodes.isEmpty()) return@launch

                // Strategy 1: Official AndroidX RemoteActivityHelper (preferred on Wear OS 3–5)
                runCatching {
                    val helper = androidx.wear.remote.interactions.RemoteActivityHelper(appCtx)
                    val remoteIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                        addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                        data = android.net.Uri.parse("vibeplay://watch/open")
                    }
                    nodes.forEach { node ->
                        runCatching { helper.startRemoteActivity(remoteIntent, node.id) }
                    }
                }

                // Strategy 2: Direct MessageClient wake-up to WearLaunchListenerService
                val msgClient = Wearable.getMessageClient(appCtx)
                nodes.forEach { node ->
                    runCatching {
                        msgClient.sendMessage(node.id, WearSyncPaths.LAUNCH_WEAR, ByteArray(0))
                    }
                }
            }
        }

        private const val WEAR_PREFS = "vibeplay_wear_prefs"
        private const val KEY_AUTO_LAUNCH_WEAR = "auto_launch_wear"

        fun publishPlaybackState(context: Context, graph: VibePlayAppGraph) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching {
                    val snapshot = buildPlaybackStateSnapshot(graph)
                    val request = PutDataMapRequest.create(WearSyncPaths.PLAYBACK_STATE).apply {
                        dataMap.putByteArray(
                            DataLayerWearSyncClient.KEY_PAYLOAD,
                            WearSyncCodec.encode(snapshot),
                        )
                        dataMap.putLong("ts", System.currentTimeMillis())
                    }.asPutDataRequest().setUrgent()
                    Wearable.getDataClient(context.applicationContext).putDataItem(request)
                }
            }
        }
    }
}
