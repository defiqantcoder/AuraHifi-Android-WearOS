package com.vibeplay.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibeplay.app.R
import com.vibeplay.app.ui.theme.LocalAuraColors
import com.vibeplay.app.ui.theme.LocalAuraMono
import com.vibeplay.core.audio.DacDevice
import com.vibeplay.core.audio.OutputTransportMode
import com.vibeplay.core.audio.OutputType
import com.vibeplay.core.audio.SignalPath
import com.vibeplay.core.audio.SignalStageStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignalPathSheet(
    signalPath: SignalPath?,
    devices: List<DacDevice>,
    activeDevice: DacDevice?,
    exclusiveModeEnabled: Boolean,
    experimentalDirectUsbfs: Boolean,
    onToggleExclusiveMode: (Boolean) -> Unit,
    onToggleExperimentalDirectUsbfs: (Boolean) -> Unit,
    onSelectDevice: (String) -> Unit,
    onRequestUsbPermission: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showModeExplain by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceElevated,
        contentColor = colors.onSurface,
        shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.signal_sheet_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.onSurface,
                )
                val badgeColor = when (signalPath?.transportMode) {
                    OutputTransportMode.DIRECT_USB_BIT_PERFECT,
                    OutputTransportMode.ANDROID14_BIT_PERFECT,
                    -> colors.phosphorMint
                    OutputTransportMode.DSP_PROCESSED,
                    OutputTransportMode.RESAMPLED,
                    -> colors.signalAmber
                    else -> colors.onSurfaceVariant
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clickable { showModeExplain = true }
                        .padding(vertical = 2.dp),
                ) {
                    Text(
                        text = transportModeLabel(signalPath?.transportMode),
                        style = mono.monoSm,
                        color = badgeColor,
                    )
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = stringResource(R.string.cd_signal_mode_info),
                        tint = badgeColor,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            HorizontalDivider(thickness = 1.dp, color = colors.divider)

            // Diagnostics Grid (Recessed Well)
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = colors.surfaceRecessed,
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    DiagRow(
                        label = stringResource(R.string.diag_transport_mode),
                        value = transportModeLabel(signalPath?.transportMode),
                        accent = signalPath?.isBitPerfect == true,
                    )
                    HorizontalDivider(thickness = 1.dp, color = colors.divider)
                    DiagRow(
                        label = stringResource(R.string.diag_sample_rate_depth),
                        value = signalPath?.let {
                            stringResource(
                                R.string.diag_rate_depth_format,
                                it.outputSampleRateHz,
                                it.outputBitDepth,
                            )
                        } ?: stringResource(R.string.telemetry_signal_path_idle),
                        accent = signalPath?.isBitPerfect == true,
                    )
                    HorizontalDivider(thickness = 1.dp, color = colors.divider)
                    DiagRow(
                        label = stringResource(R.string.diag_alt_setting),
                        value = signalPath?.activeAltSetting?.let {
                            stringResource(R.string.diag_alt_setting_value, it)
                        } ?: stringResource(R.string.diag_not_applicable),
                        accent = false,
                    )
                    HorizontalDivider(thickness = 1.dp, color = colors.divider)
                    DiagRow(
                        label = stringResource(R.string.diag_async_feedback),
                        value = if (signalPath?.asyncFeedbackActive == true) {
                            stringResource(R.string.diag_feedback_locked)
                        } else {
                            stringResource(R.string.diag_feedback_inactive)
                        },
                        accent = signalPath?.asyncFeedbackActive == true,
                    )
                    HorizontalDivider(thickness = 1.dp, color = colors.divider)
                    DiagRow(
                        label = stringResource(R.string.diag_xrun_drops),
                        value = stringResource(
                            R.string.diag_xrun_drops_format,
                            signalPath?.xrunCount ?: 0L,
                            signalPath?.droppedFrames ?: 0L,
                        ),
                        accent = false,
                    )
                }
            }

            // Signal Path Stages
            if (!signalPath?.stages.isNullOrEmpty()) {
                Text(
                    text = stringResource(R.string.diag_stages_heading),
                    style = mono.monoSm,
                    color = colors.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    signalPath?.stages.orEmpty().sortedBy { it.order }.forEach { stage ->
                        val dotColor = when (stage.status) {
                            SignalStageStatus.LOSSLESS -> colors.phosphorMint
                            SignalStageStatus.SPATIAL -> colors.signalAmber
                            SignalStageStatus.WARNING -> colors.signalAmber
                            SignalStageStatus.ERROR -> colors.error
                            SignalStageStatus.BYPASSED -> colors.onSurfaceVariant
                        }
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = colors.surfaceRecessed,
                            border = BorderStroke(1.dp, colors.divider),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(dotColor),
                                    )
                                    Column {
                                        Text(
                                            text = stage.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = colors.onSurface,
                                        )
                                        Text(
                                            text = stage.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.size(8.dp))
                                Text(
                                    text = stage.telemetryText,
                                    style = mono.monoSm,
                                    color = dotColor,
                                )
                            }
                        }
                    }
                }
            }

            // Exclusive Mode Toggle
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = colors.surfaceRecessed,
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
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
            }

            // Experimental Direct usbfs FD Toggle (opt-in only; Android 14+ mixer is default)
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = colors.surfaceRecessed,
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.diag_experimental_usbfs_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.diag_experimental_usbfs_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = experimentalDirectUsbfs,
                        onCheckedChange = onToggleExperimentalDirectUsbfs,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.onControlActive,
                            checkedTrackColor = colors.signalAmber,
                        ),
                    )
                }
            }

            // Output Device Switcher
            Text(
                text = stringResource(R.string.diag_outputs_heading),
                style = mono.monoSm,
                color = colors.onSurfaceVariant,
            )
            if (devices.isEmpty()) {
                Text(
                    text = stringResource(R.string.diag_no_devices),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    devices.forEach { device ->
                        val isSelected = device.id == activeDevice?.id
                        val needsPerm = device.type == OutputType.USB_DAC && !device.isUsbPermissionGranted
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = if (isSelected) colors.surfaceActive else colors.surfaceRecessed,
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) colors.signalAmber else colors.divider,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (needsPerm) {
                                        onRequestUsbPermission(device.id)
                                    } else {
                                        onSelectDevice(device.id)
                                    }
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = device.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (isSelected) colors.signalAmber else colors.onSurface,
                                    )
                                    Text(
                                        text = when {
                                            needsPerm -> stringResource(R.string.diag_grant_usb_permission)
                                            device.type == OutputType.USB_DAC -> stringResource(R.string.diag_output_type_usb)
                                            device.type == OutputType.BLUETOOTH -> stringResource(R.string.diag_output_type_bt)
                                            device.type == OutputType.WIRED_HEADSET -> stringResource(R.string.diag_output_type_wired)
                                            else -> stringResource(R.string.diag_output_type_speaker)
                                        },
                                        style = mono.monoSm,
                                        color = if (needsPerm) colors.signalAmber else colors.onSurfaceVariant,
                                    )
                                }
                                if (isSelected) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (device.type == OutputType.USB_DAC && device.isUsbPermissionGranted) {
                                                    colors.phosphorMint
                                                } else {
                                                    colors.signalAmber
                                                },
                                            ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }

    if (showModeExplain) {
        AlertDialog(
            onDismissRequest = { showModeExplain = false },
            containerColor = colors.surfaceElevated,
            title = { Text(stringResource(R.string.signal_explain_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = transportModeLabel(signalPath?.transportMode),
                        style = mono.monoMd,
                        color = if (signalPath?.isBitPerfect == true) colors.phosphorMint else colors.signalAmber,
                    )
                    Text(
                        text = transportModeExplanation(signalPath?.transportMode),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showModeExplain = false }) {
                    Text(stringResource(R.string.action_close), color = colors.signalAmber)
                }
            },
        )
    }
}

