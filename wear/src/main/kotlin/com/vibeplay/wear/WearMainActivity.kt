package com.vibeplay.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import com.vibeplay.core.sync.BrowseType
import com.vibeplay.core.sync.DataLayerWearSyncClient
import com.vibeplay.core.sync.TransportAction
import com.vibeplay.core.sync.WearBrowseItem
import com.vibeplay.core.sync.WearOutputDevice
import com.vibeplay.core.sync.WearPlaybackState
import com.vibeplay.wear.ui.theme.WearAuraColors
import com.vibeplay.wear.ui.theme.WearAuraTheme
import com.vibeplay.wear.ui.theme.WearMonoSmall
import kotlinx.coroutines.launch

private sealed interface WearScreen {
    data object NowPlaying : WearScreen
    data object BrowseHub : WearScreen
    data class ListPicker(
        val title: String,
        val browseType: BrowseType,
        val parentId: String? = null,
        val contextType: BrowseType? = null,
        val contextId: String? = null,
    ) : WearScreen
    data object VolumeDac : WearScreen
}

class WearMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val syncClient = DataLayerWearSyncClient(applicationContext)
        setContent {
            WearAuraTheme {
                WearAppShell(syncClient = syncClient)
            }
        }
    }
}

@Composable
private fun WearAppShell(syncClient: DataLayerWearSyncClient) {
    val scope = rememberCoroutineScope()
    val playbackState by syncClient.playbackState.collectAsStateWithLifecycle(
        initialValue = WearPlaybackState(isConnected = false),
    )

    var backStack by remember { mutableStateOf<List<WearScreen>>(listOf(WearScreen.NowPlaying)) }
    val currentScreen = backStack.last()

    fun push(screen: WearScreen) {
        backStack = backStack + screen
    }

    fun pop() {
        if (backStack.size > 1) {
            backStack = backStack.dropLast(1)
        }
    }

    when (val screen = currentScreen) {
        WearScreen.NowPlaying -> WearNowPlayingScreen(
            state = playbackState,
            onTogglePlayPause = {
                scope.launch { syncClient.sendTransport(TransportAction.TOGGLE_PLAY_PAUSE) }
            },
            onPrev = {
                scope.launch { syncClient.sendTransport(TransportAction.PREV) }
            },
            onNext = {
                scope.launch { syncClient.sendTransport(TransportAction.NEXT) }
            },
            onOpenBrowse = { push(WearScreen.BrowseHub) },
            onOpenVolume = { push(WearScreen.VolumeDac) },
            onOpenQueue = {
                push(WearScreen.ListPicker("QUEUE", BrowseType.QUEUE))
            },
        )

        WearScreen.BrowseHub -> WearBrowseHubScreen(
            onBack = { pop() },
            onSelectCategory = { title, type ->
                push(WearScreen.ListPicker(title, type))
            },
        )

        is WearScreen.ListPicker -> WearListPickerScreen(
            screen = screen,
            syncClient = syncClient,
            onBack = { pop() },
            onOpenChild = { child -> push(child) },
            onPlayTriggered = {
                backStack = listOf(WearScreen.NowPlaying)
            },
        )

        WearScreen.VolumeDac -> WearVolumeDacScreen(
            syncClient = syncClient,
            onBack = { pop() },
        )
    }
}

@Composable
private fun WearNowPlayingScreen(
    state: WearPlaybackState,
    onTogglePlayPause: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onOpenBrowse: () -> Unit,
    onOpenVolume: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val progress = if (state.durationMs > 0L) {
        (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Scaffold(
        timeText = { TimeText() },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(WearAuraColors.OledBlack),
        ) {
            // Circular Edge Signal Amber Progress Ring
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            ) {
                val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                drawArc(
                    color = WearAuraColors.Divider,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = stroke,
                )
                drawArc(
                    color = if (state.isBitPerfect) WearAuraColors.PhosphorMint else WearAuraColors.SignalAmber,
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    style = stroke,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Micro format / DAC badge
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(WearAuraColors.SurfaceElevated)
                        .border(1.dp, WearAuraColors.Divider, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = state.formatBadge.ifBlank { stringResource(R.string.wear_badge_standby) },
                        style = WearMonoSmall,
                        color = if (state.isBitPerfect) WearAuraColors.PhosphorMint else WearAuraColors.OnSurfaceVariant,
                        maxLines = 1,
                    )
                }

                // Track Title & Artist
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = state.title.ifBlank { stringResource(R.string.wear_now_playing_idle_title) },
                        style = MaterialTheme.typography.title3,
                        color = WearAuraColors.OnSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = state.artist.ifBlank { stringResource(R.string.wear_now_playing_idle_subtitle) },
                        style = MaterialTheme.typography.body2,
                        color = WearAuraColors.OnSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }

                // Transport Controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SkipPrevious,
                        contentDescription = stringResource(R.string.wear_cd_prev),
                        tint = WearAuraColors.OnSurface,
                        modifier = Modifier
                            .size(24.dp)
                            .clickable(onClick = onPrev),
                    )
                    Button(
                        onClick = onTogglePlayPause,
                        colors = ButtonDefaults.primaryButtonColors(
                            backgroundColor = WearAuraColors.SignalAmber,
                            contentColor = WearAuraColors.OnSignalAmber,
                        ),
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = stringResource(R.string.wear_cd_play_pause),
                        )
                    }
                    Icon(
                        imageVector = Icons.Outlined.SkipNext,
                        contentDescription = stringResource(R.string.wear_cd_next),
                        tint = WearAuraColors.OnSurface,
                        modifier = Modifier
                            .size(24.dp)
                            .clickable(onClick = onNext),
                    )
                }

                // Quick action triggers: Browse Hub, Queue, Volume/DAC
                Row(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.LibraryMusic,
                        contentDescription = stringResource(R.string.wear_cd_browse),
                        tint = WearAuraColors.SignalAmber,
                        modifier = Modifier
                            .size(20.dp)
                            .clickable(onClick = onOpenBrowse),
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.QueueMusic,
                        contentDescription = stringResource(R.string.wear_nav_queue),
                        tint = WearAuraColors.OnSurfaceVariant,
                        modifier = Modifier
                            .size(20.dp)
                            .clickable(onClick = onOpenQueue),
                    )
                    Icon(
                        imageVector = Icons.Outlined.Speaker,
                        contentDescription = stringResource(R.string.wear_cd_volume),
                        tint = WearAuraColors.PhosphorMint,
                        modifier = Modifier
                            .size(20.dp)
                            .clickable(onClick = onOpenVolume),
                    )
                }
            }
        }
    }
}

