package com.vibeplay.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vibeplay.app.R
import com.vibeplay.app.ui.theme.AuraThemeVariant
import com.vibeplay.app.ui.theme.LocalAuraColors
import com.vibeplay.app.ui.theme.LocalAuraMono
import com.vibeplay.core.audio.ReplayGainMode

@Composable
fun SettingsScreen(
    themeVariant: AuraThemeVariant,
    exclusiveModeEnabled: Boolean,
    replayGainMode: ReplayGainMode,
    crossfadeSeconds: Int,
    playbackSpeed: Float,
    hasGeminiKey: Boolean,
    onSelectTheme: (AuraThemeVariant) -> Unit,
    onToggleExclusiveMode: (Boolean) -> Unit,
    onSelectReplayGain: (ReplayGainMode) -> Unit,
    onCrossfadeChange: (Int) -> Unit,
    onPlaybackSpeedChange: (Float) -> Unit,
    onClearGeminiKey: () -> Unit,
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

        // Security / Keystore Status
        item {
            SettingsCard(title = stringResource(R.string.settings_security_heading)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (hasGeminiKey) {
                            stringResource(R.string.settings_keystore_present)
                        } else {
                            stringResource(R.string.settings_keystore_empty)
                        },
                        style = mono.monoSm,
                        color = if (hasGeminiKey) colors.phosphorMint else colors.onSurfaceVariant,
                    )
                    if (hasGeminiKey) {
                        TextButton(onClick = onClearGeminiKey) {
                            Text(stringResource(R.string.action_clear_key), color = colors.error)
                        }
                    }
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
