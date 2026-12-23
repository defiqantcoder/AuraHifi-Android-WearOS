package com.vibeplay.wear

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.HorizontalPageIndicator
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PageIndicatorState
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.vibeplay.core.sync.BrowseType
import com.vibeplay.core.sync.DataLayerWearSyncClient
import com.vibeplay.core.sync.TransportAction
import com.vibeplay.core.sync.WearBrowseItem
import com.vibeplay.core.sync.WearOutputDevice
import com.vibeplay.core.sync.WearPlaybackState
import com.vibeplay.wear.ui.theme.WearAuraColors
import com.vibeplay.wear.ui.theme.WearAuraTheme
import com.vibeplay.wear.ui.theme.WearMonoSmall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object WearThumbCache {
    private val cache = object : LruCache<String, ImageBitmap>(32) {}
    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, bmp: ImageBitmap) {
        cache.put(key, bmp)
    }
}

@Composable
private fun rememberDecodedWearThumb(b64: String?): ImageBitmap? {
    var bmp by remember(b64) { mutableStateOf(b64?.let { WearThumbCache.get(it) }) }
    LaunchedEffect(b64) {
        if (b64.isNullOrBlank() || bmp != null) return@LaunchedEffect
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
        if (decoded != null) {
            WearThumbCache.put(b64, decoded)
            bmp = decoded
        }
    }
    return bmp
}

private const val ROUTE_HOME = "home"
private const val ROUTE_LIST = "list/{title}/{browseType}?parentId={parentId}&contextType={contextType}&contextId={contextId}"

private fun listRoute(
    title: String,
    browseType: BrowseType,
    parentId: String? = null,
    contextType: BrowseType? = null,
    contextId: String? = null,
): String {
    val encTitle = Uri.encode(title)
    val encParent = Uri.encode(parentId.orEmpty())
    val encCtxType = contextType?.name.orEmpty()
    val encCtxId = Uri.encode(contextId.orEmpty())
    return "list/$encTitle/${browseType.name}?parentId=$encParent&contextType=$encCtxType&contextId=$encCtxId"
}

class WearMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val startTab = intent?.getStringExtra(EXTRA_START_TAB)
            ?: intent?.data?.getQueryParameter("tab")
        val initialPage = if (startTab == TAB_BROWSE) 0 else 1
        val syncClient = DataLayerWearSyncClient(applicationContext)
        setContent {
            WearAuraTheme {
                WearAppShell(syncClient = syncClient, initialPage = initialPage)
            }
        }
    }

    companion object {
        const val EXTRA_START_TAB = "start_tab"
        const val TAB_BROWSE = "browse"
    }
}

@Composable
private fun WearAppShell(
    syncClient: DataLayerWearSyncClient,
    initialPage: Int = 1,
) {
    val navController = rememberSwipeDismissableNavController()
    val scope = rememberCoroutineScope()
    val playbackState by syncClient.playbackState.collectAsStateWithLifecycle(
        initialValue = WearPlaybackState(isConnected = false),
    )

    // Root horizontal pager: 0 = Browse Hub, 1 = Now Playing (default), 2 = Volume & DAC
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { 3 })

    SwipeDismissableNavHost(
        navController = navController,
        startDestination = ROUTE_HOME,
    ) {
        composable(ROUTE_HOME) {
            val indicatorState = remember(pagerState) {
                object : PageIndicatorState {
                    override val pageCount: Int get() = pagerState.pageCount
                    override val pageOffset: Float get() = pagerState.currentPageOffsetFraction
                    override val selectedPage: Int get() = pagerState.currentPage
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(WearAuraColors.OledBlack),
            ) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    when (page) {
                        0 -> WearBrowseHubPage(
                            onBackToNowPlaying = {
                                scope.launch { pagerState.animateScrollToPage(1) }
                            },
                            onSelectCategory = { title, type ->
                                navController.navigate(listRoute(title, type))
                            },
                        )

                        1 -> WearNowPlayingPage(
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
                            onOpenBrowse = {
                                scope.launch { pagerState.animateScrollToPage(0) }
                            },
                            onOpenQueue = {
                                navController.navigate(listRoute("Queue", BrowseType.QUEUE))
                            },
                            onOpenVolume = {
                                scope.launch { pagerState.animateScrollToPage(2) }
                            },
                        )

                        else -> WearVolumeDacPage(
                            syncClient = syncClient,
                            onBackToNowPlaying = {
                                scope.launch { pagerState.animateScrollToPage(1) }
                            },
                        )
                    }
                }

                HorizontalPageIndicator(
                    pageIndicatorState = indicatorState,
                    selectedColor = WearAuraColors.SignalAmber,
                    unselectedColor = WearAuraColors.Divider,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 6.dp),
                )
            }
        }

        composable(
            route = ROUTE_LIST,
            arguments = listOf(
                navArgument("title") { type = NavType.StringType },
                navArgument("browseType") { type = NavType.StringType },
                navArgument("parentId") { type = NavType.StringType; defaultValue = "" },
                navArgument("contextType") { type = NavType.StringType; defaultValue = "" },
                navArgument("contextId") { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val title = entry.arguments?.getString("title").orEmpty()
            val browseType = entry.arguments?.getString("browseType")
                ?.let { runCatching { BrowseType.valueOf(it) }.getOrNull() }
                ?: BrowseType.SONGS
            val parentId = entry.arguments?.getString("parentId")?.ifBlank { null }
            val contextType = entry.arguments?.getString("contextType")
                ?.ifBlank { null }
                ?.let { runCatching { BrowseType.valueOf(it) }.getOrNull() }
            val contextId = entry.arguments?.getString("contextId")?.ifBlank { null }

            WearListPickerScreen(
                title = title,
                browseType = browseType,
                parentId = parentId,
                contextType = contextType,
                contextId = contextId,
                syncClient = syncClient,
                onBack = { navController.popBackStack() },
                onOpenChild = { childTitle, childType, childParent, childCtxType, childCtxId ->
                    navController.navigate(
                        listRoute(childTitle, childType, childParent, childCtxType, childCtxId),
                    )
                },
                onPlayTriggered = {
                    navController.popBackStack(ROUTE_HOME, inclusive = false)
                    scope.launch { pagerState.animateScrollToPage(1) }
                },
            )
        }
    }
}

