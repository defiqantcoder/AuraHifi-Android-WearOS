package com.vibeplay.core.sync

import android.content.Context
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Production Wear OS Data Layer implementation of [WearSyncClient] using
 * `MessageClient.sendRequest()` RPCs with transient retry/reconnect recovery
 * and `DataClient` for continuous playback state updates.
 */
class DataLayerWearSyncClient(context: Context) : WearSyncClient {

    private val appContext = context.applicationContext
    private val nodeClient by lazy { Wearable.getNodeClient(appContext) }
    private val messageClient by lazy { Wearable.getMessageClient(appContext) }
    private val dataClient by lazy { Wearable.getDataClient(appContext) }

    override val playbackState: Flow<WearPlaybackState> = callbackFlow {
        var lastConnected = false

        suspend fun pullAndEmit() {
            val fresh = getPlaybackStateNow()
            lastConnected = fresh.isConnected
            trySend(fresh)
        }

        // Initial pull if phone is connected
        pullAndEmit()

        val listener = DataClient.OnDataChangedListener { events: DataEventBuffer ->
            events.forEach { event ->
                if (event.type == DataEvent.TYPE_CHANGED &&
                    event.dataItem.uri.path == WearSyncPaths.PLAYBACK_STATE
                ) {
                    val bytes = DataMapItem.fromDataItem(event.dataItem)
                        .dataMap
                        .getByteArray(KEY_PAYLOAD)
                    val decoded = WearSyncCodec.decodeOrNull<WearPlaybackState>(bytes)
                    if (decoded != null) {
                        lastConnected = true
                        trySend(decoded.copy(isConnected = true))
                    }
                }
            }
        }
        dataClient.addListener(listener)

        // Lightweight reconnect monitor: when watch disconnects or misses a state push,
        // automatically re-pull playback state as soon as the phone node is reachable again.
        val reconnectJob = launch {
            var previousNodeId = primaryPhoneNodeId()
            while (isActive) {
                delay(RECONNECT_POLL_MS)
                val currentNodeId = primaryPhoneNodeId()
                val nodeChanged = currentNodeId != null && currentNodeId != previousNodeId
                if (currentNodeId == null && lastConnected) {
                    lastConnected = false
                    trySend(WearPlaybackState(isConnected = false))
                } else if (currentNodeId != null && (!lastConnected || nodeChanged)) {
                    pullAndEmit()
                }
                previousNodeId = currentNodeId
            }
        }

        awaitClose {
            reconnectJob.cancel()
            dataClient.removeListener(listener)
        }
    }

    override suspend fun getLibraryPage(
        type: BrowseType,
        parentId: String?,
        offset: Int,
        limit: Int,
        query: String?,
    ): List<WearBrowseItem> {
        val requestBytes = WearSyncCodec.encode(
            LibraryPageRequest(
                type = type,
                parentId = parentId,
                offset = offset.coerceAtLeast(0),
                limit = limit.coerceIn(1, 100),
                query = query?.trim()?.ifEmpty { null },
            ),
        )
        val response = sendRequestWithRetry(WearSyncPaths.GET_LIBRARY_PAGE, requestBytes)
            ?: return emptyList()
        return WearSyncCodec.decodeOrNull<LibraryPageResponse>(response)?.items.orEmpty()
    }

    override suspend fun playItem(
        type: BrowseType,
        id: String,
        contextType: BrowseType?,
        contextId: String?,
        shuffle: Boolean,
    ) {
        val bytes = WearSyncCodec.encode(
            PlayItemRequest(
                type = type,
                id = id,
                contextType = contextType,
                contextId = contextId,
                shuffle = shuffle,
            ),
        )
        sendMessageWithRetry(WearSyncPaths.PLAY_ITEM, bytes)
    }

    override suspend fun sendTransport(action: TransportAction, seekPositionMs: Long?) {
        val bytes = WearSyncCodec.encode(TransportRequest(action = action, seekPositionMs = seekPositionMs))
        sendMessageWithRetry(WearSyncPaths.TRANSPORT_COMMAND, bytes)
    }

    suspend fun getOutputDevices(): List<WearOutputDevice> {
        val response = sendRequestWithRetry(WearSyncPaths.GET_OUTPUT_DEVICES, ByteArray(0))
            ?: return emptyList()
        return WearSyncCodec.decodeOrNull<OutputDevicesResponse>(response)?.devices.orEmpty()
    }

    suspend fun setOutputDevice(deviceId: String): Boolean {
        val bytes = WearSyncCodec.encode(SetOutputDeviceRequest(deviceId))
        return sendMessageWithRetry(WearSyncPaths.SET_OUTPUT_DEVICE, bytes)
    }

    suspend fun getPlaybackStateNow(): WearPlaybackState {
        val response = sendRequestWithRetry(WearSyncPaths.GET_PLAYBACK_STATE, ByteArray(0))
        return decodePlaybackStateResponse(response)
    }

    private suspend fun sendRequestWithRetry(
        path: String,
        payload: ByteArray,
        maxAttempts: Int = MAX_RETRY_ATTEMPTS,
    ): ByteArray? {
        for (attempt in 0 until maxAttempts) {
            val nodeId = primaryPhoneNodeId()
            if (nodeId != null) {
                val res = runCatching {
                    messageClient.sendRequest(nodeId, path, payload).await()
                }.getOrNull()
                if (res != null && res.isNotEmpty()) {
                    return res
                }
            }
            if (attempt + 1 < maxAttempts) {
                delay(RETRY_BASE_DELAY_MS * (attempt + 1))
            }
        }
        return null
    }

    private suspend fun sendMessageWithRetry(
        path: String,
        payload: ByteArray,
        maxAttempts: Int = MAX_RETRY_ATTEMPTS,
    ): Boolean {
        for (attempt in 0 until maxAttempts) {
            val nodeId = primaryPhoneNodeId()
            if (nodeId != null) {
                val ok = runCatching {
                    messageClient.sendMessage(nodeId, path, payload).await()
                    true
                }.getOrDefault(false)
                if (ok) return true
            }
            if (attempt + 1 < maxAttempts) {
                delay(RETRY_BASE_DELAY_MS * (attempt + 1))
            }
        }
        return false
    }

    private suspend fun primaryPhoneNodeId(): String? = runCatching {
        nodeClient.connectedNodes.await().firstOrNull()?.id
    }.getOrNull()

    companion object {
        const val KEY_PAYLOAD = "payload"
        const val MAX_RETRY_ATTEMPTS = 3
        const val RETRY_BASE_DELAY_MS = 180L
        const val RECONNECT_POLL_MS = 3_500L
        const val MAX_NOW_PLAYING_THUMB_BYTES = 8 * 1024
        const val MAX_BROWSE_THUMB_BYTES = 2_560
        const val MAX_BROWSE_THUMBS_PER_PAGE = 12

        /**
         * Decodes a phone playback-state RPC payload. Null, empty, or corrupt payloads are
         * treated as disconnected/stale (`isConnected = false`) so the watch triggers recovery.
         */
        internal fun decodePlaybackStateResponse(response: ByteArray?): WearPlaybackState {
            if (response == null || response.isEmpty()) {
                return WearPlaybackState(isConnected = false)
            }
            val decoded = WearSyncCodec.decodeOrNull<WearPlaybackState>(response)
                ?: return WearPlaybackState(isConnected = false)
            return decoded.copy(isConnected = true)
        }
    }
}
