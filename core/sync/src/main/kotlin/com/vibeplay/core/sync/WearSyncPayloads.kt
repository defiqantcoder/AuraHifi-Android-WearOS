package com.vibeplay.core.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class LibraryPageRequest(
    val type: BrowseType,
    val parentId: String? = null,
    val offset: Int = 0,
    val limit: Int = 30,
    val query: String? = null,
)

@Serializable
data class LibraryPageResponse(
    val items: List<WearBrowseItem> = emptyList(),
    val totalCount: Int = items.size,
)

@Serializable
data class PlayItemRequest(
    val type: BrowseType,
    val id: String,
    val contextType: BrowseType? = null,
    val contextId: String? = null,
    val shuffle: Boolean = false,
)

@Serializable
data class TransportRequest(
    val action: TransportAction,
    val seekPositionMs: Long? = null,
)

@Serializable
data class WearOutputDevice(
    val id: String,
    val name: String,
    val typeLabel: String,
    val isActive: Boolean,
)

@Serializable
data class OutputDevicesResponse(
    val devices: List<WearOutputDevice> = emptyList(),
)

@Serializable
data class SetOutputDeviceRequest(
    val deviceId: String,
)

@Serializable
data class WearLibrarySnapshot(
    val updatedAtMs: Long = 0L,
    val trackCount: Int = 0,
    val playlists: List<WearBrowseItem> = emptyList(),
    val smartPlaylists: List<WearBrowseItem> = emptyList(),
    val artists: List<WearBrowseItem> = emptyList(),
    val albums: List<WearBrowseItem> = emptyList(),
    val favorites: List<WearBrowseItem> = emptyList(),
    val songs: List<WearBrowseItem> = emptyList(),
)

object WearSyncCodec {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    inline fun <reified T> encode(value: T): ByteArray =
        json.encodeToString(value).toByteArray(Charsets.UTF_8)

    inline fun <reified T> decodeOrNull(bytes: ByteArray?): T? {
        if (bytes == null || bytes.isEmpty()) return null
        return runCatching {
            json.decodeFromString<T>(String(bytes, Charsets.UTF_8))
        }.getOrNull()
    }
}