@Composable
private fun WearNowPlayingPage(
    state: WearPlaybackState,
    onTogglePlayPause: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onOpenBrowse: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenVolume: () -> Unit,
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
                    .padding(horizontal = 18.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Micro format / DAC badge
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(WearAuraColors.SurfaceElevated)
                        .border(1.dp, WearAuraColors.Divider, CircleShape)
                        .clickable(onClick = onOpenVolume)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = state.formatBadge.ifBlank { stringResource(R.string.wear_badge_standby) },
                        style = WearMonoSmall,
                        color = if (state.isBitPerfect) WearAuraColors.PhosphorMint else WearAuraColors.OnSurfaceVariant,
                        maxLines = 1,
                    )
                }

                // Track Title & Artist (with compact album art thumbnail when available)
                val nowThumb = rememberDecodedWearThumb(state.thumbnailB64)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (nowThumb != null) {
                        Image(
                            bitmap = nowThumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .border(1.dp, WearAuraColors.Divider, RoundedCornerShape(4.dp)),
                        )
                    }
                    Column(
                        horizontalAlignment = if (nowThumb != null) Alignment.Start else Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = state.title.ifBlank { stringResource(R.string.wear_now_playing_idle_title) },
                            style = MaterialTheme.typography.title3,
                            color = WearAuraColors.OnSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = if (nowThumb != null) TextAlign.Start else TextAlign.Center,
                        )
                        Text(
                            text = state.artist.ifBlank { stringResource(R.string.wear_now_playing_idle_subtitle) },
                            style = MaterialTheme.typography.body2,
                            color = WearAuraColors.OnSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = if (nowThumb != null) TextAlign.Start else TextAlign.Center,
                        )
                    }
                }

                // Transport Controls (larger hit targets for watch use)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onPrev),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SkipPrevious,
                            contentDescription = stringResource(R.string.wear_cd_prev),
                            tint = WearAuraColors.OnSurface,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Button(
                        onClick = onTogglePlayPause,
                        colors = ButtonDefaults.primaryButtonColors(
                            backgroundColor = WearAuraColors.SignalAmber,
                            contentColor = WearAuraColors.OnSignalAmber,
                        ),
                        modifier = Modifier.size(46.dp),
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = stringResource(R.string.wear_cd_play_pause),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onNext),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SkipNext,
                            contentDescription = stringResource(R.string.wear_cd_next),
                            tint = WearAuraColors.OnSurface,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                // Quick Navigation Buttons (swipe OR tap!)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(WearAuraColors.SurfaceElevated)
                            .border(1.dp, WearAuraColors.Divider, CircleShape)
                            .clickable(onClick = onOpenBrowse),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.LibraryMusic,
                            contentDescription = stringResource(R.string.wear_cd_browse),
                            tint = WearAuraColors.SignalAmber,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(WearAuraColors.SurfaceElevated)
                            .border(1.dp, WearAuraColors.Divider, CircleShape)
                            .clickable(onClick = onOpenQueue),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.QueueMusic,
                            contentDescription = stringResource(R.string.wear_nav_queue),
                            tint = WearAuraColors.OnSurface,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(WearAuraColors.SurfaceElevated)
                            .border(1.dp, WearAuraColors.Divider, CircleShape)
                            .clickable(onClick = onOpenVolume),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Speaker,
                            contentDescription = stringResource(R.string.wear_cd_volume),
                            tint = WearAuraColors.PhosphorMint,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WearBrowseHubPage(
    onBackToNowPlaying: () -> Unit,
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
                )
            }
            item {
                Chip(
                    onClick = onBackToNowPlaying,
                    label = { Text(stringResource(R.string.wear_nav_now_playing)) },
                    icon = { Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    colors = ChipDefaults.chipColors(
                        backgroundColor = WearAuraColors.SurfaceActive,
                        contentColor = WearAuraColors.SignalAmber,
                        iconColor = WearAuraColors.SignalAmber,
                    ),
                    modifier = Modifier.fillMaxWidth(),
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
    title: String,
    browseType: BrowseType,
    parentId: String?,
    contextType: BrowseType?,
    contextId: String?,
    syncClient: DataLayerWearSyncClient,
    onBack: () -> Unit,
    onOpenChild: (String, BrowseType, String?, BrowseType?, String?) -> Unit,
    onPlayTriggered: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberScalingLazyListState()
    var items by remember(browseType, parentId) { mutableStateOf<List<WearBrowseItem>>(emptyList()) }
    var loaded by remember(browseType, parentId) { mutableStateOf(false) }

    LaunchedEffect(browseType, parentId) {
        items = syncClient.getLibraryPage(
            type = browseType,
            parentId = parentId,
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
            // Clear, large-hit-target Back chip (in addition to native swipe-right-to-dismiss!)
            item {
                Chip(
                    onClick = onBack,
                    label = {
                        Text(
                            text = title.ifBlank { stringResource(R.string.wear_action_back) },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    icon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.wear_cd_back),
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    colors = ChipDefaults.chipColors(
                        backgroundColor = WearAuraColors.SurfaceActive,
                        contentColor = WearAuraColors.SignalAmber,
                        iconColor = WearAuraColors.SignalAmber,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (contextType != null && contextId != null && items.isNotEmpty()) {
                item {
                    Chip(
                        onClick = {
                            scope.launch {
                                syncClient.playItem(type = contextType, id = contextId)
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
                    val itemThumb = rememberDecodedWearThumb(item.thumbnailB64)
                    Chip(
                        onClick = {
                            when {
                                item.isPlayable -> scope.launch {
                                    syncClient.playItem(
                                        type = item.type,
                                        id = item.id,
                                        contextType = contextType,
                                        contextId = contextId,
                                    )
                                    onPlayTriggered()
                                }
                                item.type == BrowseType.ARTISTS -> onOpenChild(
                                    item.title,
                                    BrowseType.ALBUMS,
                                    item.id,
                                    BrowseType.ARTISTS,
                                    item.id,
                                )
                                item.type == BrowseType.ALBUMS -> onOpenChild(
                                    item.title,
                                    BrowseType.SONGS,
                                    "album:${item.id}",
                                    BrowseType.ALBUMS,
                                    item.id,
                                )
                                item.type == BrowseType.PLAYLISTS || item.type == BrowseType.SMART_PLAYLISTS -> onOpenChild(
                                    item.title,
                                    BrowseType.SONGS,
                                    "playlist:${item.id}",
                                    item.type,
                                    item.id,
                                )
                            }
                        },
                        icon = if (itemThumb != null) {
                            {
                                Image(
                                    bitmap = itemThumb,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(RoundedCornerShape(4.dp)),
                                )
                            }
                        } else null,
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
private fun WearVolumeDacPage(
    syncClient: DataLayerWearSyncClient,
    onBackToNowPlaying: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberScalingLazyListState()
    val focusRequester = remember { FocusRequester() }
    var devices by remember { mutableStateOf<List<WearOutputDevice>>(emptyList()) }
    var visualLevel by remember { mutableFloatStateOf(0.6f) }

    LaunchedEffect(Unit) {
        devices = syncClient.getOutputDevices()
        runCatching { focusRequester.requestFocus() }
    }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(WearAuraColors.OledBlack)
                .onRotaryScrollEvent { event ->
                    val delta = event.verticalScrollPixels
                    if (delta > 0f) {
                        visualLevel = (visualLevel + 0.05f).coerceAtMost(1f)
                        scope.launch { syncClient.sendTransport(TransportAction.VOLUME_UP) }
                    } else if (delta < 0f) {
                        visualLevel = (visualLevel - 0.05f).coerceAtLeast(0f)
                        scope.launch { syncClient.sendTransport(TransportAction.VOLUME_DOWN) }
                    }
                    true
                }
                .focusRequester(focusRequester)
                .focusable(),
        ) {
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
                item {
                    Chip(
                        onClick = onBackToNowPlaying,
                        label = { Text(stringResource(R.string.wear_nav_now_playing)) },
                        icon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(R.string.wear_cd_back),
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        colors = ChipDefaults.chipColors(
                            backgroundColor = WearAuraColors.SurfaceActive,
                            contentColor = WearAuraColors.SignalAmber,
                            iconColor = WearAuraColors.SignalAmber,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
