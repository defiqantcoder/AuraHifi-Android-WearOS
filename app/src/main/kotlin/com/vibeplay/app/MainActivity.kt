package com.vibeplay.app

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.vibeplay.app.service.VibePlayMediaLibraryService
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vibeplay.app.data.AddonRegistry
import com.vibeplay.app.data.ApiKeyProvider
import com.vibeplay.app.data.ApiKeyTester
import com.vibeplay.app.data.GeminiParseResult
import com.vibeplay.app.data.GeminiSmartPlaylistClient
import com.vibeplay.app.data.LocalAiParseResult
import com.vibeplay.app.data.LocalAiSmartPlaylistClient
import com.vibeplay.app.data.LrcLine
import com.vibeplay.app.data.LrcLyricsParser
import com.vibeplay.app.data.SmartPlaylistParserMode
import com.vibeplay.app.data.WrappedShareCardRenderer
import com.vibeplay.app.ui.AddOnsScreen
import com.vibeplay.app.ui.AlbumActionSheet
import com.vibeplay.app.ui.AlbumDetailScreen
import com.vibeplay.app.ui.AlbumMetadataDialog
import com.vibeplay.app.ui.ArtistDetailScreen
import com.vibeplay.app.ui.LibraryDetailDestination
import com.vibeplay.app.ui.LibraryHubScreen
import com.vibeplay.app.ui.NowPlayingScreen
import com.vibeplay.app.ui.SettingsScreen
import com.vibeplay.app.ui.SignalPathSheet
import com.vibeplay.app.ui.SmartPlaylistsScreen
import com.vibeplay.app.ui.TrackActionSheet
import com.vibeplay.app.ui.TrackCollectionDetailScreen
import com.vibeplay.app.ui.TrackTechnicalInfoDialog
import com.vibeplay.app.ui.WrappedScreen
import com.vibeplay.core.database.entity.AlbumEntity
import com.vibeplay.core.database.entity.TrackEntity
import com.vibeplay.core.database.WrappedReport
import com.vibeplay.core.database.WrappedTimeframe
import com.vibeplay.app.ui.theme.AuraHiFiTheme
import com.vibeplay.app.ui.theme.AuraThemeVariant
import com.vibeplay.app.ui.theme.LocalAuraColors
import com.vibeplay.app.ui.theme.LocalAuraMono
import com.vibeplay.core.audio.OutputType
import com.vibeplay.core.audio.ReplayGainMode
import com.vibeplay.core.database.entity.PlaylistEntity
import com.vibeplay.core.model.OutputTransportMode
import com.vibeplay.core.model.RepeatMode
import com.vibeplay.core.model.SmartPlaylistQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        if (com.vibeplay.app.service.PhoneWearSyncService.isAutoLaunchEnabled(applicationContext)) {
            com.vibeplay.app.service.PhoneWearSyncService.launchWearCompanion(applicationContext)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appGraph = VibePlayAppGraph.getInstance(applicationContext)

        // Start & connect the MediaLibraryService immediately so Pixel Buds touch controls,
        // lock screen controls, and pull-down shade notification controls are always live.
        appGraph.ensureMediaServiceStarted()
        val sessionToken = SessionToken(this, ComponentName(this, VibePlayMediaLibraryService::class.java))
        runCatching {
            MediaController.Builder(this, sessionToken).buildAsync()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }

        setContent {
            var themeVariant by rememberSaveable { mutableStateOf(AuraThemeVariant.TACTILE_CARBON) }
            AuraHiFiTheme(variant = themeVariant) {
                TactileInstrumentShell(
                    appGraph = appGraph,
                    themeVariant = themeVariant,
                    onSelectTheme = { themeVariant = it },
                )
            }
        }
    }
}

