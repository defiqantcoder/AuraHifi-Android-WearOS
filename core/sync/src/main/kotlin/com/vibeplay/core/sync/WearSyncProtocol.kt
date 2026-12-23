package com.vibeplay.core.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

object WearSyncPaths {
    const val PLAYBACK_STATE = "/vibeplay/playback_state"
    const val GET_PLAYBACK_STATE = "/vibeplay/get_playback_state"
    const val GET_LIBRARY_PAGE = "/vibeplay/get_library_page"
    const val PLAY_ITEM = "/vibeplay/play_item"
    const val TRANSPORT_COMMAND = "/vibeplay/transport_command"
    const val GET_OUTPUT_DEVICES = "/vibeplay/get_output_devices"
    const val SET_OUTPUT_DEVICE = "/vibeplay/set_output_device"
    const val LAUNCH_WEAR = "/vibeplay/launch_wear"
    const val LIBRARY_SNAPSHOT = "/vibeplay/library_snapshot"
}

@Serializable
enum class BrowseType {
    SONGS,
    ARTISTS,
    ALBUMS,
    PLAYLISTS,
    SMART_PLAYLISTS,
    FAVORITES,
    QUEUE,
}

@Serializable
enum class TransportAction {
    PLAY,
    PAUSE,
    TOGGLE_PLAY_PAUSE,
    NEXT,
    PREV,
    SEEK,
    TOGGLE_SHUFFLE,
    CYCLE_REPEAT,
    VOLUME_UP,
    VOLUME_DOWN,
}

@Serializable
data class WearBrowseItem(
    val id: String,
    val type: BrowseType,
    val title: String,
    val subtitle: String,
    val isPlayable: Boolean,
    val artUri: String? = null,
    val badgeText: String? = null,
    /** Compact JPEG thumbnail (Base64, <= 2.5 KB) safe for Wear Data Layer payload limits. */
    val thumbnailB64: String? = null,
)

@Serializable
data class WearPlaybackState(
    val trackId: String? = null,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: String = "OFF",
    val activeOutputName: String = "",
    val formatBadge: String = "",
    val isBitPerfect: Boolean = false,
    val isConnected: Boolean = false,
    /** Compact JPEG Now Playing artwork thumbnail (Base64, <= 8 KB). */
    val thumbnailB64: String? = null,
)

interface WearSyncClient {
    val playbackState: Flow<WearPlaybackState>

    suspend fun getLibraryPage(
        type: BrowseType,
        parentId: String? = null,
        offset: Int = 0,
        limit: Int = 30,
        query: String? = null,
    ): List<WearBrowseItem>

    suspend fun playItem(
        type: BrowseType,
        id: String,
        contextType: BrowseType? = null,
        contextId: String? = null,
        shuffle: Boolean = false,
    )

    suspend fun sendTransport(
        action: TransportAction,
        seekPositionMs: Long? = null,
    )
}
