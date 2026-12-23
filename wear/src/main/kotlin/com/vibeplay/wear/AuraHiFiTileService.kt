package com.vibeplay.wear

import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.ChipColors
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import com.vibeplay.core.sync.DataLayerWearSyncClient
import com.vibeplay.core.sync.TransportAction
import com.vibeplay.core.sync.WearPlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Wear OS TileService providing at-a-glance current/last track info, a Play/Pause
 * transport action, and a deep-link shortcut directly into the Wear Browse Hub.
 */
class AuraHiFiTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncClient by lazy { DataLayerWearSyncClient(applicationContext) }

    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> = CallbackToFutureAdapter.getFuture { completer ->
        tileScope.launch {
            val state = runCatching {
                if (requestParams.currentState.lastClickableId == CLICK_ID_TOGGLE_PLAY_PAUSE) {
                    syncClient.sendTransport(TransportAction.TOGGLE_PLAY_PAUSE)
                    delay(180L)
                }
                syncClient.getPlaybackStateNow()
            }.getOrDefault(WearPlaybackState(isConnected = false))

            completer.set(buildTile(state, requestParams.deviceConfiguration))
        }
        "AuraHiFiTileRequest"
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> = CallbackToFutureAdapter.getFuture { completer ->
        completer.set(
            ResourceBuilders.Resources.Builder()
                .setVersion(RESOURCES_VERSION)
                .build(),
        )
        "AuraHiFiTileResources"
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    private fun buildTile(
        state: WearPlaybackState,
        deviceParams: DeviceParametersBuilders.DeviceParameters,
    ): TileBuilders.Tile {
        val titleText = state.title.ifBlank { getString(R.string.wear_now_playing_idle_title) }
        val artistText = state.artist.ifBlank { getString(R.string.wear_now_playing_idle_subtitle) }
        val badgeText = state.formatBadge.ifBlank { getString(R.string.wear_badge_standby) }
        val playPauseLabel = if (state.isPlaying) {
            getString(R.string.wear_tile_pause)
        } else {
            getString(R.string.wear_tile_play)
        }

        val toggleClickable = ModifiersBuilders.Clickable.Builder()
            .setId(CLICK_ID_TOGGLE_PLAY_PAUSE)
            .setOnClick(ActionBuilders.LoadAction.Builder().build())
            .build()

        val browseActivity = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(packageName)
            .setClassName(WearMainActivity::class.java.name)
            .addKeyToExtraMapping(
                WearMainActivity.EXTRA_START_TAB,
                ActionBuilders.stringExtra(WearMainActivity.TAB_BROWSE),
            )
            .build()

        val browseClickable = ModifiersBuilders.Clickable.Builder()
            .setId(CLICK_ID_OPEN_BROWSE)
            .setOnClick(
                ActionBuilders.LaunchAction.Builder()
                    .setAndroidActivity(browseActivity)
                    .build(),
            )
            .build()

        val contentColumn = LayoutElementBuilders.Column.Builder()
            .setWidth(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(
                Text.Builder(this, badgeText)
                    .setTypography(Typography.TYPOGRAPHY_CAPTION3)
                    .setColor(argb(if (state.isBitPerfect) COLOR_PHOSPHOR_MINT else COLOR_TEXT_MUTED))
                    .setMaxLines(1)
                    .build(),
            )
            .addContent(
                LayoutElementBuilders.Spacer.Builder().setHeight(dp(4f)).build(),
            )
            .addContent(
                Text.Builder(this, titleText)
                    .setTypography(Typography.TYPOGRAPHY_TITLE3)
                    .setColor(argb(COLOR_ON_SURFACE))
                    .setMaxLines(1)
                    .build(),
            )
            .addContent(
                Text.Builder(this, artistText)
                    .setTypography(Typography.TYPOGRAPHY_CAPTION1)
                    .setColor(argb(COLOR_TEXT_MUTED))
                    .setMaxLines(1)
                    .build(),
            )
            .addContent(
                LayoutElementBuilders.Spacer.Builder().setHeight(dp(8f)).build(),
            )
            .addContent(
                CompactChip.Builder(this, playPauseLabel, toggleClickable, deviceParams)
                    .setChipColors(ChipColors(argb(COLOR_SIGNAL_AMBER), argb(COLOR_ON_AMBER)))
                    .build(),
            )
            .build()

        val primaryLayout = PrimaryLayout.Builder(deviceParams)
            .setContent(contentColumn)
            .setPrimaryChipContent(
                CompactChip.Builder(
                    this,
                    getString(R.string.wear_tile_browse),
                    browseClickable,
                    deviceParams,
                )
                    .setChipColors(ChipColors(argb(COLOR_SURFACE_ELEVATED), argb(COLOR_ON_SURFACE)))
                    .build(),
            )
            .build()

        val timeline = TimelineBuilders.Timeline.Builder()
            .addTimelineEntry(
                TimelineBuilders.TimelineEntry.Builder()
                    .setLayout(
                        LayoutElementBuilders.Layout.Builder()
                            .setRoot(primaryLayout)
                            .build(),
                    )
                    .build(),
            )
            .build()

        return TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis(60_000L)
            .setTileTimeline(timeline)
            .build()
    }

    companion object {
        private const val RESOURCES_VERSION = "1"
        private const val CLICK_ID_TOGGLE_PLAY_PAUSE = "toggle_play_pause"
        private const val CLICK_ID_OPEN_BROWSE = "open_browse"

        private const val COLOR_SIGNAL_AMBER = 0xFFE89B3C.toInt()
        private const val COLOR_ON_AMBER = 0xFF0E0F11.toInt()
        private const val COLOR_PHOSPHOR_MINT = 0xFF52C49A.toInt()
        private const val COLOR_SURFACE_ELEVATED = 0xFF16181C.toInt()
        private const val COLOR_ON_SURFACE = 0xFFF3F4F6.toInt()
        private const val COLOR_TEXT_MUTED = 0xFF9CA3AF.toInt()
    }
}
