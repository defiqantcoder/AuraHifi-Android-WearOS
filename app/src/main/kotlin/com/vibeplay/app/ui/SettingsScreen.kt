package com.vibeplay.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.vibeplay.app.R
import com.vibeplay.app.data.ApiKeyProvider
import com.vibeplay.app.data.ApiKeyTestResult
import com.vibeplay.app.data.LocalAiConfig
import com.vibeplay.app.ui.theme.AuraThemeVariant
import com.vibeplay.app.ui.theme.LocalAuraColors
import com.vibeplay.app.ui.theme.LocalAuraMono
import com.vibeplay.core.audio.ReplayGainMode
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    themeVariant: AuraThemeVariant,
    exclusiveModeEnabled: Boolean,
    replayGainMode: ReplayGainMode,
    crossfadeSeconds: Int,
    playbackSpeed: Float,
    configuredKeys: Map<ApiKeyProvider, Boolean>,
    providerOptIns: Map<ApiKeyProvider, Boolean>,
    onSaveApiKey: (ApiKeyProvider, secret: String, optIn: Boolean) -> Unit,
    onClearApiKey: (ApiKeyProvider) -> Unit,
    onClearAllApiKeys: () -> Unit,
    onTestApiKey: suspend (ApiKeyProvider, draftSecret: String) -> ApiKeyTestResult,
    localAiConfig: LocalAiConfig = LocalAiConfig(),
    onSaveLocalAiConfig: (LocalAiConfig) -> Unit = {},
    onTestLocalAiConnection: suspend (baseUrl: String, modelOverride: String) -> ApiKeyTestResult = { _, _ ->
        ApiKeyTestResult(false, "Not configured")
    },
    onSelectTheme: (AuraThemeVariant) -> Unit,
    onToggleExclusiveMode: (Boolean) -> Unit,
    onSelectReplayGain: (ReplayGainMode) -> Unit,
    onCrossfadeChange: (Int) -> Unit,
    onPlaybackSpeedChange: (Float) -> Unit,
    autoLaunchWear: Boolean,
    onToggleAutoLaunchWear: (Boolean) -> Unit,
    onLaunchWearNow: () -> Unit,
    onOpenWrapped: () -> Unit,
    onSeedSampleHistory: () -> Unit,
    onClearPlayHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    val scope = rememberCoroutineScope()

    var editingProvider by remember { mutableStateOf<ApiKeyProvider?>(null) }
    var rowTestResults by remember { mutableStateOf<Map<ApiKeyProvider, ApiKeyTestResult>>(emptyMap()) }
    var testingProvider by remember { mutableStateOf<ApiKeyProvider?>(null) }

    val configuredCount = configuredKeys.values.count { it }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineLarge,
                color = colors.onSurface,
            )
        }

        // Surface Theme Selector
        item {
            SettingsCard(title = stringResource(R.string.settings_theme_heading)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AuraThemeVariant.TACTILE_CARBON to R.string.theme_carbon,
                        AuraThemeVariant.TACTILE_OLED to R.string.theme_oled,
                        AuraThemeVariant.TACTILE_DAYLIGHT to R.string.theme_daylight,
                    ).forEach { (variant, labelRes) ->
                        val selected = themeVariant == variant
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = if (selected) colors.controlActive else colors.surfaceRecessed,
                            border = BorderStroke(1.dp, if (selected) colors.controlActive else colors.divider),
                            modifier = Modifier.clickable { onSelectTheme(variant) },
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                style = mono.monoSm,
                                color = if (selected) colors.onControlActive else colors.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }

        // API Keys & Metadata Providers (Encrypted in Android Keystore)
        item {
            SettingsCard(title = stringResource(R.string.settings_api_keys_heading)) {
                Text(
                    text = stringResource(R.string.settings_api_keys_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )

                ApiKeyProvider.entries.forEachIndexed { idx, provider ->
                    if (idx > 0) {
                        HorizontalDivider(thickness = 1.dp, color = colors.divider)
                    }
                    val hasKey = configuredKeys[provider] == true
                    val optIn = providerOptIns[provider] == true
                    val lastResult = rowTestResults[provider]
                    val isTesting = testingProvider == provider

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                hasKey && optIn -> colors.phosphorMint
                                                hasKey -> colors.signalAmber
                                                else -> colors.onSurfaceVariant
                                            },
                                        ),
                                )
                                Column {
                                    Text(
                                        text = stringResource(providerTitleRes(provider)),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.onSurface,
                                    )
                                    Text(
                                        text = stringResource(providerSubtitleRes(provider)),
                                        style = mono.monoSm,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (hasKey) {
                                    TextButton(
                                        enabled = !isTesting,
                                        onClick = {
                                            scope.launch {
                                                testingProvider = provider
                                                val res = onTestApiKey(provider, "")
                                                rowTestResults = rowTestResults + (provider to res)
                                                testingProvider = null
                                            }
                                        },
                                    ) {
                                        if (isTesting) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 2.dp,
                                            )
                                        } else {
                                            Text(
                                                stringResource(R.string.action_test_key),
                                                color = colors.phosphorMint,
                                            )
                                        }
                                    }
                                }
                                TextButton(onClick = { editingProvider = provider }) {
                                    Text(
                                        stringResource(
                                            if (hasKey) R.string.action_edit_key else R.string.action_add_key,
                                        ),
                                        color = colors.signalAmber,
                                    )
                                }
                            }
                        }

                        lastResult?.let { res ->
                            Text(
                                text = res.message,
                                style = mono.monoSm,
                                color = if (res.success) colors.phosphorMint else colors.error,
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (configuredCount > 0) {
                            stringResource(R.string.settings_keystore_count_format, configuredCount)
                        } else {
                            stringResource(R.string.settings_keystore_empty)
                        },
                        style = mono.monoSm,
                        color = if (configuredCount > 0) colors.phosphorMint else colors.onSurfaceVariant,
                    )
                    if (configuredCount > 0) {
                        TextButton(
                            onClick = {
                                rowTestResults = emptyMap()
                                onClearAllApiKeys()
                            },
                        ) {
                            Text(stringResource(R.string.action_clear_all_keys), color = colors.error)
                        }
                    }
                }
            }
        }

        // Local AI (PocketPal / OpenAI-Compatible) Card
        item {
            val savedStatusText = stringResource(R.string.status_local_ai_saved)
            var localEnabled by remember(localAiConfig.enabled) { mutableStateOf(localAiConfig.enabled) }
            var endpointDraft by remember(localAiConfig.baseUrl) { mutableStateOf(localAiConfig.baseUrl) }
            var modelDraft by remember(localAiConfig.modelOverride) { mutableStateOf(localAiConfig.modelOverride) }
            var testingLocalAi by remember { mutableStateOf(false) }
            var localTestResult by remember { mutableStateOf<ApiKeyTestResult?>(null) }

            SettingsCard(title = stringResource(R.string.settings_local_ai_heading)) {
                Text(
                    text = stringResource(R.string.settings_local_ai_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.settings_local_ai_enable_label),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = localEnabled,
                        onCheckedChange = { enabled ->
                            localEnabled = enabled
                            onSaveLocalAiConfig(
                                localAiConfig.copy(
                                    enabled = enabled,
                                    baseUrl = endpointDraft.trim().ifEmpty { LocalAiConfig.DEFAULT_BASE_URL },
                                    modelOverride = modelDraft.trim(),
                                ),
                            )
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.onControlActive,
                            checkedTrackColor = colors.phosphorMint,
                        ),
                    )
                }
                OutlinedTextField(
                    value = endpointDraft,
                    onValueChange = {
                        endpointDraft = it
                        localTestResult = null
                    },
                    label = { Text(stringResource(R.string.settings_local_ai_url_label)) },
                    placeholder = { Text(stringResource(R.string.settings_local_ai_url_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = modelDraft,
                    onValueChange = {
                        modelDraft = it
                        localTestResult = null
                    },
                    label = { Text(stringResource(R.string.settings_local_ai_model_label)) },
                    placeholder = { Text(stringResource(R.string.settings_local_ai_model_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        enabled = !testingLocalAi,
                        onClick = {
                            scope.launch {
                                testingLocalAi = true
                                localTestResult = onTestLocalAiConnection(endpointDraft, modelDraft)
                                testingLocalAi = false
                            }
                        },
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        if (testingLocalAi) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Text(stringResource(R.string.action_test_connection))
                        }
                    }
                    TextButton(
                        onClick = {
                            onSaveLocalAiConfig(
                                localAiConfig.copy(
                                    enabled = localEnabled,
                                    baseUrl = endpointDraft.trim().ifEmpty { LocalAiConfig.DEFAULT_BASE_URL },
                                    modelOverride = modelDraft.trim(),
                                ),
                            )
                            localTestResult = ApiKeyTestResult(true, savedStatusText)
                        },
                    ) {
                        Text(stringResource(R.string.action_save), color = colors.signalAmber)
                    }
                }
                localTestResult?.let { res ->
                    Text(
                        text = res.message,
                        style = mono.monoSm,
                        color = if (res.success) colors.phosphorMint else colors.error,
                    )
                }
            }
        }

        // Audio Engine Preferences
        item {
            SettingsCard(title = stringResource(R.string.settings_audio_heading)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.diag_exclusive_usb_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.diag_exclusive_usb_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = exclusiveModeEnabled,
                        onCheckedChange = onToggleExclusiveMode,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.onControlActive,
                            checkedTrackColor = colors.phosphorMint,
                        ),
                    )
                }

                HorizontalDivider(thickness = 1.dp, color = colors.divider)

                Text(
                    text = stringResource(R.string.settings_replaygain_heading),
                    style = mono.monoSm,
                    color = colors.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReplayGainMode.entries.forEach { mode ->
                        val selected = mode == replayGainMode
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = if (selected) colors.controlActive else colors.surfaceRecessed,
                            border = BorderStroke(1.dp, if (selected) colors.controlActive else colors.divider),
                            modifier = Modifier.clickable { onSelectReplayGain(mode) },
                        ) {
                            Text(
                                text = mode.name,
                                style = mono.monoSm,
                                color = if (selected) colors.onControlActive else colors.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = colors.divider)

                Text(
                    text = stringResource(R.string.settings_crossfade_format, crossfadeSeconds),
                    style = mono.monoSm,
                    color = colors.onSurfaceVariant,
                )
                Slider(
                    value = crossfadeSeconds.toFloat(),
                    onValueChange = { onCrossfadeChange(it.toInt()) },
                    valueRange = 0f..12f,
                    colors = SliderDefaults.colors(thumbColor = colors.signalAmber, activeTrackColor = colors.signalAmber),
                )

                Text(
                    text = stringResource(R.string.settings_speed_format, playbackSpeed),
                    style = mono.monoSm,
                    color = colors.onSurfaceVariant,
                )
                Slider(
                    value = playbackSpeed,
                    onValueChange = onPlaybackSpeedChange,
                    valueRange = 0.5f..2.0f,
                    colors = SliderDefaults.colors(thumbColor = colors.signalAmber, activeTrackColor = colors.signalAmber),
                )
            }
        }

        // Wear OS Companion Controls
        item {
            SettingsCard(title = stringResource(R.string.settings_wear_heading)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_wear_auto_launch_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.settings_wear_auto_launch_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoLaunchWear,
                        onCheckedChange = onToggleAutoLaunchWear,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.onControlActive,
                            checkedTrackColor = colors.phosphorMint,
                        ),
                    )
                }
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                TextButton(onClick = onLaunchWearNow) {
                    Text(stringResource(R.string.settings_wear_launch_now), color = colors.signalAmber)
                }
            }
        }

        // On-Command Aura Wrapped & Debug History Controls
        item {
            SettingsCard(title = stringResource(R.string.wrapped_title)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.wrapped_settings_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenWrapped) {
                        Text(stringResource(R.string.wrapped_action_open), color = colors.signalAmber)
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = onSeedSampleHistory) {
                        Text(stringResource(R.string.wrapped_debug_seed), color = colors.phosphorMint)
                    }
                    TextButton(onClick = onClearPlayHistory) {
                        Text(stringResource(R.string.wrapped_debug_clear), color = colors.error)
                    }
                }
            }
        }
    }

    editingProvider?.let { provider ->
        val hasKey = configuredKeys[provider] == true
        var secretDraft by remember(provider) { mutableStateOf("") }
        var optInDraft by remember(provider) { mutableStateOf(providerOptIns[provider] ?: true) }
        var dialogTestResult by remember(provider) { mutableStateOf<ApiKeyTestResult?>(null) }
        var testing by remember(provider) { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { editingProvider = null },
            containerColor = colors.surfaceElevated,
            title = { Text(stringResource(providerTitleRes(provider))) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(providerDialogHintRes(provider)),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = secretDraft,
                        onValueChange = {
                            secretDraft = it
                            dialogTestResult = null
                        },
                        label = {
                            Text(
                                if (hasKey) {
                                    stringResource(R.string.gemini_key_stored_hint)
                                } else {
                                    stringResource(providerFieldLabelRes(provider))
                                },
                            )
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.api_opt_in_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface,
                        )
                        Switch(
                            checked = optInDraft,
                            onCheckedChange = { optInDraft = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.onControlActive,
                                checkedTrackColor = colors.phosphorMint,
                            ),
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            enabled = !testing && (secretDraft.isNotBlank() || hasKey),
                            onClick = {
                                scope.launch {
                                    testing = true
                                    val res = onTestApiKey(provider, secretDraft)
                                    dialogTestResult = res
                                    rowTestResults = rowTestResults + (provider to res)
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
                        dialogTestResult?.let { res ->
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
                        onSaveApiKey(provider, secretDraft, optInDraft)
                        editingProvider = null
                    },
                ) {
                    Text(stringResource(R.string.action_save), color = colors.signalAmber)
                }
            },
            dismissButton = {
                Row {
                    if (hasKey) {
                        TextButton(
                            onClick = {
                                rowTestResults = rowTestResults - provider
                                onClearApiKey(provider)
                                editingProvider = null
                            },
                        ) {
                            Text(stringResource(R.string.action_clear_key), color = colors.error)
                        }
                    }
                    TextButton(onClick = { editingProvider = null }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            },
        )
    }
}

private fun providerTitleRes(provider: ApiKeyProvider): Int = when (provider) {
    ApiKeyProvider.GEMINI -> R.string.provider_gemini_title
    ApiKeyProvider.DISCOGS -> R.string.provider_discogs_title
    ApiKeyProvider.MUSICBRAINZ -> R.string.provider_musicbrainz_title
    ApiKeyProvider.ACOUSTID -> R.string.provider_acoustid_title
}

private fun providerSubtitleRes(provider: ApiKeyProvider): Int = when (provider) {
    ApiKeyProvider.GEMINI -> R.string.provider_gemini_desc
    ApiKeyProvider.DISCOGS -> R.string.provider_discogs_desc
    ApiKeyProvider.MUSICBRAINZ -> R.string.provider_musicbrainz_desc
    ApiKeyProvider.ACOUSTID -> R.string.provider_acoustid_desc
}

private fun providerFieldLabelRes(provider: ApiKeyProvider): Int = when (provider) {
    ApiKeyProvider.GEMINI -> R.string.gemini_key_label
    ApiKeyProvider.DISCOGS -> R.string.provider_discogs_field
    ApiKeyProvider.MUSICBRAINZ -> R.string.provider_musicbrainz_field
    ApiKeyProvider.ACOUSTID -> R.string.provider_acoustid_field
}

private fun providerDialogHintRes(provider: ApiKeyProvider): Int = when (provider) {
    ApiKeyProvider.GEMINI -> R.string.gemini_dialog_desc
    ApiKeyProvider.DISCOGS -> R.string.provider_discogs_hint
    ApiKeyProvider.MUSICBRAINZ -> R.string.provider_musicbrainz_hint
    ApiKeyProvider.ACOUSTID -> R.string.provider_acoustid_hint
}

@Composable
private fun SettingsCard(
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