@Composable
private fun WearBrowseHubScreen(
    onBack: () -> Unit,
    onSelectCategory: (String, BrowseType) -> Unit,
) {
    val listState = rememberScalingLazyListState()
    val categories = listOf(
        Triple(stringResource(R.string.wear_nav_playlists), BrowseType.PLAYLISTS, Icons.AutoMirrored.Outlined.QueueMusic),
        Triple(stringResource(R.string.wear_nav_smart_playlists), BrowseType.SMART_PLAYLISTS, Icons.Outlined.AutoAwesome),
        Triple(stringResource(R.string.wear_nav_artists), BrowseType.ARTISTS, Icons.Outlined.Person),
        Triple(stringResource(R.string.wear_nav_albums), BrowseType.ALBUMS, Icons.Outlined.Album),
        Triple(stringResource(R.string.wear_nav_favorites), BrowseType.FAVORITES, Icons.Outlined.Favorite),
        Triple(stringResource(R.string.wear_nav_all_songs), BrowseType.SONGS, Icons.Outlined.MusicNote),
        Triple(stringResource(R.string.wear_nav_queue), BrowseType.QUEUE, Icons.Outlined.LibraryMusic),
    )

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
    ) {
        ScalingLazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxSize()
                .background(WearAuraColors.OledBlack),
        ) {
            item {
                Text(
                    text = stringResource(R.string.wear_hub_title),
                    style = WearMonoSmall,
                    color = WearAuraColors.SignalAmber,
                    modifier = Modifier.clickable(onClick = onBack),
                )
            }
            items(categories) { (label, type, icon) ->
                Chip(
                    onClick = { onSelectCategory(label, type) },
                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    colors = ChipDefaults.chipColors(
                        backgroundColor = WearAuraColors.SurfaceElevated,
                        contentColor = WearAuraColors.OnSurface,
                        iconColor = WearAuraColors.SignalAmber,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun WearListPickerScreen(
    screen: WearScreen.ListPicker,
    syncClient: DataLayerWearSyncClient,
    onBack: () -> Unit,
    onOpenChild: (WearScreen.ListPicker) -> Unit,
    onPlayTriggered: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberScalingLazyListState()
    var items by remember(screen) { mutableStateOf<List<WearBrowseItem>>(emptyList()) }
    var loaded by remember(screen) { mutableStateOf(false) }

    LaunchedEffect(screen) {
        items = syncClient.getLibraryPage(
            type = screen.browseType,
            parentId = screen.parentId,
            offset = 0,
            limit = 50,
        )
        loaded = true
    }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
    ) {
        ScalingLazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxSize()
                .background(WearAuraColors.OledBlack),
        ) {
            item {
                Text(
                    text = screen.title.uppercase(),
                    style = WearMonoSmall,
                    color = WearAuraColors.SignalAmber,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(onClick = onBack),
                )
            }
            if (screen.contextType != null && screen.contextId != null && items.isNotEmpty()) {
                item {
                    Chip(
                        onClick = {
                            scope.launch {
                                syncClient.playItem(
                                    type = screen.contextType,
                                    id = screen.contextId,
                                )
                                onPlayTriggered()
                            }
                        },
                        label = { Text(stringResource(R.string.wear_action_play_all)) },
                        colors = ChipDefaults.primaryChipColors(
                            backgroundColor = WearAuraColors.SignalAmber,
                            contentColor = WearAuraColors.OnSignalAmber,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (!loaded) {
                item {
                    Text(
                        text = stringResource(R.string.wear_loading),
                        style = WearMonoSmall,
                        color = WearAuraColors.OnSurfaceVariant,
                    )
                }
            } else if (items.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.wear_empty_list),
                        style = WearMonoSmall,
                        color = WearAuraColors.OnSurfaceVariant,
                    )
                }
            } else {
                items(items, key = { it.id }) { item ->
                    Chip(
                        onClick = {
                            when {
                                item.isPlayable -> scope.launch {
                                    syncClient.playItem(
                                        type = item.type,
                                        id = item.id,
                                        contextType = screen.contextType,
                                        contextId = screen.contextId,
                                    )
                                    onPlayTriggered()
                                }
                                item.type == BrowseType.ARTISTS -> onOpenChild(
                                    WearScreen.ListPicker(
                                        title = item.title,
                                        browseType = BrowseType.ALBUMS,
                                        parentId = item.id,
                                        contextType = BrowseType.ARTISTS,
                                        contextId = item.id,
                                    ),
                                )
                                item.type == BrowseType.ALBUMS -> onOpenChild(
                                    WearScreen.ListPicker(
                                        title = item.title,
                                        browseType = BrowseType.SONGS,
                                        parentId = "album:${item.id}",
                                        contextType = BrowseType.ALBUMS,
                                        contextId = item.id,
                                    ),
                                )
                                item.type == BrowseType.PLAYLISTS || item.type == BrowseType.SMART_PLAYLISTS -> onOpenChild(
                                    WearScreen.ListPicker(
                                        title = item.title,
                                        browseType = BrowseType.SONGS,
                                        parentId = "playlist:${item.id}",
                                        contextType = item.type,
                                        contextId = item.id,
                                    ),
                                )
                            }
                        },
                        label = { Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = if (item.subtitle.isNotBlank()) {
                            { Text(item.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        } else null,
                        colors = ChipDefaults.chipColors(
                            backgroundColor = WearAuraColors.SurfaceElevated,
                            contentColor = WearAuraColors.OnSurface,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun WearVolumeDacScreen(
    syncClient: DataLayerWearSyncClient,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberScalingLazyListState()
    var devices by remember { mutableStateOf<List<WearOutputDevice>>(emptyList()) }
    var visualLevel by remember { mutableFloatStateOf(0.6f) }

    LaunchedEffect(Unit) {
        devices = syncClient.getOutputDevices()
    }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(WearAuraColors.OledBlack),
        ) {
            // Curved volume arc
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp),
            ) {
                val stroke = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                drawArc(
                    color = WearAuraColors.Divider,
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    style = stroke,
                )
                drawArc(
                    color = WearAuraColors.PhosphorMint,
                    startAngle = 135f,
                    sweepAngle = 270f * visualLevel,
                    useCenter = false,
                    style = stroke,
                )
            }

            ScalingLazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item {
                    Text(
                        text = stringResource(R.string.wear_volume_title),
                        style = WearMonoSmall,
                        color = WearAuraColors.SignalAmber,
                        modifier = Modifier.clickable(onClick = onBack),
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        Button(
                            onClick = {
                                visualLevel = (visualLevel - 0.1f).coerceAtLeast(0f)
                                scope.launch { syncClient.sendTransport(TransportAction.VOLUME_DOWN) }
                            },
                            colors = ButtonDefaults.secondaryButtonColors(
                                backgroundColor = WearAuraColors.SurfaceElevated,
                                contentColor = WearAuraColors.OnSurface,
                            ),
                        ) {
                            Text(stringResource(R.string.wear_volume_down))
                        }
                        Button(
                            onClick = {
                                visualLevel = (visualLevel + 0.1f).coerceAtMost(1f)
                                scope.launch { syncClient.sendTransport(TransportAction.VOLUME_UP) }
                            },
                            colors = ButtonDefaults.secondaryButtonColors(
                                backgroundColor = WearAuraColors.SurfaceElevated,
                                contentColor = WearAuraColors.OnSurface,
                            ),
                        ) {
                            Text(stringResource(R.string.wear_volume_up))
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(2.dp)) }
                if (devices.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.wear_outputs_empty),
                            style = WearMonoSmall,
                            color = WearAuraColors.OnSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    items(devices, key = { it.id }) { dev ->
                        Chip(
                            onClick = {
                                scope.launch {
                                    syncClient.setOutputDevice(dev.id)
                                    devices = syncClient.getOutputDevices()
                                }
                            },
                            label = { Text(dev.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            secondaryLabel = if (dev.isActive) {
                                { Text(stringResource(R.string.wear_device_active)) }
                            } else null,
                            colors = ChipDefaults.chipColors(
                                backgroundColor = if (dev.isActive) WearAuraColors.SurfaceActive else WearAuraColors.SurfaceElevated,
                                contentColor = if (dev.isActive) WearAuraColors.PhosphorMint else WearAuraColors.OnSurface,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (dev.isActive) {
                                        Modifier.border(1.dp, WearAuraColors.PhosphorMint, RoundedCornerShape(24.dp))
                                    } else Modifier,
                                ),
                        )
                    }
                }
            }
        }
    }
}