@Composable
private fun TactileInstrumentShell(
    appGraph: VibePlayAppGraph,
    themeVariant: AuraThemeVariant,
    onSelectTheme: (AuraThemeVariant) -> Unit,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current

    var selectedNav by rememberSaveable { mutableIntStateOf(0) }
    var showSearchBar by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showSignalPathSheet by remember { mutableStateOf(false) }
    var showNowPlaying by remember { mutableStateOf(false) }
    var showWrapped by remember { mutableStateOf(false) }
    var detailStack by remember { mutableStateOf<List<LibraryDetailDestination>>(emptyList()) }
    var activeActionTrack by remember { mutableStateOf<TrackEntity?>(null) }
    var infoDialogTrack by remember { mutableStateOf<TrackEntity?>(null) }
    var activeActionAlbum by remember { mutableStateOf<AlbumEntity?>(null) }
    var infoDialogAlbum by remember { mutableStateOf<AlbumEntity?>(null) }
    var wrappedTimeframe by remember { mutableStateOf(WrappedTimeframe.LAST_30_DAYS) }
    var wrappedCustomStart by remember { mutableStateOf<Long?>(null) }
    var wrappedCustomEnd by remember { mutableStateOf<Long?>(null) }
    var wrappedReport by remember {
        mutableStateOf(WrappedReport(WrappedTimeframe.LAST_30_DAYS, 0L, 0L))
    }

    LaunchedEffect(showWrapped, wrappedTimeframe, wrappedCustomStart, wrappedCustomEnd) {
        if (showWrapped) {
            wrappedReport = withContext(Dispatchers.IO) {
                appGraph.wrappedRepository.generateReport(
                    timeframe = wrappedTimeframe,
                    customStartMs = wrappedCustomStart,
                    customEndMs = wrappedCustomEnd,
                )
            }
        }
    }

    var exclusiveModeEnabled by rememberSaveable { mutableStateOf(true) }
    var experimentalDirectUsbfs by rememberSaveable { mutableStateOf(false) }
    var replayGainMode by remember { mutableStateOf(ReplayGainMode.OFF) }
    var crossfadeSeconds by rememberSaveable { mutableIntStateOf(0) }
    var playbackSpeed by rememberSaveable { mutableFloatStateOf(1.0f) }

    var configuredKeys by remember {
        mutableStateOf(ApiKeyProvider.entries.associateWith { appGraph.secretStore.hasKey(it) })
    }
    var providerOptIns by remember {
        mutableStateOf(ApiKeyProvider.entries.associateWith { appGraph.secretStore.isOptInEnabled(it) })
    }
    val hasGeminiKey = configuredKeys[ApiKeyProvider.GEMINI] == true
    val geminiOptIn = providerOptIns[ApiKeyProvider.GEMINI] == true
    val refreshApiKeyState = {
        configuredKeys = ApiKeyProvider.entries.associateWith { appGraph.secretStore.hasKey(it) }
        providerOptIns = ApiKeyProvider.entries.associateWith { appGraph.secretStore.isOptInEnabled(it) }
    }
    var localAiConfig by remember { mutableStateOf(appGraph.localAiConfigStore.load()) }
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingLyricsImportTrackId by remember { mutableStateOf<String?>(null) }
    var cachedLyricsRaw by remember { mutableStateOf<String?>(null) }
    var lyricsReloadNonce by remember { mutableIntStateOf(0) }
    val smartJson = remember { Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = false } }
    var autoLaunchWear by remember {
        mutableStateOf(com.vibeplay.app.service.PhoneWearSyncService.isAutoLaunchEnabled(context))
    }

    // Intuitive Android Back button / edge-swipe navigation
    BackHandler(enabled = showNowPlaying || showWrapped || detailStack.isNotEmpty() || showSearchBar || selectedNav != 0) {
        when {
            showNowPlaying -> showNowPlaying = false
            showWrapped -> showWrapped = false
            detailStack.isNotEmpty() -> detailStack = detailStack.dropLast(1)
            showSearchBar -> {
                showSearchBar = false
                searchQuery = ""
            }
            selectedNav != 0 -> selectedNav = 0
        }
    }

    val devices by appGraph.dacMonitor.devices.collectAsStateWithLifecycle()
    val activeDevice by appGraph.dacMonitor.activeDevice.collectAsStateWithLifecycle()
    val signalPath by appGraph.audioEngine.signalPath.collectAsStateWithLifecycle()
    val isPlaying by appGraph.audioEngine.isPlaying.collectAsStateWithLifecycle()
    val positionMs by appGraph.audioEngine.positionMs.collectAsStateWithLifecycle()
    val durationMs by appGraph.audioEngine.durationMs.collectAsStateWithLifecycle()
    val scanProgress by appGraph.safLibraryScanner.progress.collectAsStateWithLifecycle()
    val queueState by appGraph.queueManager.state.collectAsStateWithLifecycle()
    val sleepTimerState by appGraph.sleepTimerController.state.collectAsStateWithLifecycle()
    val spatialState by appGraph.audioEngine.spatialDspAddon.state.collectAsStateWithLifecycle()
    val addonManifests by appGraph.addonRegistry.manifests.collectAsStateWithLifecycle()

    val libraryDao = appGraph.database.libraryDao()
    val tracks by libraryDao.observeAllTracks().collectAsStateWithLifecycle(initialValue = emptyList())
    val albums by libraryDao.observeAlbums().collectAsStateWithLifecycle(initialValue = emptyList())
    val artists by libraryDao.observeArtists().collectAsStateWithLifecycle(initialValue = emptyList())
    val folders by libraryDao.observeFolders().collectAsStateWithLifecycle(initialValue = emptyList())
    val playlists by appGraph.database.playlistDao().observePlaylists().collectAsStateWithLifecycle(initialValue = emptyList())

    val tracksById = remember(tracks) { tracks.associateBy { it.id } }
    val artistsById = remember(artists) { artists.associateBy { it.id } }
    val albumsById = remember(albums) { albums.associateBy { it.id } }
    val currentTrack = queueState.currentTrackId?.let { tracksById[it] }
    val queueTracks = queueState.trackIds.mapNotNull { tracksById[it] }

    var cachedLyricsLines by remember { mutableStateOf<List<LrcLine>>(emptyList()) }
    LaunchedEffect(currentTrack?.id, lyricsReloadNonce) {
        val id = currentTrack?.id
        if (id == null) {
            cachedLyricsLines = emptyList()
            cachedLyricsRaw = null
        } else {
            val raw = withContext(Dispatchers.IO) {
                libraryDao.getLyricsCache(id)?.linesJson
            }
            cachedLyricsRaw = raw
            cachedLyricsLines = if (raw != null) LrcLyricsParser.parse(raw) else emptyList()
        }
    }

    val lyricsPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val targetTrackId = pendingLyricsImportTrackId ?: currentTrack?.id
        pendingLyricsImportTrackId = null
        if (uri != null && targetTrackId != null) {
            coroutineScope.launch {
                val res = appGraph.enricher.importLocalLyrics(targetTrackId, uri)
                if (targetTrackId == currentTrack?.id) {
                    lyricsReloadNonce++
                }
                snackbarHostState.showSnackbar(res.message)
            }
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            coroutineScope.launch {
                appGraph.safLibraryScanner.scanTreeUri(treeUri)
            }
        }
    }

    LaunchedEffect(scanProgress.isScanning, scanProgress.errorMessage) {
        val err = scanProgress.errorMessage
        if (!scanProgress.isScanning && !err.isNullOrBlank()) {
            snackbarHostState.showSnackbar(
                context.getString(R.string.status_scan_error_format, err),
            )
            appGraph.safLibraryScanner.clearError()
        }
    }

    val dacPillText = when (val dev = activeDevice) {
        null -> stringResource(R.string.dac_status_standby)
        else -> when {
            dev.type == OutputType.USB_DAC && !dev.isUsbPermissionGranted ->
                stringResource(R.string.dac_status_permission_needed_format, dev.name)
            dev.type == OutputType.USB_DAC ->
                stringResource(R.string.dac_status_connected_format, dev.name)
            else -> stringResource(R.string.dac_status_output_format, dev.name)
        }
    }

    val dacPillDotColor = when {
        activeDevice?.type == OutputType.USB_DAC && activeDevice?.isUsbPermissionGranted == true ->
            colors.phosphorMint
        activeDevice?.type == OutputType.USB_DAC -> colors.signalAmber
        else -> colors.onSurfaceVariant
    }

    val libraryStatusText = when {
        scanProgress.isScanning -> stringResource(
            R.string.status_scanning_progress,
            scanProgress.tracksIndexed,
            scanProgress.filesScanned,
        )
        tracks.isNotEmpty() -> stringResource(R.string.status_library_track_count, tracks.size)
        else -> stringResource(R.string.status_library_empty)
    }

    val transportStatusText = when (signalPath?.transportMode) {
        OutputTransportMode.DIRECT_USB_BIT_PERFECT ->
            stringResource(R.string.status_transport_direct_usb)
        OutputTransportMode.ANDROID14_BIT_PERFECT ->
            stringResource(R.string.status_transport_android14)
        OutputTransportMode.DSP_PROCESSED ->
            stringResource(R.string.status_transport_dsp)
        OutputTransportMode.RESAMPLED ->
            stringResource(R.string.status_transport_resampled)
        OutputTransportMode.FALLBACK_AAUDIO ->
            stringResource(R.string.status_transport_aaudio)
        null -> stringResource(R.string.status_bit_perfect_ready)
    }

    val cycleTheme = {
        val next = when (themeVariant) {
            AuraThemeVariant.TACTILE_CARBON -> AuraThemeVariant.TACTILE_OLED
            AuraThemeVariant.TACTILE_OLED -> AuraThemeVariant.TACTILE_DAYLIGHT
            AuraThemeVariant.TACTILE_DAYLIGHT -> AuraThemeVariant.TACTILE_CARBON
        }
        onSelectTheme(next)
    }

    Scaffold(
        containerColor = colors.surfaceCanvas,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceCanvas)
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.brand_wordmark),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.onSurface,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = colors.surfaceElevated,
                            border = BorderStroke(1.dp, colors.divider),
                            modifier = Modifier.clickable { showSignalPathSheet = true },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(dacPillDotColor),
                                )
                                Text(
                                    text = dacPillText,
                                    style = mono.monoSm,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.surfaceElevated)
                                .border(1.dp, colors.divider, RoundedCornerShape(4.dp))
                                .clickable { showWrapped = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.BarChart,
                                contentDescription = stringResource(R.string.cd_open_wrapped),
                                tint = colors.signalAmber,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.surfaceElevated)
                                .border(1.dp, colors.divider, RoundedCornerShape(4.dp))
                                .clickable(onClick = cycleTheme),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Contrast,
                                contentDescription = stringResource(R.string.cd_theme_toggle),
                                tint = colors.onSurface,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (showSearchBar) colors.surfaceActive else colors.surfaceElevated)
                                .border(1.dp, colors.divider, RoundedCornerShape(4.dp))
                                .clickable {
                                    selectedNav = 0
                                    showSearchBar = !showSearchBar
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = stringResource(R.string.cd_search_library),
                                tint = if (showSearchBar) colors.signalAmber else colors.onSurface,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceRecessed)
                        .clickable { showSignalPathSheet = true }
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = libraryStatusText,
                        style = mono.monoSm,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        text = transportStatusText,
                        style = mono.monoSm,
                        color = if (signalPath?.isBitPerfect == true || signalPath == null) {
                            colors.phosphorMint
                        } else {
                            colors.signalAmber
                        },
                    )
                }
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceRecessed)
                    .navigationBarsPadding(),
            ) {
                // Docked Mini-Player bar when a track is loaded
                if (currentTrack != null) {
                    HorizontalDivider(thickness = 1.dp, color = colors.divider)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surfaceElevated)
                            .clickable { showNowPlaying = true }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentTrack.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = artistsById[currentTrack.artistId]?.name.orEmpty(),
                                style = mono.monoSm,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.signalAmber)
                                .clickable {
                                    if (isPlaying) appGraph.audioEngine.pause()
                                    else appGraph.audioEngine.play()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = stringResource(R.string.cd_play_pause),
                                tint = colors.onControlActive,
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val navItems = listOf(
                        Icons.Outlined.LibraryMusic to R.string.nav_library,
                        Icons.AutoMirrored.Outlined.PlaylistPlay to R.string.nav_smart_playlists,
                        Icons.Outlined.Extension to R.string.nav_addons,
                        Icons.Outlined.Settings to R.string.nav_settings,
                    )
                    navItems.forEachIndexed { idx, (icon, labelRes) ->
                        val active = idx == selectedNav
                        val tint = if (active) colors.signalAmber else colors.onSurfaceVariant
                        Column(
                            modifier = Modifier
                                .clickable { selectedNav = idx }
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = stringResource(labelRes),
                                tint = tint,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.labelSmall,
                                color = tint,
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)

        when (selectedNav) {
            0 -> {
                val activeDetail = detailStack.lastOrNull()
                val playCollection: (List<TrackEntity>, Int, Boolean) -> Unit = { list, idx, shuffle ->
                    if (list.isNotEmpty()) {
                        val ordered = if (shuffle) list.shuffled() else list
                        val startIdx = if (shuffle) 0 else idx.coerceIn(0, ordered.lastIndex)
                        val ids = ordered.map { it.id }
                        coroutineScope.launch {
                            appGraph.queueManager.setQueue(ids, startIdx)
                            if (shuffle) {
                                appGraph.audioEngine.setShuffleEnabled(true)
                            }
                            appGraph.playTrackById(ids[startIdx], ids, startIdx, autoPlay = true)
                            showNowPlaying = true
                        }
                    }
                }
                val queueCollection: (List<TrackEntity>) -> Unit = { list ->
                    if (list.isNotEmpty()) {
                        coroutineScope.launch {
                            appGraph.queueManager.addToQueue(list.map { it.id })
                        }
                    }
                }
                val saveSelectionPlaylist: (String, List<TrackEntity>) -> Unit = { name, list ->
                    if (list.isNotEmpty()) {
                        coroutineScope.launch(Dispatchers.IO) {
                            val nowMs = System.currentTimeMillis()
                            val pid = "sel_$nowMs"
                            appGraph.database.playlistDao().upsertPlaylist(
                                PlaylistEntity(
                                    id = pid,
                                    name = name,
                                    isSmart = false,
                                    updatedAtMs = nowMs,
                                ),
                            )
                            val entries = list.mapIndexed { i, t ->
                                com.vibeplay.core.database.entity.PlaylistEntryEntity(
                                    playlistId = pid,
                                    trackId = t.id,
                                    position = i,
                                )
                            }
                            appGraph.database.playlistDao().insertPlaylistEntries(entries)
                        }
                    }
                }

                when (activeDetail) {
                    is LibraryDetailDestination.Album -> {
                        val album = albumsById[activeDetail.albumId]
                        if (album != null) {
                            AlbumDetailScreen(
                                album = album,
                                artistName = artistsById[album.artistId]?.name.orEmpty(),
                                albumTracks = tracks.filter { it.albumId == album.id },
                                currentTrackId = queueState.currentTrackId,
                                onBack = { detailStack = detailStack.dropLast(1) },
                                onOpenArtist = { artistId ->
                                    detailStack = detailStack + LibraryDetailDestination.Artist(artistId)
                                },
                                onPlayTracks = playCollection,
                                onQueueTracks = queueCollection,
                                onSaveSelectedAsPlaylist = saveSelectionPlaylist,
                                onToggleFavorite = { track ->
                                    coroutineScope.launch(Dispatchers.IO) {
                                        libraryDao.setFavorite(track.id, !track.isFavorite)
                                    }
                                },
                                onOpenTrackMenu = { activeActionTrack = it },
                                onEnrichAlbum = {
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(context.getString(R.string.status_enriching))
                                        val res = appGraph.enricher.enrichAlbum(
                                            album = album,
                                            artistName = artistsById[album.artistId]?.name.orEmpty(),
                                            tracks = tracks.filter { it.albumId == album.id },
                                        )
                                        snackbarHostState.showSnackbar(res.message)
                                    }
                                },
                                onViewAlbumMetadata = { infoDialogAlbum = album },
                                modifier = contentModifier,
                            )
                        } else {
                            detailStack = detailStack.dropLast(1)
                        }
                    }

                    is LibraryDetailDestination.Artist -> {
                        val artist = artistsById[activeDetail.artistId]
                        if (artist != null) {
                            val primaryName = com.vibeplay.core.database.SafLibraryScanner.extractPrimaryArtist(artist.name)
                            val matchingArtistIds = artists.filter {
                                it.id == artist.id ||
                                    com.vibeplay.core.database.SafLibraryScanner.extractPrimaryArtist(it.name)
                                        .equals(primaryName, ignoreCase = true)
                            }.map { it.id }.toSet()
                            val artistTracks = tracks.filter { track ->
                                track.artistId in matchingArtistIds || albumsById[track.albumId]?.artistId in matchingArtistIds
                            }
                            val artistAlbumIds = artistTracks.map { it.albumId }.toSet()
                            ArtistDetailScreen(
                                artist = artist.copy(name = primaryName),
                                artistAlbums = albums.filter { it.artistId in matchingArtistIds || it.id in artistAlbumIds },
                                artistTracks = artistTracks,
                                currentTrackId = queueState.currentTrackId,
                                onBack = { detailStack = detailStack.dropLast(1) },
                                onOpenAlbum = { albumId ->
                                    detailStack = detailStack + LibraryDetailDestination.Album(albumId)
                                },
                                onOpenAlbumMenu = { activeActionAlbum = it },
                                onPlayTracks = playCollection,
                                onQueueTracks = queueCollection,
                                onToggleFavorite = { track ->
                                    coroutineScope.launch(Dispatchers.IO) {
                                        libraryDao.setFavorite(track.id, !track.isFavorite)
                                    }
                                },
                                onOpenTrackMenu = { activeActionTrack = it },
                                modifier = contentModifier,
                            )
                        } else {
                            detailStack = detailStack.dropLast(1)
                        }
                    }

                    is LibraryDetailDestination.Genre -> {
                        val genreTracks = tracks.filter {
                            it.genre.ifBlank { "Uncategorized" }.equals(activeDetail.genreName, ignoreCase = true)
                        }
                        TrackCollectionDetailScreen(
                            headingLabel = stringResource(R.string.detail_genre_label),
                            title = activeDetail.genreName,
                            collectionTracks = genreTracks,
                            artistNames = artistsById.mapValues { it.value.name },
                            currentTrackId = queueState.currentTrackId,
                            onBack = { detailStack = detailStack.dropLast(1) },
                            onPlayTracks = playCollection,
                            onQueueTracks = queueCollection,
                            onSaveSelectedAsPlaylist = saveSelectionPlaylist,
                            onToggleFavorite = { track ->
                                coroutineScope.launch(Dispatchers.IO) {
                                    libraryDao.setFavorite(track.id, !track.isFavorite)
                                }
                            },
                            onOpenTrackMenu = { activeActionTrack = it },
                            modifier = contentModifier,
                        )
                    }

                    is LibraryDetailDestination.Playlist -> {
                        var playlistTracks by remember(activeDetail.playlistId) {
                            mutableStateOf<List<TrackEntity>>(emptyList())
                        }
                        var isManualPlaylist by remember(activeDetail.playlistId) {
                            mutableStateOf(false)
                        }
                        var playlistReloadNonce by remember(activeDetail.playlistId) {
                            mutableIntStateOf(0)
                        }
                        LaunchedEffect(activeDetail.playlistId, tracks.size, playlistReloadNonce) {
                            val (manual, loaded) = withContext(Dispatchers.IO) {
                                val meta = appGraph.database.playlistDao().getPlaylistById(activeDetail.playlistId)
                                if (meta != null && meta.isSmart && !meta.ruleJson.isNullOrBlank()) {
                                    val decoded = runCatching {
                                        smartJson.decodeFromString(SmartPlaylistQuery.serializer(), meta.ruleJson!!)
                                    }.getOrNull()
                                    if (decoded != null) {
                                        val ids = appGraph.smartPlaylistEngine.execute(decoded)
                                        if (ids.isNotEmpty()) {
                                            val map = libraryDao.getTracksByIds(ids).associateBy { it.id }
                                            return@withContext false to ids.mapNotNull { map[it] }
                                        }
                                    }
                                }
                                (meta?.isSmart == false) to appGraph.database.playlistDao().getPlaylistTracksOnce(activeDetail.playlistId)
                            }
                            isManualPlaylist = manual
                            playlistTracks = loaded
                        }
                        TrackCollectionDetailScreen(
                            headingLabel = stringResource(R.string.detail_playlist_label),
                            title = activeDetail.playlistName,
                            collectionTracks = playlistTracks,
                            artistNames = artistsById.mapValues { it.value.name },
                            currentTrackId = queueState.currentTrackId,
                            onBack = { detailStack = detailStack.dropLast(1) },
                            onPlayTracks = playCollection,
                            onQueueTracks = queueCollection,
                            onSaveSelectedAsPlaylist = saveSelectionPlaylist,
                            onToggleFavorite = { track ->
                                coroutineScope.launch(Dispatchers.IO) {
                                    libraryDao.setFavorite(track.id, !track.isFavorite)
                                }
                            },
                            onOpenTrackMenu = { activeActionTrack = it },
                            editableOrder = isManualPlaylist,
                            onReorderTrack = { fromIdx, toIdx ->
                                coroutineScope.launch(Dispatchers.IO) {
                                    appGraph.playlistManager.reorderPlaylistTrack(activeDetail.playlistId, fromIdx, toIdx)
                                    withContext(Dispatchers.Main) { playlistReloadNonce++ }
                                }
                            },
                            onRemoveTrack = { idx ->
                                coroutineScope.launch(Dispatchers.IO) {
                                    appGraph.playlistManager.removeTrackAt(activeDetail.playlistId, idx)
                                    withContext(Dispatchers.Main) { playlistReloadNonce++ }
                                }
                            },
                            modifier = contentModifier,
                        )
                    }

                    null -> LibraryHubScreen(
                        tracks = tracks,
                        albums = albums,
                        artists = artists,
                        folders = folders,
                        playlists = playlists,
                        currentTrackId = queueState.currentTrackId,
                        activeDevice = activeDevice,
                        isScanning = scanProgress.isScanning,
                        searchQuery = searchQuery,
                        showSearchBar = showSearchBar,
                        onSearchQueryChange = { searchQuery = it },
                        onAddMusicFolder = { folderPickerLauncher.launch(null) },
                        onRescanFolders = {
                            coroutineScope.launch {
                                val count = appGraph.safLibraryScanner.rescanAllFolders()
                                snackbarHostState.showSnackbar(
                                    context.getString(R.string.status_rescan_done, count),
                                )
                            }
                        },
                        onPlayTracks = { list, idx -> playCollection(list, idx, false) },
                        onShuffleTracks = { queue ->
                            if (queue.isNotEmpty()) {
                                val ids = queue.map { it.id }
                                coroutineScope.launch {
                                    // Preserve the caller's pre-shuffled grouping (e.g. album/artist shuffle order)
                                    appGraph.queueManager.setQueue(ids, 0)
                                    appGraph.audioEngine.setShuffleEnabled(false)
                                    appGraph.playTrackById(ids.first(), ids, 0, autoPlay = true)
                                    showNowPlaying = true
                                }
                            }
                        },
                        onToggleFavorite = { track ->
                            coroutineScope.launch(Dispatchers.IO) {
                                libraryDao.setFavorite(track.id, !track.isFavorite)
                            }
                        },
                        onOpenAlbum = { album ->
                            detailStack = detailStack + LibraryDetailDestination.Album(album.id)
                        },
                        onOpenArtist = { artist ->
                            detailStack = detailStack + LibraryDetailDestination.Artist(artist.id)
                        },
                        onOpenGenre = { genre ->
                            detailStack = detailStack + LibraryDetailDestination.Genre(genre)
                        },
                        onOpenPlaylist = { playlist ->
                            detailStack = detailStack + LibraryDetailDestination.Playlist(playlist.id, playlist.name)
                        },
                        onOpenTrackMenu = { activeActionTrack = it },
                        onOpenAlbumMenu = { activeActionAlbum = it },
                        modifier = contentModifier,
                    )
                }
            }

            1 -> SmartPlaylistsScreen(
                allTracks = tracks,
                savedSmartPlaylists = playlists.filter { it.isSmart },
                hasGeminiKey = hasGeminiKey,
                geminiOptIn = geminiOptIn,
                localAiConfig = localAiConfig,
                onSelectParserMode = { mode ->
                    localAiConfig = localAiConfig.copy(parserMode = mode)
                    appGraph.localAiConfigStore.setParserMode(mode)
                },
                onParseNaturalLanguage = { prompt ->
                    when (localAiConfig.parserMode) {
                        SmartPlaylistParserMode.LOCAL_AI -> {
                            if (localAiConfig.enabled) {
                                when (val localRes = LocalAiSmartPlaylistClient.parsePrompt(prompt, localAiConfig)) {
                                    is LocalAiParseResult.Success ->
                                        localRes.query to "Parsed via Local AI (${localRes.modelUsed})"
                                    is LocalAiParseResult.Failure -> {
                                        val fallback = appGraph.smartPlaylistEngine.parseNaturalLanguage(prompt)
                                        fallback to "Offline fallback (${localRes.reason})"
                                    }
                                }
                            } else {
                                val fallback = appGraph.smartPlaylistEngine.parseNaturalLanguage(prompt)
                                fallback to "Local AI disabled in Settings · used offline parser"
                            }
                        }
                        SmartPlaylistParserMode.GEMINI_CLOUD -> {
                            val storedKey = appGraph.secretStore.getGeminiApiKey()
                            if (geminiOptIn && !storedKey.isNullOrBlank()) {
                                when (val cloud = GeminiSmartPlaylistClient.parsePrompt(prompt, storedKey)) {
                                    is GeminiParseResult.Success ->
                                        cloud.query to "Parsed via ${cloud.modelUsed}"
                                    is GeminiParseResult.Failure -> {
                                        val local = appGraph.smartPlaylistEngine.parseNaturalLanguage(prompt)
                                        local to "Offline fallback (${cloud.reason})"
                                    }
                                }
                            } else {
                                val local = appGraph.smartPlaylistEngine.parseNaturalLanguage(prompt)
                                local to "Gemini key/opt-in not enabled · used offline parser"
                            }
                        }
                        SmartPlaylistParserMode.OFFLINE_SQLITE -> {
                            val local = appGraph.smartPlaylistEngine.parseNaturalLanguage(prompt)
                            local to "Parsed with offline SQLite engine"
                        }
                    }
                },
                onExecuteQuery = { q ->
                    appGraph.smartPlaylistEngine.execute(q)
                },
                onPlayTrackIds = { ids ->
                    if (ids.isNotEmpty()) {
                        coroutineScope.launch {
                            appGraph.playTrackById(ids.first(), ids, 0, autoPlay = true)
                            showNowPlaying = true
                        }
                    }
                },
                onOpenSavedPlaylist = { playlist ->
                    selectedNav = 0
                    detailStack = listOf(LibraryDetailDestination.Playlist(playlist.id, playlist.name))
                },
                onSaveSmartPlaylist = { name, query, nl ->
                    coroutineScope.launch(Dispatchers.IO) {
                        val nowMs = System.currentTimeMillis()
                        val playlistId = "smart_$nowMs"
                        val matched = appGraph.smartPlaylistEngine.execute(query)
                        val serializedRule = runCatching {
                            smartJson.encodeToString(SmartPlaylistQuery.serializer(), query)
                        }.getOrDefault("")
                        appGraph.database.playlistDao().upsertPlaylist(
                            PlaylistEntity(
                                id = playlistId,
                                name = name,
                                isSmart = true,
                                ruleJson = serializedRule,
                                naturalQuery = nl,
                                updatedAtMs = nowMs,
                            ),
                        )
                        if (matched.isNotEmpty()) {
                            val entries = matched.mapIndexed { idx, tid ->
                                com.vibeplay.core.database.entity.PlaylistEntryEntity(
                                    playlistId = playlistId,
                                    trackId = tid,
                                    position = idx,
                                )
                            }
                            runCatching { appGraph.database.playlistDao().insertPlaylistEntries(entries) }
                        }
                        withContext(Dispatchers.Main) {
                            snackbarHostState.showSnackbar("Saved \"$name\" (${matched.size} tracks)")
                        }
                    }
                },
                onSaveGeminiConfig = { apiKey, optIn ->
                    if (apiKey.isNotBlank()) {
                        appGraph.secretStore.saveGeminiApiKey(apiKey)
                    }
                    appGraph.secretStore.setGeminiOptInEnabled(optIn)
                    refreshApiKeyState()
                },
                onTestGeminiKey = { draft ->
                    val candidate = draft.trim().ifEmpty { appGraph.secretStore.getGeminiApiKey().orEmpty() }
                    ApiKeyTester.test(ApiKeyProvider.GEMINI, candidate)
                },
                onClearGeminiKey = {
                    appGraph.secretStore.clearGeminiApiKey()
                    appGraph.secretStore.setGeminiOptInEnabled(false)
                    refreshApiKeyState()
                },
                modifier = contentModifier,
            )

            2 -> AddOnsScreen(
                manifests = addonManifests,
                spatialState = spatialState,
                onToggleAddon = { manifest, enabled ->
                    appGraph.addonRegistry.setEnabled(manifest.id, enabled)
                    when (manifest.id) {
                        AddonRegistry.ID_SPATIAL -> if (!enabled) {
                            appGraph.audioEngine.spatialDspAddon.setBs2b(false)
                            appGraph.audioEngine.spatialDspAddon.setSofaHrtf(false)
                        }
                        AddonRegistry.ID_PEQ, AddonRegistry.ID_AUTOEQ -> if (!enabled) {
                            appGraph.audioEngine.spatialDspAddon.setPeq(false)
                        }
                    }
                },
                onSetBs2b = { enabled, preset ->
                    appGraph.audioEngine.spatialDspAddon.setBs2b(enabled, preset)
                },
                onSetSofaHrtf = { enabled, r, az, el ->
                    appGraph.audioEngine.spatialDspAddon.setSofaHrtf(enabled, r, az, el)
                },
                onSetPeq = { enabled, preamp, bands ->
                    appGraph.audioEngine.spatialDspAddon.setPeq(enabled, preamp, bands)
                },
                onApplyAutoEq = { profile ->
                    appGraph.audioEngine.spatialDspAddon.applyBuiltinAutoEq(profile)
                },
                modifier = contentModifier,
            )

            3 -> SettingsScreen(
                themeVariant = themeVariant,
                exclusiveModeEnabled = exclusiveModeEnabled,
                replayGainMode = replayGainMode,
                crossfadeSeconds = crossfadeSeconds,
                playbackSpeed = playbackSpeed,
                configuredKeys = configuredKeys,
                providerOptIns = providerOptIns,
                onSaveApiKey = { provider, secret, optIn ->
                    if (secret.isNotBlank()) {
                        appGraph.secretStore.saveKey(provider, secret)
                    }
                    appGraph.secretStore.setOptInEnabled(provider, optIn)
                    refreshApiKeyState()
                },
                onClearApiKey = { provider ->
                    appGraph.secretStore.clearKey(provider)
                    appGraph.secretStore.setOptInEnabled(provider, false)
                    refreshApiKeyState()
                },
                onClearAllApiKeys = {
                    appGraph.secretStore.clearAllKeys()
                    refreshApiKeyState()
                },
                onTestApiKey = { provider, draft ->
                    val candidate = draft.trim().ifEmpty { appGraph.secretStore.getKey(provider).orEmpty() }
                    ApiKeyTester.test(provider, candidate)
                },
                localAiConfig = localAiConfig,
                onSaveLocalAiConfig = { updated ->
                    localAiConfig = updated
                    appGraph.localAiConfigStore.save(updated)
                },
                onTestLocalAiConnection = { baseUrl, modelOverride ->
                    LocalAiSmartPlaylistClient.testConnection(baseUrl, modelOverride)
                },
                onSelectTheme = onSelectTheme,
                onToggleExclusiveMode = { enabled ->
                    exclusiveModeEnabled = enabled
                    coroutineScope.launch { appGraph.audioEngine.setExclusiveMode(enabled) }
                },
                onSelectReplayGain = { mode ->
                    replayGainMode = mode
                    appGraph.audioEngine.setReplayGainMode(mode)
                },
                onCrossfadeChange = { sec ->
                    crossfadeSeconds = sec
                    appGraph.audioEngine.setCrossfadeSeconds(sec)
                },
                onPlaybackSpeedChange = { spd ->
                    playbackSpeed = spd
                    appGraph.audioEngine.setPlaybackSpeed(spd)
                },
                autoLaunchWear = autoLaunchWear,
                onToggleAutoLaunchWear = { enabled ->
                    autoLaunchWear = enabled
                    com.vibeplay.app.service.PhoneWearSyncService.setAutoLaunchEnabled(context, enabled)
                },
                onLaunchWearNow = {
                    com.vibeplay.app.service.PhoneWearSyncService.launchWearCompanion(context)
                },
                onOpenWrapped = { showWrapped = true },
                onSeedSampleHistory = {
                    coroutineScope.launch(Dispatchers.IO) {
                        appGraph.wrappedRepository.seedSampleHistoryForExistingTracks()
                        if (showWrapped) {
                            val updated = appGraph.wrappedRepository.generateReport(
                                wrappedTimeframe,
                                wrappedCustomStart,
                                wrappedCustomEnd,
                            )
                            withContext(Dispatchers.Main) {
                                wrappedReport = updated
                            }
                        }
                    }
                },
                onClearPlayHistory = {
                    coroutineScope.launch(Dispatchers.IO) {
                        appGraph.wrappedRepository.clearAllHistory()
                        withContext(Dispatchers.Main) {
                            wrappedReport = WrappedReport(wrappedTimeframe, 0L, 0L)
                        }
                    }
                },
                modifier = contentModifier,
            )
        }
    }

    if (showNowPlaying) {
        NowPlayingScreen(
            track = currentTrack,
            artistName = currentTrack?.let { artistsById[it.artistId]?.name }.orEmpty(),
            albumTitle = currentTrack?.let { albumsById[it.albumId]?.title }.orEmpty(),
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            signalPath = signalPath,
            shuffleEnabled = queueState.shuffleEnabled,
            repeatMode = queueState.repeatMode,
            queueTracks = queueTracks,
            currentQueueIndex = queueState.currentIndex,
            sleepTimerPreset = sleepTimerState.preset,
            lyricsLines = cachedLyricsLines,
            plainLyricsText = if (cachedLyricsLines.isEmpty()) cachedLyricsRaw else null,
            onImportLocalLyrics = {
                val trackId = currentTrack?.id ?: return@NowPlayingScreen
                pendingLyricsImportTrackId = trackId
                lyricsPickerLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
            },
            onFetchLyricsOnline = {
                val target = currentTrack ?: return@NowPlayingScreen
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.status_fetching_lyrics))
                    val res = appGraph.enricher.fetchOnlineLyrics(
                        track = target,
                        artistName = artistsById[target.artistId]?.name.orEmpty(),
                        albumTitle = albumsById[target.albumId]?.title.orEmpty(),
                    )
                    lyricsReloadNonce++
                    snackbarHostState.showSnackbar(res.message)
                }
            },
            onViewMetadata = {
                currentTrack?.let { infoDialogTrack = it }
            },
            onClose = { showNowPlaying = false },
            onTogglePlayPause = {
                if (isPlaying) appGraph.audioEngine.pause() else appGraph.audioEngine.play()
            },
            onPrevious = { coroutineScope.launch { appGraph.playPreviousInQueue() } },
            onNext = { coroutineScope.launch { appGraph.playNextInQueue() } },
            onSeek = { appGraph.audioEngine.seekTo(it) },
            onToggleShuffle = {
                coroutineScope.launch {
                    val enabled = appGraph.queueManager.toggleShuffle()
                    appGraph.audioEngine.setShuffleEnabled(enabled)
                }
            },
            onCycleRepeat = {
                coroutineScope.launch {
                    val next = appGraph.queueManager.cycleRepeatMode()
                    appGraph.audioEngine.setRepeatMode(next)
                }
            },
            onToggleFavorite = { track ->
                coroutineScope.launch(Dispatchers.IO) {
                    libraryDao.setFavorite(track.id, !track.isFavorite)
                }
            },
            onOpenSignalPath = { showSignalPathSheet = true },
            onSelectQueueIndex = { idx ->
                val targetId = queueState.trackIds.getOrNull(idx) ?: return@NowPlayingScreen
                coroutineScope.launch {
                    appGraph.playTrackById(targetId, queueState.trackIds, idx, autoPlay = true)
                }
            },
            onReorderQueue = { fromIdx, toIdx ->
                coroutineScope.launch {
                    appGraph.queueManager.reorder(fromIdx, toIdx)
                }
            },
            onRemoveFromQueue = { idx ->
                coroutineScope.launch {
                    appGraph.queueManager.removeAt(idx)
                }
            },
            onClearQueue = {
                coroutineScope.launch { appGraph.queueManager.clearQueue() }
            },
            onSelectSleepTimer = { appGraph.sleepTimerController.selectPreset(it) },
        )
    }

    if (showSignalPathSheet) {
        SignalPathSheet(
            signalPath = signalPath,
            devices = devices,
            activeDevice = activeDevice,
            exclusiveModeEnabled = exclusiveModeEnabled,
            experimentalDirectUsbfs = experimentalDirectUsbfs,
            onToggleExclusiveMode = { enabled ->
                exclusiveModeEnabled = enabled
                coroutineScope.launch { appGraph.audioEngine.setExclusiveMode(enabled) }
            },
            onToggleExperimentalDirectUsbfs = { enabled ->
                experimentalDirectUsbfs = enabled
                appGraph.audioEngine.setExperimentalDirectUsbfs(enabled)
            },
            onSelectDevice = { id ->
                coroutineScope.launch { appGraph.audioEngine.setOutputDevice(id) }
            },
            onRequestUsbPermission = { id ->
                appGraph.dacMonitor.requestUsbPermission(id)
            },
            onDismiss = { showSignalPathSheet = false },
        )
    }

    if (showWrapped) {
        val wrappedTitle = stringResource(R.string.wrapped_title)
        val shareChooser = stringResource(R.string.wrapped_share_chooser)
        WrappedScreen(
            report = wrappedReport,
            selectedTimeframe = wrappedTimeframe,
            onSelectTimeframe = { tf, start, end ->
                wrappedTimeframe = tf
                wrappedCustomStart = start
                wrappedCustomEnd = end
            },
            onPlayTrackId = { trackId ->
                coroutineScope.launch {
                    appGraph.playTrackById(trackId, listOf(trackId), 0, autoPlay = true)
                    showWrapped = false
                    showNowPlaying = true
                }
            },
            onSaveTopTracksPlaylist = { name ->
                coroutineScope.launch(Dispatchers.IO) {
                    appGraph.wrappedRepository.saveTopTracksAsPlaylist(wrappedReport, name)
                }
            },
            onShareCard = {
                WrappedShareCardRenderer.renderAndShare(
                    context = context,
                    report = wrappedReport,
                    title = wrappedTitle,
                    shareChooserTitle = shareChooser,
                )
            },
            onClose = { showWrapped = false },
        )
    }

    activeActionTrack?.let { actionTrack ->
        TrackActionSheet(
            track = actionTrack,
            artistName = artistsById[actionTrack.artistId]?.name.orEmpty(),
            albumTitle = albumsById[actionTrack.albumId]?.title.orEmpty(),
            onPlayNow = {
                coroutineScope.launch {
                    appGraph.playTrackById(actionTrack.id, listOf(actionTrack.id), 0, autoPlay = true)
                    showNowPlaying = true
                }
            },
            onPlayNext = {
                coroutineScope.launch { appGraph.queueManager.playNext(actionTrack.id) }
            },
            onAddToQueue = {
                coroutineScope.launch { appGraph.queueManager.addToQueue(listOf(actionTrack.id)) }
            },
            onToggleFavorite = {
                coroutineScope.launch(Dispatchers.IO) {
                    libraryDao.setFavorite(actionTrack.id, !actionTrack.isFavorite)
                }
            },
            onGoToAlbum = {
                selectedNav = 0
                detailStack = detailStack + LibraryDetailDestination.Album(actionTrack.albumId)
            },
            onGoToArtist = {
                selectedNav = 0
                detailStack = detailStack + LibraryDetailDestination.Artist(actionTrack.artistId)
            },
            onShowInfo = {
                infoDialogTrack = actionTrack
            },
            onEnrichMetadata = {
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.status_enriching))
                    val res = appGraph.enricher.enrichTrackMetadata(
                        track = actionTrack,
                        artistName = artistsById[actionTrack.artistId]?.name.orEmpty(),
                        album = albumsById[actionTrack.albumId],
                    )
                    snackbarHostState.showSnackbar(res.message)
                }
            },
            onFetchLyricsOnline = {
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.status_fetching_lyrics))
                    val res = appGraph.enricher.fetchOnlineLyrics(
                        track = actionTrack,
                        artistName = artistsById[actionTrack.artistId]?.name.orEmpty(),
                        albumTitle = albumsById[actionTrack.albumId]?.title.orEmpty(),
                    )
                    if (actionTrack.id == currentTrack?.id) {
                        lyricsReloadNonce++
                    }
                    snackbarHostState.showSnackbar(res.message)
                }
            },
            onImportLocalLyrics = {
                pendingLyricsImportTrackId = actionTrack.id
                lyricsPickerLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
            },
            onDismiss = { activeActionTrack = null },
        )
    }

    infoDialogTrack?.let { infoTrack ->
        val album = albumsById[infoTrack.albumId]
        val artistName = artistsById[infoTrack.artistId]?.name.orEmpty()
        val albumArtistName = album?.let { artistsById[it.artistId]?.name }.orEmpty().ifBlank { artistName }
        TrackTechnicalInfoDialog(
            track = infoTrack,
            artistName = artistName,
            albumTitle = album?.title.orEmpty(),
            albumArtistName = albumArtistName,
            onEnrichMetadata = {
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.status_enriching))
                    val res = appGraph.enricher.enrichTrackMetadata(
                        track = infoTrack,
                        artistName = artistName,
                        album = album,
                    )
                    snackbarHostState.showSnackbar(res.message)
                }
            },
            onDismiss = { infoDialogTrack = null },
        )
    }

    activeActionAlbum?.let { actionAlbum ->
        val albumTracks = tracks.filter { it.albumId == actionAlbum.id }.sortedWith(
            compareBy<TrackEntity> { it.discNumber ?: 1 }
                .thenBy { it.trackNumber ?: Int.MAX_VALUE }
                .thenBy { it.title.lowercase() },
        )
        val artistName = artistsById[actionAlbum.artistId]?.name.orEmpty()
        val playAlbum: (Boolean) -> Unit = { shuffle ->
            if (albumTracks.isNotEmpty()) {
                val ordered = if (shuffle) albumTracks.shuffled() else albumTracks
                val ids = ordered.map { it.id }
                coroutineScope.launch {
                    appGraph.queueManager.setQueue(ids, 0)
                    if (shuffle) appGraph.audioEngine.setShuffleEnabled(true)
                    appGraph.playTrackById(ids.first(), ids, 0, autoPlay = true)
                    showNowPlaying = true
                }
            }
        }
        AlbumActionSheet(
            album = actionAlbum,
            artistName = artistName,
            fallbackArtUri = albumTracks.firstOrNull { !it.artUri.isNullOrBlank() }?.artUri,
            onPlayNow = { playAlbum(false) },
            onShuffle = { playAlbum(true) },
            onAddToQueue = {
                if (albumTracks.isNotEmpty()) {
                    coroutineScope.launch { appGraph.queueManager.addToQueue(albumTracks.map { it.id }) }
                }
            },
            onGoToArtist = {
                selectedNav = 0
                detailStack = detailStack + LibraryDetailDestination.Artist(actionAlbum.artistId)
            },
            onViewMetadata = { infoDialogAlbum = actionAlbum },
            onEnrichMetadata = {
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.status_enriching))
                    val res = appGraph.enricher.enrichAlbum(
                        album = actionAlbum,
                        artistName = artistName,
                        tracks = albumTracks,
                    )
                    snackbarHostState.showSnackbar(res.message)
                }
            },
            onDismiss = { activeActionAlbum = null },
        )
    }

    infoDialogAlbum?.let { infoAlbum ->
        val albumTracks = tracks.filter { it.albumId == infoAlbum.id }
        val artistName = artistsById[infoAlbum.artistId]?.name.orEmpty()
        AlbumMetadataDialog(
            album = infoAlbum,
            artistName = artistName,
            albumTracks = albumTracks,
            onEnrichAlbum = {
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.status_enriching))
                    val res = appGraph.enricher.enrichAlbum(
                        album = infoAlbum,
                        artistName = artistName,
                        tracks = albumTracks,
                    )
                    snackbarHostState.showSnackbar(res.message)
                }
            },
            onDismiss = { infoDialogAlbum = null },
        )
    }
}
