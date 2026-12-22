package com.vibeplay.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.vibeplay.app.R
import com.vibeplay.app.ui.theme.LocalAuraColors
import com.vibeplay.app.ui.theme.LocalAuraMono
import com.vibeplay.core.database.entity.TrackEntity
import com.vibeplay.core.model.SmartPlaylistQuery
import kotlinx.coroutines.launch

@Composable
fun SmartPlaylistsScreen(
    allTracks: List<TrackEntity>,
    hasGeminiKey: Boolean,
    geminiOptIn: Boolean,
    onParseNaturalLanguage: (String) -> SmartPlaylistQuery,
    onExecuteQuery: suspend (SmartPlaylistQuery) -> List<String>,
    onPlayTrackIds: (List<String>) -> Unit,
    onSaveSmartPlaylist: (name: String, query: SmartPlaylistQuery, naturalQuery: String?) -> Unit,
    onSaveGeminiConfig: (apiKey: String, optIn: Boolean) -> Unit,
    onClearGeminiKey: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    val scope = rememberCoroutineScope()

    var naturalPrompt by remember { mutableStateOf("") }
    var genreFilter by remember { mutableStateOf("") }
    var keyFilter by remember { mutableStateOf("") }
    var minBpm by remember { mutableFloatStateOf(0f) }
    var maxBpm by remember { mutableFloatStateOf(200f) }
    var minDanceability by remember { mutableFloatStateOf(0f) }
    var minEnergy by remember { mutableFloatStateOf(0f) }
    var minPlayCount by remember { mutableFloatStateOf(0f) }
    var losslessOnly by remember { mutableStateOf(false) }
    var favoritesOnly by remember { mutableStateOf(false) }
    var scaleFilter by remember { mutableStateOf<String?>(null) }

    var matchedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var showGeminiDialog by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }

    val activeQuery = SmartPlaylistQuery(
        genre = genreFilter.trim().ifEmpty { null },
        minBpm = minBpm.takeIf { it > 0f },
        maxBpm = maxBpm.takeIf { it < 200f },
        minDanceability = minDanceability.takeIf { it > 0f },
        minEnergy = minEnergy.takeIf { it > 0f },
        musicalKey = keyFilter.trim().ifEmpty { null },
        musicalScale = scaleFilter,
        minPlayCount = minPlayCount.toInt().takeIf { it > 0 },
        losslessOnly = losslessOnly,
        favoritesOnly = favoritesOnly,
        sortBy = if (minBpm > 0f || maxBpm < 200f) "bpm" else "title",
        ascending = true,
    )

    LaunchedEffect(activeQuery, allTracks.size) {
        matchedIds = onExecuteQuery(activeQuery)
    }

    val tracksById = remember(allTracks) { allTracks.associateBy { it.id } }
    val matchedTracks = matchedIds.mapNotNull { tracksById[it] }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Natural-Language Prompt Bar (Offline SQLite + Optional Keystore Gemini)
        item {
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = colors.signalAmber,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(R.string.smart_nl_heading),
                                style = MaterialTheme.typography.headlineMedium,
                                color = colors.onSurface,
                            )
                        }
                        Icon(
                            imageVector = Icons.Outlined.Key,
                            contentDescription = stringResource(R.string.cd_gemini_key),
                            tint = if (hasGeminiKey && geminiOptIn) colors.phosphorMint else colors.onSurfaceVariant,
                            modifier = Modifier
                                .size(20.dp)
                                .clickable { showGeminiDialog = true },
                        )
                    }

                    OutlinedTextField(
                        value = naturalPrompt,
                        onValueChange = { naturalPrompt = it },
                        placeholder = { Text(stringResource(R.string.smart_nl_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (hasGeminiKey && geminiOptIn) {
                                stringResource(R.string.smart_mode_gemini_ready)
                            } else {
                                stringResource(R.string.smart_mode_offline_local)
                            },
                            style = mono.monoSm,
                            color = if (hasGeminiKey && geminiOptIn) colors.phosphorMint else colors.onSurfaceVariant,
                        )
                        Button(
                            onClick = {
                                val parsed = onParseNaturalLanguage(naturalPrompt)
                                minBpm = parsed.minBpm ?: 0f
                                maxBpm = parsed.maxBpm ?: 200f
                                scaleFilter = parsed.musicalScale
                                losslessOnly = parsed.losslessOnly
                                favoritesOnly = parsed.favoritesOnly
                                scope.launch {
                                    matchedIds = onExecuteQuery(parsed)
                                }
                            },
                            shape = RoundedCornerShape(4.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.signalAmber,
                                contentColor = colors.onControlActive,
                            ),
                        ) {
                            Text(stringResource(R.string.action_parse_rules))
                        }
                    }
                }
            }
        }

        // Offline Acoustic Rule Builder
        item {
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
                        text = stringResource(R.string.smart_rules_heading),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.onSurface,
                    )

                    RuleSlider(
                        label = stringResource(R.string.smart_min_bpm_format, minBpm.toInt()),
                        value = minBpm,
                        range = 0f..200f,
                        onValueChange = { minBpm = it },
                    )
                    RuleSlider(
                        label = stringResource(R.string.smart_max_bpm_format, maxBpm.toInt()),
                        value = maxBpm,
                        range = 40f..200f,
                        onValueChange = { maxBpm = it },
                    )
                    RuleSlider(
                        label = stringResource(R.string.smart_min_danceability_format, minDanceability),
                        value = minDanceability,
                        range = 0f..1f,
                        onValueChange = { minDanceability = it },
                    )
                    RuleSlider(
                        label = stringResource(R.string.smart_min_energy_format, minEnergy),
                        value = minEnergy,
                        range = 0f..1f,
                        onValueChange = { minEnergy = it },
                    )
                    RuleSlider(
                        label = stringResource(R.string.smart_min_play_count_format, minPlayCount.toInt()),
                        value = minPlayCount,
                        range = 0f..50f,
                        onValueChange = { minPlayCount = it },
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = genreFilter,
                            onValueChange = { genreFilter = it },
                            label = { Text(stringResource(R.string.smart_genre_label)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = keyFilter,
                            onValueChange = { keyFilter = it },
                            label = { Text(stringResource(R.string.smart_key_label)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(null to R.string.smart_scale_any, "minor" to R.string.smart_scale_minor, "major" to R.string.smart_scale_major).forEach { (value, labelRes) ->
                            val selected = scaleFilter == value
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = if (selected) colors.controlActive else colors.surfaceRecessed,
                                border = BorderStroke(1.dp, if (selected) colors.controlActive else colors.divider),
                                modifier = Modifier.clickable { scaleFilter = value },
                            ) {
                                Text(
                                    text = stringResource(labelRes),
                                    style = mono.monoSm,
                                    color = if (selected) colors.onControlActive else colors.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }

                    HorizontalDivider(thickness = 1.dp, color = colors.divider)

                    ToggleRuleRow(
                        label = stringResource(R.string.smart_lossless_only),
                        checked = losslessOnly,
                        onCheckedChange = { losslessOnly = it },
                    )
                    ToggleRuleRow(
                        label = stringResource(R.string.smart_favorites_only),
                        checked = favoritesOnly,
                        onCheckedChange = { favoritesOnly = it },
                    )
                }
            }
        }

        // Action Bar & Live Match Count
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.smart_matches_count, matchedIds.size),
                    style = mono.monoMd,
                    color = colors.phosphorMint,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showSaveDialog = true },
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_save))
                    }
                    Button(
                        onClick = { if (matchedIds.isNotEmpty()) onPlayTrackIds(matchedIds) },
                        enabled = matchedIds.isNotEmpty(),
                        shape = RoundedCornerShape(4.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.signalAmber,
                            contentColor = colors.onControlActive,
                        ),
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_play_all))
                    }
                }
            }
        }

        items(matchedTracks.take(25), key = { it.id }) { track ->
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = colors.surfaceRecessed,
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPlayTrackIds(matchedIds) },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = track.bpm?.let { stringResource(R.string.smart_track_bpm_format, it.toInt()) }
                            ?: (track.codec ?: stringResource(R.string.track_unknown_codec)),
                        style = mono.monoSm,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (showSaveDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = colors.surfaceElevated,
            title = { Text(stringResource(R.string.smart_save_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.smart_save_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = name.trim()
                        if (trimmed.isNotEmpty()) {
                            onSaveSmartPlaylist(trimmed, activeQuery, naturalPrompt.trim().ifEmpty { null })
                            showSaveDialog = false
                        }
                    },
                ) {
                    Text(stringResource(R.string.action_save), color = colors.signalAmber)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showGeminiDialog) {
        var keyDraft by remember { mutableStateOf("") }
        var optInDraft by remember { mutableStateOf(geminiOptIn) }
        AlertDialog(
            onDismissRequest = { showGeminiDialog = false },
            containerColor = colors.surfaceElevated,
            title = { Text(stringResource(R.string.gemini_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.gemini_dialog_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        label = {
                            Text(
                                if (hasGeminiKey) {
                                    stringResource(R.string.gemini_key_stored_hint)
                                } else {
                                    stringResource(R.string.gemini_key_label)
                                },
                            )
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ToggleRuleRow(
                        label = stringResource(R.string.gemini_opt_in_label),
                        checked = optInDraft,
                        onCheckedChange = { optInDraft = it },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSaveGeminiConfig(keyDraft, optInDraft)
                        showGeminiDialog = false
                    },
                ) {
                    Text(stringResource(R.string.action_save), color = colors.signalAmber)
                }
            },
            dismissButton = {
                Row {
                    if (hasGeminiKey) {
                        TextButton(
                            onClick = {
                                onClearGeminiKey()
                                showGeminiDialog = false
                            },
                        ) {
                            Text(stringResource(R.string.action_clear_key), color = colors.error)
                        }
                    }
                    TextButton(onClick = { showGeminiDialog = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            },
        )
    }
}

@Composable
private fun RuleSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    Column {
        Text(text = label, style = mono.monoSm, color = colors.onSurfaceVariant)
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = colors.signalAmber,
                activeTrackColor = colors.signalAmber,
                inactiveTrackColor = colors.divider,
            ),
        )
    }
}

@Composable
private fun ToggleRuleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = LocalAuraColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onControlActive,
                checkedTrackColor = colors.phosphorMint,
            ),
        )
    }
}
