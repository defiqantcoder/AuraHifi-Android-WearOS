package com.vibeplay.app.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibeplay.app.R
import com.vibeplay.app.ui.theme.LocalAuraColors
import com.vibeplay.app.ui.theme.LocalAuraMono
import com.vibeplay.core.database.WrappedReport
import com.vibeplay.core.database.WrappedTimeframe
import com.vibeplay.core.database.WrappedTopItem
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun WrappedScreen(
    report: WrappedReport,
    selectedTimeframe: WrappedTimeframe,
    onSelectTimeframe: (WrappedTimeframe, Long?, Long?) -> Unit,
    onPlayTrackId: (String) -> Unit,
    onSaveTopTracksPlaylist: (String) -> Unit,
    onShareCard: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current

    var showCustomDialog by remember { mutableStateOf(false) }

    Surface(
        color = colors.surfaceCanvas,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.wrapped_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.wrapped_subtitle),
                        style = mono.monoSm,
                        color = colors.signalAmber,
                    )
                }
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
                        contentDescription = stringResource(R.string.action_close),
                        tint = colors.onSurface,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = colors.divider)

            // Timeframe Selector
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(WrappedTimeframe.entries) { tf ->
                    val active = tf == selectedTimeframe
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = if (active) colors.controlActive else colors.surfaceElevated,
                        border = BorderStroke(1.dp, if (active) colors.controlActive else colors.divider),
                        modifier = Modifier.clickable {
                            if (tf == WrappedTimeframe.CUSTOM) {
                                showCustomDialog = true
                            } else {
                                onSelectTimeframe(tf, null, null)
                            }
                        },
                    ) {
                        Text(
                            text = timeframeLabel(tf),
                            style = mono.monoSm,
                            color = if (active) colors.onControlActive else colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = colors.divider)

            if (report.totalPlays == 0) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = colors.surfaceElevated,
                        border = BorderStroke(1.dp, colors.divider),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.wrapped_empty_title),
                                style = MaterialTheme.typography.headlineMedium,
                                color = colors.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.wrapped_empty_desc),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // One-Tap Actions
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val defaultName = stringResource(R.string.wrapped_playlist_default_name, timeframeLabel(selectedTimeframe))
                            Button(
                                onClick = { onSaveTopTracksPlaylist(defaultName) },
                                shape = RoundedCornerShape(4.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.signalAmber,
                                    contentColor = colors.onControlActive,
                                ),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.wrapped_action_save_playlist),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            OutlinedButton(
                                onClick = onShareCard,
                                shape = RoundedCornerShape(4.dp),
                            ) {
                                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.wrapped_action_share))
                            }
                        }
                    }

                    // Overview Card
                    item {
                        WrappedCard(title = stringResource(R.string.wrapped_card_overview)) {
                            val totalMin = report.totalDurationMs / 60_000L
                            val hours = totalMin / 60L
                            val mins = totalMin % 60L
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                StatBlock(
                                    label = stringResource(R.string.wrapped_stat_time),
                                    value = stringResource(R.string.wrapped_time_format, hours, mins),
                                    highlightMint = false,
                                )
                                StatBlock(
                                    label = stringResource(R.string.wrapped_stat_plays),
                                    value = report.totalPlays.toString(),
                                    highlightMint = true,
                                )
                                StatBlock(
                                    label = stringResource(R.string.wrapped_stat_streak),
                                    value = stringResource(R.string.wrapped_streak_format, report.longestStreakDays),
                                    highlightMint = false,
                                )
                            }
                            HorizontalDivider(thickness = 1.dp, color = colors.divider)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                StatBlock(
                                    label = stringResource(R.string.wrapped_stat_artists),
                                    value = report.uniqueArtists.toString(),
                                    highlightMint = false,
                                )
                                StatBlock(
                                    label = stringResource(R.string.wrapped_stat_albums),
                                    value = report.uniqueAlbums.toString(),
                                    highlightMint = false,
                                )
                            }
                        }
                    }

                    // Audiophile Telemetry Card
                    item {
                        WrappedCard(title = stringResource(R.string.wrapped_card_telemetry)) {
                            PercentBarRow(
                                label = stringResource(R.string.wrapped_metric_lossless),
                                percent = report.losslessPercent,
                                useMint = true,
                            )
                            PercentBarRow(
                                label = stringResource(R.string.wrapped_metric_hires),
                                percent = report.hiResPercent,
                                useMint = true,
                            )
                            PercentBarRow(
                                label = stringResource(R.string.wrapped_metric_bit_perfect),
                                percent = report.bitPerfectPercent,
                                useMint = true,
                            )
                            PercentBarRow(
                                label = stringResource(R.string.wrapped_metric_dsp_resampled),
                                percent = report.dspOrResampledPercent,
                                useMint = false,
                            )

                            if (report.hardwareBreakdown.isNotEmpty()) {
                                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                                Text(
                                    text = stringResource(R.string.wrapped_hardware_heading),
                                    style = mono.monoSm,
                                    color = colors.onSurfaceVariant,
                                )
                                report.hardwareBreakdown.forEach { slice ->
                                    PercentBarRow(
                                        label = slice.deviceName,
                                        percent = slice.percentage,
                                        useMint = false,
                                    )
                                }
                            }
                        }
                    }

                    // Acoustic Profile Card (Avg BPM, Top Key, Canvas Histograms)
                    item {
                        WrappedCard(title = stringResource(R.string.wrapped_card_acoustic)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                StatBlock(
                                    label = stringResource(R.string.wrapped_stat_avg_bpm),
                                    value = report.averageBpm?.let {
                                        stringResource(R.string.wrapped_bpm_value, it.toInt())
                                    } ?: stringResource(R.string.diag_not_applicable),
                                    highlightMint = false,
                                )
                                StatBlock(
                                    label = stringResource(R.string.wrapped_stat_top_key),
                                    value = report.topMusicalKey ?: stringResource(R.string.diag_not_applicable),
                                    highlightMint = true,
                                )
                            }
                            HorizontalDivider(thickness = 1.dp, color = colors.divider)
                            Text(
                                text = stringResource(R.string.wrapped_peak_hours_label),
                                style = mono.monoSm,
                                color = colors.onSurfaceVariant,
                            )
                            MiniHistogramChart(
                                values = report.playsByHour,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(72.dp),
                            )
                            Text(
                                text = stringResource(R.string.wrapped_peak_days_label),
                                style = mono.monoSm,
                                color = colors.onSurfaceVariant,
                            )
                            MiniHistogramChart(
                                values = report.playsByDayOfWeek,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp),
                            )
                        }
                    }

                    // Top 5 Artists
                    if (report.topArtists.isNotEmpty()) {
                        item {
                            WrappedTopListCard(
                                title = stringResource(R.string.wrapped_card_top_artists),
                                items = report.topArtists,
                                onItemClick = null,
                            )
                        }
                    }

                    // Top 5 Albums
                    if (report.topAlbums.isNotEmpty()) {
                        item {
                            WrappedTopListCard(
                                title = stringResource(R.string.wrapped_card_top_albums),
                                items = report.topAlbums,
                                onItemClick = null,
                            )
                        }
                    }

                    // Top 10 Tracks (tap-to-play)
                    if (report.topTracks.isNotEmpty()) {
                        item {
                            WrappedTopListCard(
                                title = stringResource(R.string.wrapped_card_top_tracks),
                                items = report.topTracks,
                                onItemClick = { item -> onPlayTrackId(item.id) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCustomDialog) {
        var startDraft by remember { mutableStateOf(LocalDate.now().minusDays(30).toString()) }
        var endDraft by remember { mutableStateOf(LocalDate.now().toString()) }
        AlertDialog(
            onDismissRequest = { showCustomDialog = false },
            containerColor = colors.surfaceElevated,
            title = { Text(stringResource(R.string.wrapped_custom_range_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = startDraft,
                        onValueChange = { startDraft = it },
                        label = { Text(stringResource(R.string.wrapped_custom_start_label)) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = endDraft,
                        onValueChange = { endDraft = it },
                        label = { Text(stringResource(R.string.wrapped_custom_end_label)) },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val zone = ZoneId.systemDefault()
                        val startMs = runCatching {
                            LocalDate.parse(startDraft.trim()).atStartOfDay(zone).toInstant().toEpochMilli()
                        }.getOrNull()
                        val endMs = runCatching {
                            LocalDate.parse(endDraft.trim()).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                        }.getOrNull()
                        if (startMs != null && endMs != null && endMs >= startMs) {
                            onSelectTimeframe(WrappedTimeframe.CUSTOM, startMs, endMs)
                            showCustomDialog = false
                        }
                    },
                ) {
                    Text(stringResource(R.string.action_enable), color = colors.signalAmber)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun WrappedCard(
    title: String,
    content: @Composable () -> Unit,
) {
    val colors = LocalAuraColors.current
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
            )
            content()
        }
    }
}

@Composable
private fun StatBlock(
    label: String,
    value: String,
    highlightMint: Boolean,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = mono.monoSm,
            color = colors.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.headlineLarge,
            color = if (highlightMint) colors.phosphorMint else colors.signalAmber,
        )
    }
}

@Composable
private fun PercentBarRow(
    label: String,
    percent: Float,
    useMint: Boolean,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    val clamped = percent.coerceIn(0f, 100f)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.wrapped_percent_format, clamped),
                style = mono.monoSm,
                color = if (useMint) colors.phosphorMint else colors.signalAmber,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(colors.surfaceRecessed),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped / 100f)
                    .height(6.dp)
                    .background(if (useMint) colors.phosphorMint else colors.signalAmber),
            )
        }
    }
}