@Composable
private fun DiagRow(
    label: String,
    value: String,
    accent: Boolean,
) {
    val colors = LocalAuraColors.current
    val mono = LocalAuraMono.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
        )
        Text(
            text = value,
            style = mono.monoSm,
            color = if (accent) colors.phosphorMint else colors.onSurface,
        )
    }
}

@Composable
private fun transportModeLabel(mode: OutputTransportMode?): String = when (mode) {
    OutputTransportMode.DIRECT_USB_BIT_PERFECT -> stringResource(R.string.status_transport_direct_usb)
    OutputTransportMode.ANDROID14_BIT_PERFECT -> stringResource(R.string.status_transport_android14)
    OutputTransportMode.DSP_PROCESSED -> stringResource(R.string.status_transport_dsp)
    OutputTransportMode.RESAMPLED -> stringResource(R.string.status_transport_resampled)
    OutputTransportMode.FALLBACK_AAUDIO -> stringResource(R.string.status_transport_aaudio)
    null -> stringResource(R.string.status_bit_perfect_ready)
}

@Composable
private fun transportModeExplanation(mode: OutputTransportMode?): String = when (mode) {
    OutputTransportMode.DIRECT_USB_BIT_PERFECT -> stringResource(R.string.signal_explain_direct_usb)
    OutputTransportMode.ANDROID14_BIT_PERFECT -> stringResource(R.string.signal_explain_android14)
    OutputTransportMode.DSP_PROCESSED -> stringResource(R.string.signal_explain_dsp)
    OutputTransportMode.RESAMPLED -> stringResource(R.string.signal_explain_resampled)
    OutputTransportMode.FALLBACK_AAUDIO -> stringResource(R.string.signal_explain_aaudio)
    null -> stringResource(R.string.signal_explain_idle)
}
