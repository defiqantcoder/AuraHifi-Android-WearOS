package com.vibeplay.core.sync

import android.content.Context
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * Production Wear OS Data Layer implementation of [WearSyncClient] using
 * `MessageClient.sendRequest()` RPCs for phone-free browsing/playback and `DataClient`
 * for continuous playback state updates.
 */
class DataLayerWearSyncClient(context: Context) : WearSyncClient {

    private val appContext = context.applicationContext
    private val nodeClient by lazy { Wearable.getNodeClient(appContext) }
    private val messageClient by lazy { Wearable.getMessageClient(appContext) }
    private val dataClient by lazy { Wearable.getDataClient(appContext) }

    override val playbackState: Flow<WearPlaybackState> = callbackFlow {
        // Initial pull if phone is connected
        trySend(fetchPlaybackStateNow())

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
                        trySend(decoded.copy(isConnected = true))
                    }
                }
            }
        }
        dataClient.addListener(listener)
        awaitClose {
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
        val nodeId = primaryPhoneNodeId() ?: return emptyList()
        val requestBytes = WearSyncCodec.encode(
            LibraryPageRequest(
                type = type,
                parentId = parentId,
                offset = offset.coerceAtLeast(0),
                limit = limit.coerceIn(1, 100),
                query = query?.trim()?.ifEmpty { null },
            ),
        )
        return runCatching {
            val response = messageClient
                .sendRequest(nodeId, WearSyncPaths.GET_LIBRARY_PAGE, requestBytes)
                .await()
            WearSyncCodec.decodeOrNull<LibraryPageResponse>(response)?.items.orEmpty()
        }.getOrDefault(emptyList())
    }

    override suspend fun playItem(
        type: BrowseType,
        id: String,
        contextType: BrowseType?,
        contextId: String?,
        shuffle: Boolean,
    ) {
        val nodeId = primaryPhoneNodeId() ?: return
        val bytes = WearSyncCodec.encode(
            PlayItemRequest(
                type = type,
                id = id,
                contextType = contextType,
                contextId = contextId,
                shuffle = shuffle,
            ),
        )
        runCatching {
            messageClient.sendMessage(nodeId, WearSyncPaths.PLAY_ITEM, bytes).await()
        }
    }

    override suspend fun sendTransport(action: TransportAction, seekPositionMs: Long?) {
        val nodeId = primaryPhoneNodeId() ?: return
        val bytes = WearSyncCodec.encode(TransportRequest(action = action, seekPositionMs = seekPositionMs))
        runCatching {
            messageClient.sendMessage(nodeId, WearSyncPaths.TRANSPORT_COMMAND, bytes).await()
        }
    }

    suspend fun getOutputDevices(): List<WearOutputDevice> {
        val nodeId = primaryPhoneNodeId() ?: return emptyList()
        return runCatching {
            val response = messageClient
                .sendRequest(nodeId, WearSyncPaths.GET_OUTPUT_DEVICES, ByteArray(0))
                .await()
            WearSyncCodec.decodeOrNull<OutputDevicesResponse>(response)?.devices.orEmpty()
        }.getOrDefault(emptyList())
    }

    suspend fun setOutputDevice(deviceId: String): Boolean {
        val nodeId = primaryPhoneNodeId() ?: return false
        val bytes = WearSyncCodec.encode(SetOutputDeviceRequest(deviceId))
        return runCatching {
            messageClient.sendMessage(nodeId, WearSyncPaths.SET_OUTPUT_DEVICE, bytes).await()
            true
        }.getOrDefault(false)
    }

    private suspend fun fetchPlaybackStateNow(): WearPlaybackState {
        val nodeId = primaryPhoneNodeId() ?: return WearPlaybackState(isConnected = false)
        return runCatching {
            val response = messageClient
                .sendRequest(nodeId, WearSyncPaths.GET_PLAYBACK_STATE, ByteArray(0))
                .await()
            WearSyncCodec.decodeOrNull<WearPlaybackState>(response)?.copy(isConnected = true)
                ?: WearPlaybackState(isConnected = true)
        }.getOrDefault(WearPlaybackState(isConnected = false))
    }

    private suspend fun primaryPhoneNodeId(): String? = runCatching {
        nodeClient.connectedNodes.await().firstOrNull()?.id
    }.getOrNull()

    companion object {
        const val KEY_PAYLOAD = "payload"
    }
}