@Composable
private fun MiniHistogramChart(
    values: List<Int>,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAuraColors.current
    val maxVal = (values.maxOrNull() ?: 1).coerceAtLeast(1)
    Canvas(modifier = modifier) {
        if (values.isEmpty()) return@Canvas
        val count = values.size
        val gap = 4f
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        values.forEachIndexed { idx, v ->
            val ratio = v.toFloat() / maxVal.toFloat()
            val barH = (size.height * ratio).coerceAtLeast(if (v > 0) 4f else 2f)
            val x = idx * (barWidth + gap)
            drawRect(
                color = if (v == maxVal && v > 0) colors.signalAmber else colors.phosphorMint.copy(alpha = 0.7f),
                topLeft = Offset(x, size.height - barH),
                size = Size(barWidth, barH),
            )
        }
    }
}

@Composable
private fun WrappedTopListCard(
    title: String,
    items: List<WrappedTopItem>,
    onItemClick: ((WrappedTopItem) -> Unit)?,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    WrappedCard(title = title) {
        items.forEachIndexed { idx, item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (onItemClick != null) Modifier.clickable { onItemClick(item) } else Modifier,
                    )
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${idx + 1}",
                    style = mono.monoMd,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.width(28.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.subtitle.isNotBlank()) {
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.wrapped_play_count_format, item.playCount),
                    style = mono.monoSm,
                    color = colors.signalAmber,
                )
            }
            if (idx < items.lastIndex) {
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
            }
        }
    }
}

@Composable
private fun timeframeLabel(tf: WrappedTimeframe): String = when (tf) {
    WrappedTimeframe.LAST_7_DAYS -> stringResource(R.string.wrapped_tf_7d)
    WrappedTimeframe.LAST_30_DAYS -> stringResource(R.string.wrapped_tf_30d)
    WrappedTimeframe.THIS_YEAR -> stringResource(R.string.wrapped_tf_year)
    WrappedTimeframe.ALL_TIME -> stringResource(R.string.wrapped_tf_all)
    WrappedTimeframe.CUSTOM -> stringResource(R.string.wrapped_tf_custom)
}
