package com.vibeplay.app.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.util.Base64
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.vibeplay.app.R
import com.vibeplay.app.VibePlayAppGraph
import com.vibeplay.core.database.dao.LibraryDao
import com.vibeplay.core.database.entity.PlaylistEntryEntity
import com.vibeplay.core.database.entity.TrackEntity
import com.vibeplay.core.model.SmartPlaylistQuery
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
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Phone-side Wearable Data Layer listener enabling phone-free browsing of
 * Songs, Artists, Albums, Playlists, Smart Playlists, Favorites, and Queue
 * plus direct playback/transport/output control from Pixel Watch.
 */
class PhoneWearSyncService : WearableListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + syncExceptionHandler)

    override fun onRequest(nodeId: String, path: String, data: ByteArray): Task<ByteArray> {
        val graph = VibePlayAppGraph.getInstance(applicationContext)

        // Fast-path synchronous in-memory response without touching IO threads
        if (path == WearSyncPaths.GET_OUTPUT_DEVICES) {
            return runCatching {
                val activeId = graph.dacMonitor.activeDevice.value?.id
                val devices = graph.dacMonitor.devices.value.map { dev ->
                    WearOutputDevice(
                        id = dev.id,
                        name = dev.name,
                        typeLabel = dev.type.name,
                        isActive = dev.id == activeId,
                    )
                }
                Tasks.forResult(WearSyncCodec.encode(OutputDevicesResponse(devices)))
            }.getOrElse { Tasks.forResult(ByteArray(0)) }
        }

        if (path != WearSyncPaths.GET_PLAYBACK_STATE && path != WearSyncPaths.GET_LIBRARY_PAGE) {
            return Tasks.forResult(ByteArray(0))
        }

        val completion = TaskCompletionSource<ByteArray>()
        scope.launch {
            val responseBytes = runCatching {
                when (path) {
                    WearSyncPaths.GET_PLAYBACK_STATE -> {
                        WearSyncCodec.encode(buildPlaybackStateSnapshot(graph))
                    }
                    WearSyncPaths.GET_LIBRARY_PAGE -> {
                        val req = WearSyncCodec.decodeOrNull<LibraryPageRequest>(data)
                            ?: return@runCatching WearSyncCodec.encode(LibraryPageResponse())
                        WearSyncCodec.encode(queryLibraryPage(graph, req))
                    }
                    else -> ByteArray(0)
                }
            }.getOrElse { ByteArray(0) }
            completion.trySetResult(responseBytes)
        }
        return completion.task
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
                        req.contextId?.let { resolvePlaylistTracksSynced(graph, it).map { t -> t.id } }
                    BrowseType.FAVORITES -> libDao.getFavoriteTracksOnce().map { it.id }
                    else -> listOf(req.id)
                }.orEmpty()
            }
            BrowseType.ALBUMS -> libDao.getTracksByAlbumOnce(req.id).map { it.id }
            BrowseType.ARTISTS -> libDao.getTracksByArtistOnce(req.id).map { it.id }
            BrowseType.PLAYLISTS, BrowseType.SMART_PLAYLISTS -> resolvePlaylistTracksSynced(graph, req.id).map { it.id }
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

    private suspend fun loadArtistNamesForIds(
        libDao: LibraryDao,
        artistIds: Collection<String>,
    ): Map<String, String> {
        val distinct = artistIds.filter { it.isNotBlank() }.distinct()
        if (distinct.isEmpty()) return emptyMap()
        return libDao.getArtistsByIds(distinct).associate { it.id to it.name }
    }

    private suspend fun queryLibraryPage(
        graph: VibePlayAppGraph,
        req: LibraryPageRequest,
    ): LibraryPageResponse {
        val libDao = graph.database.libraryDao()
        val plDao = graph.database.playlistDao()
        val limit = req.limit.coerceIn(1, 100)
        val offset = req.offset.coerceAtLeast(0)
        val trimmedQuery = req.query?.trim()?.takeIf { it.isNotEmpty() }
        val queryPattern = trimmedQuery?.let { "%$it%" }

        return when (req.type) {
            BrowseType.SONGS -> {
                val parent = req.parentId
                if (parent.isNullOrBlank()) {
                    val total = libDao.countTracks(queryPattern)
                    val tracks = libDao.getTracksPage(queryPattern, limit, offset)
                    val artistNames = loadArtistNamesForIds(libDao, tracks.map { it.artistId })
                    LibraryPageResponse(
                        items = tracks.mapIndexed { idx, t ->
                            WearBrowseItem(
                                id = t.id,
                                type = BrowseType.SONGS,
                                title = t.title,
                                subtitle = artistNames[t.artistId].orEmpty(),
                                isPlayable = true,
                                badgeText = "${t.codec ?: "PCM"} · ${t.bitDepth ?: 16}/${(t.sampleRateHz ?: 44_100) / 1000}",
                                thumbnailB64 = if (idx < DataLayerWearSyncClient.MAX_BROWSE_THUMBS_PER_PAGE) {
                                    encodeCompactThumbnail(graph.appContext, t.artUri, 48, DataLayerWearSyncClient.MAX_BROWSE_THUMB_BYTES)
                                } else null,
                            )
                        },
                        totalCount = total,
                    )
                } else {
                    val scopedTracks = when {
                        parent.startsWith("album:") ->
                            libDao.getTracksByAlbumOnce(parent.removePrefix("album:"))
                        parent.startsWith("artist:") ->
                            libDao.getTracksByArtistOnce(parent.removePrefix("artist:"))
                        parent.startsWith("playlist:") ->
                            resolvePlaylistTracksSynced(graph, parent.removePrefix("playlist:"))
                        else -> emptyList()
                    }
                    val artistNames = loadArtistNamesForIds(libDao, scopedTracks.map { it.artistId })
                    val allItems = scopedTracks.mapIndexed { idx, t ->
                        WearBrowseItem(
                            id = t.id,
                            type = BrowseType.SONGS,
                            title = t.title,
                            subtitle = artistNames[t.artistId].orEmpty(),
                            isPlayable = true,
                            badgeText = "${t.codec ?: "PCM"} · ${t.bitDepth ?: 16}/${(t.sampleRateHz ?: 44_100) / 1000}",
                            thumbnailB64 = if (idx < DataLayerWearSyncClient.MAX_BROWSE_THUMBS_PER_PAGE) {
                                encodeCompactThumbnail(graph.appContext, t.artUri, 48, DataLayerWearSyncClient.MAX_BROWSE_THUMB_BYTES)
                            } else null,
                        )
                    }
                    val filtered = filterItems(allItems, trimmedQuery)
                    LibraryPageResponse(
                        items = filtered.drop(offset).take(limit),
                        totalCount = filtered.size,
                    )
                }
            }

            BrowseType.FAVORITES -> {
                val total = libDao.countFavoriteTracks(queryPattern)
                val tracks = libDao.getFavoriteTracksPage(queryPattern, limit, offset)
                val artistNames = loadArtistNamesForIds(libDao, tracks.map { it.artistId })
                LibraryPageResponse(
                    items = tracks.map { t ->
                        WearBrowseItem(
                            id = t.id,
                            type = BrowseType.FAVORITES,
                            title = t.title,
                            subtitle = artistNames[t.artistId].orEmpty(),
                            isPlayable = true,
                            badgeText = "${t.codec ?: "PCM"} · ${t.bitDepth ?: 16}/${(t.sampleRateHz ?: 44_100) / 1000}",
                        )
                    },
                    totalCount = total,
                )
            }

            BrowseType.ARTISTS -> {
                val total = libDao.countArtists(queryPattern)
                val artists = libDao.getArtistsPage(queryPattern, limit, offset)
                LibraryPageResponse(
                    items = artists.map { a ->
                        WearBrowseItem(
                            id = a.id,
                            type = BrowseType.ARTISTS,
                            title = a.name,
                            subtitle = "${a.trackCount}",
                            isPlayable = false,
                        )
                    },
                    totalCount = total,
                )
            }

            BrowseType.ALBUMS -> {
                val artistFilter = req.parentId?.takeIf { it.isNotBlank() }
                val total = libDao.countAlbums(artistFilter, queryPattern)
                val albums = libDao.getAlbumsPage(artistFilter, queryPattern, limit, offset)
                val artistNames = loadArtistNamesForIds(libDao, albums.map { it.artistId })
                LibraryPageResponse(
                    items = albums.mapIndexed { idx, al ->
                        WearBrowseItem(
                            id = al.id,
                            type = BrowseType.ALBUMS,
                            title = al.title,
                            subtitle = artistNames[al.artistId].orEmpty(),
                            isPlayable = false,
                            thumbnailB64 = if (idx < DataLayerWearSyncClient.MAX_BROWSE_THUMBS_PER_PAGE) {
                                encodeCompactThumbnail(graph.appContext, al.artUri, 48, DataLayerWearSyncClient.MAX_BROWSE_THUMB_BYTES)
                            } else null,
                        )
                    },
                    totalCount = total,
                )
            }

            BrowseType.PLAYLISTS -> {
                val total = plDao.countPlaylists(isSmart = false, queryPattern = queryPattern)
                val playlists = plDao.getPlaylistsPage(isSmart = false, queryPattern = queryPattern, limit = limit, offset = offset)
                val playlistBadge = graph.appContext.getString(R.string.badge_manual_playlist)
                LibraryPageResponse(
                    items = playlists.map { p ->
                        WearBrowseItem(
                            id = p.id,
                            type = BrowseType.PLAYLISTS,
                            title = p.name,
                            subtitle = playlistBadge,
                            isPlayable = false,
                        )
                    },
                    totalCount = total,
                )
            }

            BrowseType.SMART_PLAYLISTS -> {
                val total = plDao.countPlaylists(isSmart = true, queryPattern = queryPattern)
                val playlists = plDao.getPlaylistsPage(isSmart = true, queryPattern = queryPattern, limit = limit, offset = offset)
                val smartBadge = graph.appContext.getString(R.string.badge_smart_playlist)
                LibraryPageResponse(
                    items = playlists.map { p ->
                        WearBrowseItem(
                            id = p.id,
                            type = BrowseType.SMART_PLAYLISTS,
                            title = p.name,
                            subtitle = smartBadge,
                            isPlayable = false,
                        )
                    },
                    totalCount = total,
                )
            }

            BrowseType.QUEUE -> {
                val queueIds = graph.queueManager.state.value.trackIds
                if (queueIds.isEmpty()) {
                    LibraryPageResponse(items = emptyList(), totalCount = 0)
                } else if (trimmedQuery == null) {
                    val pageIds = queueIds.drop(offset).take(limit)
                    val tracksById = if (pageIds.isEmpty()) emptyMap() else libDao.getTracksByIds(pageIds).associateBy { it.id }
                    val artistNames = loadArtistNamesForIds(libDao, tracksById.values.map { it.artistId })
                    LibraryPageResponse(
                        items = pageIds.mapNotNull { id ->
                            val t = tracksById[id] ?: return@mapNotNull null
                            WearBrowseItem(
                                id = t.id,
                                type = BrowseType.SONGS,
                                title = t.title,
                                subtitle = artistNames[t.artistId].orEmpty(),
                                isPlayable = true,
                            )
                        },
                        totalCount = queueIds.size,
                    )
                } else {
                    val tracksById = libDao.getTracksByIds(queueIds.distinct()).associateBy { it.id }
                    val artistNames = loadArtistNamesForIds(libDao, tracksById.values.map { it.artistId })
                    val allItems = queueIds.mapNotNull { id ->
                        val t = tracksById[id] ?: return@mapNotNull null
                        WearBrowseItem(
                            id = t.id,
                            type = BrowseType.SONGS,
                            title = t.title,
                            subtitle = artistNames[t.artistId].orEmpty(),
                            isPlayable = true,
                        )
                    }
                    val filtered = filterItems(allItems, trimmedQuery)
                    LibraryPageResponse(
                        items = filtered.drop(offset).take(limit),
                        totalCount = filtered.size,
                    )
                }
            }
        }
    }

    private fun filterItems(items: List<WearBrowseItem>, query: String?): List<WearBrowseItem> {
        if (query.isNullOrBlank()) return items
        val needle = query.lowercase()
        return items.filter { it.title.lowercase().contains(needle) || it.subtitle.lowercase().contains(needle) }
    }

    companion object {
        private val smartRuleJson = Json { ignoreUnknownKeys = true; isLenient = true }
        private val syncExceptionHandler = CoroutineExceptionHandler { _, _ ->
            // Keep background Wear Data Layer sync failures isolated from app crashes.
        }
        private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + syncExceptionHandler)

        /**
         * Resolves playlist tracks, re-executing [com.vibeplay.core.database.RoomSmartPlaylistEngine.execute]
         * for smart playlists and keeping Room `playlist_entries` synchronized with live matches.
         */
        private suspend fun resolvePlaylistTracksSynced(
            graph: VibePlayAppGraph,
            playlistId: String,
        ): List<TrackEntity> {
            val plDao = graph.database.playlistDao()
            val libDao = graph.database.libraryDao()
            val playlist = plDao.getPlaylistById(playlistId)
            if (playlist != null && playlist.isSmart) {
                val query = playlist.ruleJson?.takeIf { it.isNotBlank() }?.let { raw ->
                    runCatching { smartRuleJson.decodeFromString(SmartPlaylistQuery.serializer(), raw) }.getOrNull()
                } ?: playlist.naturalQuery?.takeIf { it.isNotBlank() }?.let { nl ->
                    graph.smartPlaylistEngine.parseNaturalLanguage(nl)
                }
                if (query != null) {
                    val matchedIds = graph.smartPlaylistEngine.execute(query)
                    val existingEntries = plDao.getPlaylistTracksOnce(playlistId).map { it.id }
                    if (matchedIds != existingEntries) {
                        plDao.clearPlaylistEntries(playlistId)
                        if (matchedIds.isNotEmpty()) {
                            plDao.insertPlaylistEntries(
                                matchedIds.mapIndexed { idx, tid ->
                                    PlaylistEntryEntity(playlistId = playlistId, trackId = tid, position = idx)
                                },
                            )
                        }
                    }
                    if (matchedIds.isEmpty()) return emptyList()
                    val byId = libDao.getTracksByIds(matchedIds).associateBy { it.id }
                    return matchedIds.mapNotNull { byId[it] }
                }
            }
            return plDao.getPlaylistTracksOnce(playlistId)
        }

        /**
         * Downsamples and JPEG-compresses local artwork to fit strict Wear Data Layer budgets.
         */
        private fun encodeCompactThumbnail(
            context: Context,
            artUri: String?,
            targetPx: Int,
            maxBytes: Int,
        ): String? {
            if (artUri.isNullOrBlank() || artUri.startsWith("http://") || artUri.startsWith("https://")) {
                return null
            }
            return runCatching {
                val uri = Uri.parse(artUri)
                val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@runCatching null
                if (rawBytes.isEmpty()) return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                var sample = 1
                while ((bounds.outWidth / sample) > targetPx * 2 && (bounds.outHeight / sample) > targetPx * 2) {
                    sample *= 2
                }
                val decoded = BitmapFactory.decodeByteArray(
                    rawBytes,
                    0,
                    rawBytes.size,
                    BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.RGB_565
                    },
                ) ?: return@runCatching null
                val scaled = Bitmap.createScaledBitmap(decoded, targetPx, targetPx, true)
                if (scaled !== decoded) decoded.recycle()
                try {
                    for (quality in intArrayOf(60, 45, 30)) {
                        val baos = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                        val compressed = baos.toByteArray()
                        if (compressed.size <= maxBytes) {
                            return@runCatching Base64.encodeToString(compressed, Base64.NO_WRAP)
                        }
                    }
                    null
                } finally {
                    scaled.recycle()
                }
            }.getOrNull()
        }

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
            val thumb = encodeCompactThumbnail(
                context = graph.appContext,
                artUri = track?.artUri,
                targetPx = 96,
                maxBytes = DataLayerWearSyncClient.MAX_NOW_PLAYING_THUMB_BYTES,
            )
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
                thumbnailB64 = thumb,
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
            syncScope.launch {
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
            val appCtx = context.applicationContext
            syncScope.launch {
                runCatching {
                    val snapshot = buildPlaybackStateSnapshot(graph)
                    val request = PutDataMapRequest.create(WearSyncPaths.PLAYBACK_STATE).apply {
                        dataMap.putByteArray(
                            DataLayerWearSyncClient.KEY_PAYLOAD,
                            WearSyncCodec.encode(snapshot),
                        )
                        dataMap.putLong("ts", System.currentTimeMillis())
                    }.asPutDataRequest().setUrgent()
                    Wearable.getDataClient(appCtx).putDataItem(request)
                }
            }
        }
    }
}
