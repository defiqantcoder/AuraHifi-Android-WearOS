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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vibeplay.app.R
import com.vibeplay.app.data.AddonRegistry
import com.vibeplay.app.ui.theme.LocalAuraColors
import com.vibeplay.app.ui.theme.LocalAuraMono
import com.vibeplay.core.audio.Bs2bPreset
import com.vibeplay.core.audio.PeqBandConfig
import com.vibeplay.core.audio.SpatialDspState
import com.vibeplay.core.model.AddonCapability
import com.vibeplay.core.model.AddonManifest

@Composable
fun AddOnsScreen(
    manifests: List<AddonManifest>,
    spatialState: SpatialDspState,
    onToggleAddon: (AddonManifest, Boolean) -> Unit,
    onSetBs2b: (Boolean, Bs2bPreset) -> Unit,
    onSetSofaHrtf: (Boolean, Float, Float, Float) -> Unit,
    onSetPeq: (Boolean, Double, List<PeqBandConfig>) -> Unit,
    onApplyAutoEq: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current

    var auditManifest by remember { mutableStateOf<AddonManifest?>(null) }
    var pendingEnableManifest by remember { mutableStateOf<AddonManifest?>(null) }
    var explainNetworkBadge by remember { mutableStateOf<Boolean?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.addons_header_title),
                style = MaterialTheme.typography.headlineLarge,
                color = colors.onSurface,
            )
            Text(
                text = stringResource(R.string.addons_header_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }

        items(manifests, key = { it.id }) { manifest ->
            val needsNetwork = AddonCapability.NETWORK_EXPLICIT_HOSTS in manifest.permissions.capabilities
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(
                    1.dp,
                    if (manifest.enabled) colors.signalAmber else colors.divider,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = manifest.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.onSurface,
                            )
                            Text(
                                text = manifest.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = manifest.enabled,
                            onCheckedChange = { enable ->
                                if (enable && needsNetwork) {
                                    pendingEnableManifest = manifest
                                } else {
                                    onToggleAddon(manifest, enable)
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.onControlActive,
                                checkedTrackColor = colors.signalAmber,
                            ),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clickable { explainNetworkBadge = needsNetwork }
                                .padding(vertical = 2.dp),
                        ) {
                            Text(
                                text = if (needsNetwork) {
                                    stringResource(R.string.addons_badge_network_opt_in)
                                } else {
                                    stringResource(R.string.addons_badge_offline_safe)
                                },
                                style = mono.monoSm,
                                color = if (needsNetwork) colors.signalAmber else colors.phosphorMint,
                            )
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = stringResource(R.string.cd_badge_info),
                                tint = if (needsNetwork) colors.signalAmber else colors.phosphorMint,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clickable { auditManifest = manifest }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Shield,
                                contentDescription = stringResource(R.string.cd_permission_audit),
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = stringResource(R.string.action_audit_permissions),
                                style = mono.monoSm,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }

                    // Inline modular controls only when the corresponding DSP add-on is enabled
                    if (manifest.enabled && manifest.id == AddonRegistry.ID_SPATIAL) {
                        HorizontalDivider(thickness = 1.dp, color = colors.divider)
                        Text(
                            text = stringResource(R.string.dsp_bs2b_heading),
                            style = mono.monoSm,
                            color = colors.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Bs2bPreset.entries.forEach { preset ->
                                val selected = spatialState.bs2bEnabled && spatialState.bs2bPreset == preset
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = if (selected) colors.signalAmber else colors.surfaceRecessed,
                                    border = BorderStroke(1.dp, if (selected) colors.signalAmber else colors.divider),
                                    modifier = Modifier.clickable {
                                        onSetBs2b(!(selected), preset)
                                    },
                                ) {
                                    Text(
                                        text = preset.label,
                                        style = mono.monoSm,
                                        color = if (selected) colors.onControlActive else colors.onSurface,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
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
                                text = stringResource(R.string.dsp_sofa_heading),
                                style = mono.monoSm,
                                color = colors.onSurfaceVariant,
                            )
                            Switch(
                                checked = spatialState.sofaHrtfEnabled,
                                onCheckedChange = {
                                    onSetSofaHrtf(
                                        it,
                                        spatialState.roomRadiusMeters,
                                        spatialState.azimuthDeg,
                                        spatialState.elevationDeg,
                                    )
                                },
                            )
                        }
                        if (spatialState.sofaHrtfEnabled) {
                            Text(
                                text = stringResource(R.string.dsp_room_radius_format, spatialState.roomRadiusMeters),
                                style = mono.monoSm,
                                color = colors.onSurfaceVariant,
                            )
                            Slider(
                                value = spatialState.roomRadiusMeters,
                                onValueChange = {
                                    onSetSofaHrtf(true, it, spatialState.azimuthDeg, spatialState.elevationDeg)
                                },
                                valueRange = 0.5f..8.0f,
                                colors = SliderDefaults.colors(thumbColor = colors.signalAmber, activeTrackColor = colors.signalAmber),
                            )
                            Text(
                                text = stringResource(R.string.dsp_azimuth_format, spatialState.azimuthDeg.toInt()),
                                style = mono.monoSm,
                                color = colors.onSurfaceVariant,
                            )
                            Slider(
                                value = spatialState.azimuthDeg,
                                onValueChange = {
                                    onSetSofaHrtf(true, spatialState.roomRadiusMeters, it, spatialState.elevationDeg)
                                },
                                valueRange = 5f..175f,
                                colors = SliderDefaults.colors(thumbColor = colors.signalAmber, activeTrackColor = colors.signalAmber),
                            )
                            Text(
                                text = stringResource(R.string.dsp_elevation_format, spatialState.elevationDeg.toInt()),
                                style = mono.monoSm,
                                color = colors.onSurfaceVariant,
                            )
                            Slider(
                                value = spatialState.elevationDeg,
                                onValueChange = {
                                    onSetSofaHrtf(true, spatialState.roomRadiusMeters, spatialState.azimuthDeg, it)
                                },
                                valueRange = -45f..80f,
                                colors = SliderDefaults.colors(thumbColor = colors.signalAmber, activeTrackColor = colors.signalAmber),
                            )
                        }
                    }

                    if (manifest.enabled && manifest.id == AddonRegistry.ID_AUTOEQ) {
                        HorizontalDivider(thickness = 1.dp, color = colors.divider)
                        val profiles = listOf("Sennheiser HD 800 S", "Sennheiser HD 650", "HiFiMAN Arya")
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            profiles.forEach { profile ->
                                val active = spatialState.activeAutoEqProfile?.contains(profile, ignoreCase = true) == true
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = if (active) colors.surfaceActive else colors.surfaceRecessed,
                                    border = BorderStroke(1.dp, if (active) colors.signalAmber else colors.divider),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onApplyAutoEq(profile) },
                                ) {
                                    Text(
                                        text = profile,
                                        style = mono.monoSm,
                                        color = if (active) colors.signalAmber else colors.onSurface,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    )
                                }
                            }
                        }
                    }

                    if (manifest.enabled && manifest.id == AddonRegistry.ID_PEQ) {
                        HorizontalDivider(thickness = 1.dp, color = colors.divider)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            spatialState.peqBands.forEachIndexed { idx, band ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.dsp_peq_band_format, band.frequencyHz.toInt(), band.gainDb),
                                        style = mono.monoSm,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                                Slider(
                                    value = band.gainDb.toFloat(),
                                    onValueChange = { gain ->
                                        val updated = spatialState.peqBands.toMutableList()
                                        updated[idx] = band.copy(gainDb = gain.toDouble())
                                        onSetPeq(true, spatialState.preampDb, updated)
                                    },
                                    valueRange = -12f..12f,
                                    colors = SliderDefaults.colors(thumbColor = colors.signalAmber, activeTrackColor = colors.signalAmber),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Permission Audit Modal
    auditManifest?.let { manifest ->
        AlertDialog(
            onDismissRequest = { auditManifest = null },
            containerColor = colors.surfaceElevated,
            title = { Text(stringResource(R.string.audit_modal_title, manifest.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.audit_api_version, manifest.apiVersion),
                        style = mono.monoSm,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.audit_memory_budget, manifest.permissions.maxMemoryMb),
                        style = mono.monoSm,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(
                            R.string.audit_capabilities_format,
                            manifest.permissions.capabilities.joinToString(", ") { it.name },
                        ),
                        style = mono.monoSm,
                        color = colors.onSurface,
                    )
                    Text(
                        text = if (manifest.permissions.allowedHosts.isEmpty()) {
                            stringResource(R.string.audit_no_network_hosts)
                        } else {
                            stringResource(
                                R.string.audit_allowed_hosts_format,
                                manifest.permissions.allowedHosts.joinToString(", "),
                            )
                        },
                        style = mono.monoSm,
                        color = if (manifest.permissions.allowedHosts.isEmpty()) colors.phosphorMint else colors.signalAmber,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { auditManifest = null }) {
                    Text(stringResource(R.string.action_close), color = colors.signalAmber)
                }
            },
        )
    }

    // Explicit Network Opt-In Confirmation Dialog
    pendingEnableManifest?.let { manifest ->
        AlertDialog(
            onDismissRequest = { pendingEnableManifest = null },
            containerColor = colors.surfaceElevated,
            title = { Text(stringResource(R.string.network_opt_in_title)) },
            text = {
                Text(
                    text = stringResource(
                        R.string.network_opt_in_body,
                        manifest.name,
                        manifest.permissions.allowedHosts.joinToString(", "),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onToggleAddon(manifest, true)
                        pendingEnableManifest = null
                    },
                ) {
                    Text(stringResource(R.string.action_enable), color = colors.signalAmber)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingEnableManifest = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    explainNetworkBadge?.let { isNetwork ->
        AlertDialog(
            onDismissRequest = { explainNetworkBadge = null },
            containerColor = colors.surfaceElevated,
            title = { Text(stringResource(R.string.addons_badge_explain_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (isNetwork) {
                            stringResource(R.string.addons_badge_network_opt_in)
                        } else {
                            stringResource(R.string.addons_badge_offline_safe)
                        },
                        style = mono.monoMd,
                        color = if (isNetwork) colors.signalAmber else colors.phosphorMint,
                    )
                    Text(
                        text = if (isNetwork) {
                            stringResource(R.string.addons_badge_explain_network)
                        } else {
                            stringResource(R.string.addons_badge_explain_offline)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { explainNetworkBadge = null }) {
                    Text(stringResource(R.string.action_close), color = colors.signalAmber)
                }
            },
        )
    }
}
