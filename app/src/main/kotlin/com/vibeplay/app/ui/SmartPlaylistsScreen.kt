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
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import com.vibeplay.app.data.ApiKeyTestResult
import com.vibeplay.app.data.LocalAiConfig
import com.vibeplay.app.data.SmartPlaylistParserMode
import com.vibeplay.app.ui.theme.LocalAuraColors
import com.vibeplay.app.ui.theme.LocalAuraMono
import com.vibeplay.core.database.entity.PlaylistEntity
import com.vibeplay.core.database.entity.TrackEntity
import com.vibeplay.core.model.SmartPlaylistQuery
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SmartPlaylistsScreen(
    allTracks: List<TrackEntity>,
    savedSmartPlaylists: List<PlaylistEntity>,
    hasGeminiKey: Boolean,
    geminiOptIn: Boolean,
    localAiConfig: LocalAiConfig = LocalAiConfig(),
    onSelectParserMode: (SmartPlaylistParserMode) -> Unit = {},
    onParseNaturalLanguage: suspend (String) -> Pair<SmartPlaylistQuery, String?>,
    onExecuteQuery: suspend (SmartPlaylistQuery) -> List<String>,
    onPlayTrackIds: (List<String>) -> Unit,
    onOpenSavedPlaylist: (PlaylistEntity) -> Unit,
    onSaveSmartPlaylist: (name: String, query: SmartPlaylistQuery, naturalQuery: String?) -> Unit,
    onSaveGeminiConfig: (apiKey: String, optIn: Boolean) -> Unit,
    onTestGeminiKey: suspend (apiKeyDraft: String) -> ApiKeyTestResult,
    onClearGeminiKey: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    val scope = rememberCoroutineScope()

    var naturalPrompt by remember { mutableStateOf("") }
    var parseStatus by remember { mutableStateOf<String?>(null) }
    var isParsing by remember { mutableStateOf(false) }

    var artistFilter by remember { mutableStateOf("") }
    var albumFilter by remember { mutableStateOf("") }
    var genreFilter by remember { mutableStateOf("") }
    var keyFilter by remember { mutableStateOf("") }
    var camelotFilter by remember { mutableStateOf("") }
    var minBpm by remember { mutableFloatStateOf(0f) }
    var maxBpm by remember { mutableFloatStateOf(200f) }
    var minDanceability by remember { mutableFloatStateOf(0f) }
    var minEnergy by remember { mutableFloatStateOf(0f) }
    var minPlayCount by remember { mutableFloatStateOf(0f) }
    var losslessOnly by remember { mutableStateOf(false) }
    var favoritesOnly by remember { mutableStateOf(false) }
    var scaleFilter by remember { mutableStateOf<String?>(null) }
    var sortBy by remember { mutableStateOf("title") }
    var ascending by remember { mutableStateOf(true) }

    var matchedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var showGeminiDialog by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }

    val activeQuery = SmartPlaylistQuery(
        artist = artistFilter.trim().ifEmpty { null },
        album = albumFilter.trim().ifEmpty { null },
        genre = genreFilter.trim().ifEmpty { null },
        minBpm = minBpm.takeIf { it > 0f },
        maxBpm = maxBpm.takeIf { it < 200f },
        minDanceability = minDanceability.takeIf { it > 0f },
        minEnergy = minEnergy.takeIf { it > 0f },
        musicalKey = keyFilter.trim().ifEmpty { null },
        musicalScale = scaleFilter,
        camelotKey = camelotFilter.trim().ifEmpty { null },
        minPlayCount = minPlayCount.toInt().takeIf { it > 0 },
        losslessOnly = losslessOnly,
        favoritesOnly = favoritesOnly,
        sortBy = sortBy,
        ascending = ascending,
    )

    var hasExecutedInitialQuery by remember { mutableStateOf(false) }
    LaunchedEffect(activeQuery, allTracks.size) {
        if (hasExecutedInitialQuery) {
            delay(180L)
        }
        matchedIds = onExecuteQuery(activeQuery)
        hasExecutedInitialQuery = true
    }

    val tracksById = remember(allTracks) { allTracks.associateBy { it.id } }
    val matchedTracks = matchedIds.mapNotNull { tracksById[it] }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Natural-Language Prompt Bar (Offline SQLite + Opt-In Keystore Gemini)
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
                                .size(22.dp)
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

                    // 3-Mode Parser Selector: Offline SQLite / Local AI (PocketPal) / Gemini Cloud
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            SmartPlaylistParserMode.OFFLINE_SQLITE to R.string.smart_parser_offline,
                            SmartPlaylistParserMode.LOCAL_AI to R.string.smart_parser_local_ai,
                            SmartPlaylistParserMode.GEMINI_CLOUD to R.string.smart_parser_gemini,
                        ).forEach { (mode, labelRes) ->
                            val selected = localAiConfig.parserMode == mode
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = if (selected) colors.controlActive else colors.surfaceRecessed,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) colors.controlActive else colors.divider,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onSelectParserMode(mode) },
                            ) {
                                Text(
                                    text = stringResource(labelRes),
                                    style = mono.monoSm,
                                    color = if (selected) colors.onControlActive else colors.onSurfaceVariant,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when (localAiConfig.parserMode) {
                                SmartPlaylistParserMode.LOCAL_AI -> if (localAiConfig.enabled) {
                                    stringResource(R.string.smart_mode_local_ai_ready)
                                } else {
                                    stringResource(R.string.smart_mode_local_ai_disabled)
                                }
                                SmartPlaylistParserMode.GEMINI_CLOUD -> if (hasGeminiKey && geminiOptIn) {
                                    stringResource(R.string.smart_mode_gemini_ready)
                                } else {
                                    stringResource(R.string.smart_mode_offline_local)
                                }
                                SmartPlaylistParserMode.OFFLINE_SQLITE ->
                                    stringResource(R.string.smart_mode_offline_local)
                            },
                            style = mono.monoSm,
                            color = when (localAiConfig.parserMode) {
                                SmartPlaylistParserMode.LOCAL_AI ->
                                    if (localAiConfig.enabled) colors.phosphorMint else colors.signalAmber
                                SmartPlaylistParserMode.GEMINI_CLOUD ->
                                    if (hasGeminiKey && geminiOptIn) colors.phosphorMint else colors.onSurfaceVariant
                                SmartPlaylistParserMode.OFFLINE_SQLITE -> colors.onSurfaceVariant
                            },
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            enabled = !isParsing && naturalPrompt.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    isParsing = true
                                    parseStatus = null
                                    val (parsed, statusNote) = onParseNaturalLanguage(naturalPrompt)
                                    artistFilter = parsed.artist.orEmpty()
                                    albumFilter = parsed.album.orEmpty()
                                    genreFilter = parsed.genre.orEmpty()
                                    keyFilter = parsed.musicalKey.orEmpty()
                                    camelotFilter = parsed.camelotKey.orEmpty()
                                    minBpm = (parsed.minBpm ?: 0f).coerceIn(0f, 200f)
                                    maxBpm = (parsed.maxBpm ?: 200f).coerceIn(40f, 200f)
                                    minDanceability = (parsed.minDanceability ?: 0f).coerceIn(0f, 1f)
                                    minEnergy = (parsed.minEnergy ?: 0f).coerceIn(0f, 1f)
                                    minPlayCount = (parsed.minPlayCount ?: 0).toFloat().coerceIn(0f, 50f)
                                    scaleFilter = parsed.musicalScale
                                    losslessOnly = parsed.losslessOnly
                                    favoritesOnly = parsed.favoritesOnly
                                    sortBy = parsed.sortBy
                                    ascending = parsed.ascending
                                    matchedIds = onExecuteQuery(parsed)
                                    parseStatus = statusNote
                                    isParsing = false
                                }
                            },
                            shape = RoundedCornerShape(4.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.signalAmber,
                                contentColor = colors.onControlActive,
                            ),
                        ) {
                            if (isParsing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.onControlActive,
                                )
                            } else {
                                Text(stringResource(R.string.action_parse_rules))
                            }
                        }
                    }

                    parseStatus?.let { note ->
                        Text(
                            text = note,
                            style = mono.monoSm,
                            color = colors.phosphorMint,
                        )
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.smart_rules_heading),
                            style = MaterialTheme.typography.headlineMedium,
                            color = colors.onSurface,
                        )
                        TextButton(
                            onClick = {
                                artistFilter = ""
                                albumFilter = ""
                                genreFilter = ""
                                keyFilter = ""
                                camelotFilter = ""
                                minBpm = 0f
                                maxBpm = 200f
                                minDanceability = 0f
                                minEnergy = 0f
                                minPlayCount = 0f
                                scaleFilter = null
                                losslessOnly = false
                                favoritesOnly = false
                                sortBy = "title"
                                ascending = true
                                parseStatus = null
                            },
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.action_reset_rules), color = colors.onSurfaceVariant)
                        }
                    }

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
                            value = artistFilter,
                            onValueChange = { artistFilter = it },
                            label = { Text(stringResource(R.string.smart_artist_label)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = albumFilter,
                            onValueChange = { albumFilter = it },
                            label = { Text(stringResource(R.string.smart_album_label)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }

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
                        listOf(
                            null to R.string.smart_scale_any,
                            "minor" to R.string.smart_scale_minor,
                            "major" to R.string.smart_scale_major,
                        ).forEach { (value, labelRes) ->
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

        // Saved Smart Playlists Quick Access
        if (savedSmartPlaylists.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.smart_saved_heading),
                    style = mono.monoSm,
                    color = colors.onSurfaceVariant,
                )
            }
            items(savedSmartPlaylists, key = { "saved-${it.id}" }) { playlist ->
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.divider),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenSavedPlaylist(playlist) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = playlist.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.onSurface,
                            )
                            playlist.naturalQuery?.takeIf { it.isNotBlank() }?.let { nq ->
                                Text(
                                    text = nq,
                                    style = mono.monoSm,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.badge_smart_playlist),
                            style = mono.monoSm,
                            color = colors.phosphorMint,
                        )
                    }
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

        items(matchedTracks.take(40), key = { it.id }) { track ->
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = colors.surfaceRecessed,
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        val startIdx = matchedIds.indexOf(track.id).coerceAtLeast(0)
                        val reordered = matchedIds.drop(startIdx) + matchedIds.take(startIdx)
                        onPlayTrackIds(reordered)
                    },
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
        var testResult by remember { mutableStateOf<ApiKeyTestResult?>(null) }
        var testing by remember { mutableStateOf(false) }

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
                        onValueChange = {
                            keyDraft = it
                            testResult = null
                        },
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
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            enabled = !testing && (keyDraft.isNotBlank() || hasGeminiKey),
                            onClick = {
                                scope.launch {
                                    testing = true
                                    testResult = onTestGeminiKey(keyDraft)
                                    testing = false
                                }
                            },
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            if (testing) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Text(stringResource(R.string.action_test_key))
                            }
                        }
                        testResult?.let { res ->
                            Text(
                                text = res.message,
                                style = mono.monoSm,
                                color = if (res.success) colors.phosphorMint else colors.error,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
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
