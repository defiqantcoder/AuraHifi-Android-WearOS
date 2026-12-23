package com.vibeplay.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lyrics
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibeplay.app.R
import com.vibeplay.app.data.LrcLine
import com.vibeplay.app.data.LrcLyricsParser
import com.vibeplay.app.ui.theme.LocalAuraColors
import com.vibeplay.app.ui.theme.LocalAuraMono
import com.vibeplay.core.audio.OutputTransportMode
import com.vibeplay.core.audio.SignalPath
import com.vibeplay.core.audio.SleepTimerPreset
import com.vibeplay.core.database.entity.TrackEntity
import com.vibeplay.core.model.RepeatMode
import kotlin.math.abs
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    track: TrackEntity?,
    artistName: String,
    albumTitle: String,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    signalPath: SignalPath?,
    shuffleEnabled: Boolean,
    repeatMode: RepeatMode,
    queueTracks: List<TrackEntity>,
    currentQueueIndex: Int,
    sleepTimerPreset: SleepTimerPreset,
    lyricsLines: List<LrcLine>,
    plainLyricsText: String? = null,
    onImportLocalLyrics: () -> Unit = {},
    onFetchLyricsOnline: () -> Unit = {},
    onViewMetadata: (() -> Unit)? = null,
    onClose: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onOpenSignalPath: () -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onReorderQueue: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    onRemoveFromQueue: (index: Int) -> Unit = {},
    onClearQueue: () -> Unit,
    onSelectSleepTimer: (SleepTimerPreset) -> Unit,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current

    var showLyrics by remember { mutableStateOf(false) }
    var showVisualizer by remember { mutableStateOf(true) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showSleepSheet by remember { mutableStateOf(false) }

    val safeDuration = durationMs.coerceAtLeast(1L)
    val progress = (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val formatBadge = track?.let {
        stringResource(
            R.string.now_playing_format_badge,
            it.codec ?: stringResource(R.string.track_unknown_codec),
            it.bitDepth ?: 16,
            (it.sampleRateHz ?: 44_100) / 1000,
        )
    } ?: stringResource(R.string.telemetry_signal_path_idle)

    val badgeColor = when (signalPath?.transportMode) {
        OutputTransportMode.DIRECT_USB_BIT_PERFECT,
        OutputTransportMode.ANDROID14_BIT_PERFECT,
        -> colors.phosphorMint
        OutputTransportMode.DSP_PROCESSED -> colors.signalAmber
        else -> colors.onSurfaceVariant
    }

    Surface(
        color = colors.surfaceCanvas,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.divider, RoundedCornerShape(4.dp))
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.cd_close_now_playing),
                        tint = colors.onSurface,
                        modifier = Modifier.size(18.dp),
                    )
                }

                // Tappable Signal Path Badge
                Surface(
                    shape = CircleShape,
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.divider),
                    modifier = Modifier.clickable(onClick = onOpenSignalPath),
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
                                .background(badgeColor),
                        )
                        Text(
                            text = formatBadge,
                            style = mono.monoSm,
                            color = colors.onSurface,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (showVisualizer) colors.surfaceActive else colors.surfaceElevated)
                        .border(1.dp, colors.divider, RoundedCornerShape(4.dp))
                        .clickable { showVisualizer = !showVisualizer },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.GraphicEq,
                        contentDescription = stringResource(R.string.cd_toggle_visualizer),
                        tint = if (showVisualizer) colors.signalAmber else colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Centerpiece: Framed Album Sleeve OR Synced .lrc Lyrics
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = colors.surfaceRecessed,
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 16.dp),
            ) {
                if (showLyrics) {
                    val activeIdx = LrcLyricsParser.activeLineIndex(lyricsLines, positionMs)
                    if (lyricsLines.isEmpty() && plainLyricsText.isNullOrBlank()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                        ) {
                            Text(
                                text = stringResource(R.string.lyrics_empty_message),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = onImportLocalLyrics,
                                    shape = RoundedCornerShape(4.dp),
                                ) {
                                    Text(stringResource(R.string.action_import_lrc))
                                }
                                OutlinedButton(
                                    onClick = onFetchLyricsOnline,
                                    shape = RoundedCornerShape(4.dp),
                                ) {
                                    Text(stringResource(R.string.action_fetch_lyrics_online))
                                }
                            }
                        }
                    } else if (lyricsLines.isEmpty() && !plainLyricsText.isNullOrBlank()) {
                        val plainLines = remember(plainLyricsText) { plainLyricsText.lines() }
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            itemsIndexed(plainLines) { _, line ->
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurface,
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(lyricsLines) { idx, line ->
                                val isCurrent = idx == activeIdx
                                Text(
                                    text = line.text,
                                    style = if (isCurrent) {
                                        MaterialTheme.typography.headlineLarge
                                    } else {
                                        MaterialTheme.typography.bodyMedium
                                    },
                                    color = if (isCurrent) colors.signalAmber else colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        ArtworkThumbnail(
                            artUri = track?.artUri,
                            size = 280.dp,
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f),
                            fallbackTrackUri = track?.uri,
                        )

                        if (showVisualizer) {
                            Spacer(modifier = Modifier.height(14.dp))
                            val barColor = if (signalPath?.isBitPerfect == true) {
                                colors.phosphorMint
                            } else {
                                colors.signalAmber
                            }
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(28.dp),
                            ) {
                                val bars = 48
                                val step = size.width / bars
                                val centerY = size.height / 2f
                                val phase = (positionMs / 180f)
                                for (i in 0 until bars) {
                                    val amp = if (isPlaying) {
                                        0.15f + 0.8f * abs(sin(phase + i * 0.43f).toFloat()) *
                                            abs(sin(i * 0.19f + 0.6f).toFloat())
                                    } else {
                                        0.08f
                                    }
                                    val halfH = (size.height * 0.45f) * amp
                                    val x = i * step + step * 0.5f
                                    drawLine(
                                        color = barColor,
                                        start = Offset(x, centerY - halfH),
                                        end = Offset(x, centerY + halfH),
                                        strokeWidth = 2f,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Track Metadata & Favorite
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track?.title ?: stringResource(R.string.now_playing_no_track),
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (albumTitle.isNotBlank()) "$artistName · $albumTitle" else artistName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (track != null) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { onToggleFavorite(track) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (track.isFavorite) {
                                Icons.Outlined.Favorite
                            } else {
                                Icons.Outlined.FavoriteBorder
                            },
                            contentDescription = stringResource(R.string.cd_toggle_favorite),
                            tint = if (track.isFavorite) colors.signalAmber else colors.onSurfaceVariant,
                        )
                    }
                }
            }

            // Scrubber + Tabular Monospace Timestamps
            Column(modifier = Modifier.fillMaxWidth()) {
                Slider(
                    value = progress,
                    onValueChange = { frac -> onSeek((frac * safeDuration).toLong()) },
                    colors = SliderDefaults.colors(
                        thumbColor = colors.signalAmber,
                        activeTrackColor = colors.signalAmber,
                        inactiveTrackColor = colors.divider,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = formatMs(positionMs),
                        style = mono.monoSm,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        text = formatMs(durationMs),
                        style = mono.monoSm,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            // Transport Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Shuffle,
                    contentDescription = stringResource(R.string.cd_toggle_shuffle),
                    tint = if (shuffleEnabled) colors.signalAmber else colors.onSurfaceVariant,
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(onClick = onToggleShuffle),
                )
                Icon(
                    imageVector = Icons.Outlined.SkipPrevious,
                    contentDescription = stringResource(R.string.cd_previous_track),
                    tint = colors.onSurface,
                    modifier = Modifier
                        .size(34.dp)
                        .clickable(onClick = onPrevious),
                )
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(CircleShape)
                        .background(colors.signalAmber)
                        .clickable(onClick = onTogglePlayPause),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = stringResource(R.string.cd_play_pause),
                        tint = colors.onControlActive,
                        modifier = Modifier.size(32.dp),
                    )
                }
                Icon(
                    imageVector = Icons.Outlined.SkipNext,
                    contentDescription = stringResource(R.string.cd_next_track),
                    tint = colors.onSurface,
                    modifier = Modifier
                        .size(34.dp)
                        .clickable(onClick = onNext),
                )
                Icon(
                    imageVector = if (repeatMode == RepeatMode.ONE) {
                        Icons.Outlined.RepeatOne
                    } else {
                        Icons.Outlined.Repeat
                    },
                    contentDescription = stringResource(R.string.cd_cycle_repeat),
                    tint = if (repeatMode == RepeatMode.OFF) colors.onSurfaceVariant else colors.signalAmber,
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(onClick = onCycleRepeat),
                )
            }

            // Secondary Instrument Utility Row
            HorizontalDivider(thickness = 1.dp, color = colors.divider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                UtilityAction(
                    icon = Icons.Outlined.Lyrics,
                    label = stringResource(R.string.action_lyrics),
                    active = showLyrics,
                    onClick = { showLyrics = !showLyrics },
                )
                UtilityAction(
                    icon = Icons.AutoMirrored.Outlined.QueueMusic,
                    label = stringResource(R.string.action_queue),
                    active = showQueueSheet,
                    onClick = { showQueueSheet = true },
                )
                UtilityAction(
                    icon = Icons.Outlined.Timer,
                    label = if (sleepTimerPreset == SleepTimerPreset.OFF) {
                        stringResource(R.string.action_sleep_timer)
                    } else {
                        sleepTimerLabel(sleepTimerPreset)
                    },
                    active = sleepTimerPreset != SleepTimerPreset.OFF,
                    onClick = { showSleepSheet = true },
                )
                if (onViewMetadata != null && track != null) {
                    UtilityAction(
                        icon = Icons.Outlined.Info,
                        label = stringResource(R.string.action_metadata_short),
                        active = false,
                        onClick = onViewMetadata,
                    )
                }
            }
        }
    }

    if (showQueueSheet) {
        ModalBottomSheet(
            onDismissRequest = { showQueueSheet = false },
            containerColor = colors.surfaceElevated,
            shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.queue_title, queueTracks.size),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.onSurface,
                    )
                    TextButton(onClick = onClearQueue) {
                        Text(
                            text = stringResource(R.string.action_clear_queue),
                            color = colors.signalAmber,
                        )
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                if (queueTracks.isEmpty()) {
                    Text(
                        text = stringResource(R.string.queue_empty_message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                } else {
                    val density = LocalDensity.current
                    val rowHeightPx = with(density) { 48.dp.toPx() }
                    val latestCount by rememberUpdatedState(queueTracks.size)
                    val queueKeys = remember(queueTracks) {
                        val seen = HashMap<String, Int>(queueTracks.size)
                        queueTracks.map { t ->
                            val occurrence = seen[t.id] ?: 0
                            seen[t.id] = occurrence + 1
                            "${t.id}#$occurrence"
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.height(300.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(queueTracks, key = { idx, _ -> queueKeys[idx] }) { idx, qTrack ->
                            val itemKey = queueKeys[idx]
                            val isCurrent = idx == currentQueueIndex
                            var dragDelta by remember { mutableFloatStateOf(0f) }
                            val currentIdx by rememberUpdatedState(idx)
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = if (isCurrent) colors.surfaceActive else colors.surfaceRecessed,
                                border = BorderStroke(
                                    1.dp,
                                    if (isCurrent) colors.signalAmber else colors.divider,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectQueueIndex(currentIdx) },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DragHandle,
                                        contentDescription = stringResource(R.string.cd_drag_reorder),
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .pointerInput(itemKey) {
                                                detectVerticalDragGestures(
                                                    onDragStart = { dragDelta = 0f },
                                                    onDragEnd = { dragDelta = 0f },
                                                    onDragCancel = { dragDelta = 0f },
                                                    onVerticalDrag = { change, dragAmount ->
                                                        change.consume()
                                                        dragDelta += dragAmount
                                                        val steps = (dragDelta / rowHeightPx).toInt()
                                                        if (steps != 0) {
                                                            val target = (currentIdx + steps).coerceIn(0, (latestCount - 1).coerceAtLeast(0))
                                                            if (target != currentIdx) {
                                                                onReorderQueue(currentIdx, target)
                                                            }
                                                            dragDelta -= steps * rowHeightPx
                                                        }
                                                    },
                                                )
                                            },
                                    )
                                    Text(
                                        text = qTrack.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (isCurrent) colors.signalAmber else colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = formatMs(qTrack.durationMs),
                                        style = mono.monoSm,
                                        color = colors.onSurfaceVariant,
                                    )
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = stringResource(R.string.cd_remove_item),
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clickable { onRemoveFromQueue(currentIdx) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSleepSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSleepSheet = false },
            containerColor = colors.surfaceElevated,
            shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.sleep_timer_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.onSurface,
                )
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                SleepTimerPreset.entries.forEach { preset ->
                    val selected = preset == sleepTimerPreset
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = if (selected) colors.surfaceActive else colors.surfaceRecessed,
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.signalAmber else colors.divider,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectSleepTimer(preset)
                                showSleepSheet = false
                            },
                    ) {
                        Text(
                            text = sleepTimerLabel(preset),
                            style = MaterialTheme.typography.titleMedium,
                            color = if (selected) colors.signalAmber else colors.onSurface,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UtilityAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalAuraColors.current
    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) colors.signalAmber else colors.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) colors.signalAmber else colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun sleepTimerLabel(preset: SleepTimerPreset): String = when (preset) {
    SleepTimerPreset.OFF -> stringResource(R.string.sleep_off)
    SleepTimerPreset.MINUTES_15 -> stringResource(R.string.sleep_15m)
    SleepTimerPreset.MINUTES_30 -> stringResource(R.string.sleep_30m)
    SleepTimerPreset.HOUR_1 -> stringResource(R.string.sleep_1h)
    SleepTimerPreset.END_OF_TRACK -> stringResource(R.string.sleep_end_of_track)
}

fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%d:%02d".format(min, sec)
}
