package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Scale
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.AutoWeighPhase
import com.example.domain.BleConnectionStatus
import com.example.domain.BleScaleUiState
import com.example.domain.WeightDecimalPrecision
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography
import java.util.Locale

/**
 * Compact, responsive Scale Status Pill shown at the top of Nota 30 & Nota 300.
 * Displays active scale label, universal BLE status / probing state, formatted live kg
 * (respecting active round-down precision), and original unit badge if converted from g/lb.
 */
@Composable
fun ScaleStatusPill(
    bleState: BleScaleUiState,
    onOpenManager: () -> Unit,
    onQuickConnect: () -> Unit,
    onQuickDisconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    val activeScale = bleState.activeScale

    val statusColor = when (bleState.connectionStatus) {
        BleConnectionStatus.CONNECTED -> palette.emeraldBright
        BleConnectionStatus.CONNECTING, BleConnectionStatus.PROBING -> palette.amberBright
        BleConnectionStatus.ERROR -> palette.coralBright
        BleConnectionStatus.DISCONNECTED -> palette.textMuted
    }
    val containerColor = when (bleState.connectionStatus) {
        BleConnectionStatus.CONNECTED -> palette.emeraldContainer.copy(alpha = 0.5f)
        BleConnectionStatus.CONNECTING, BleConnectionStatus.PROBING -> palette.amberContainer.copy(alpha = 0.5f)
        BleConnectionStatus.ERROR -> palette.coralContainer.copy(alpha = 0.5f)
        BleConnectionStatus.DISCONNECTED -> palette.surfaceLow
    }
    val borderColor = when (bleState.connectionStatus) {
        BleConnectionStatus.CONNECTED -> palette.emerald
        BleConnectionStatus.CONNECTING, BleConnectionStatus.PROBING -> palette.amber
        BleConnectionStatus.ERROR -> palette.coral
        BleConnectionStatus.DISCONNECTED -> palette.borderStrong
    }
    val statusIcon = when (bleState.connectionStatus) {
        BleConnectionStatus.CONNECTED -> Icons.Default.BluetoothConnected
        BleConnectionStatus.CONNECTING, BleConnectionStatus.PROBING -> Icons.Default.BluetoothSearching
        BleConnectionStatus.ERROR -> Icons.Default.BluetoothDisabled
        BleConnectionStatus.DISCONNECTED -> Icons.Default.Bluetooth
    }

    val liveFormatted = bleState.formattedLiveWeightForPrecision()
    val originalUnitBadge = bleState.liveReading?.originalUnitBadge()

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onOpenManager)
            .testTag("ble_scale_status_pill"),
        color = containerColor,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.45f),
                    shape = CircleShape,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = statusIcon,
                            contentDescription = "Status Timbangan Bluetooth",
                            tint = statusColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Text(
                            text = activeScale?.label ?: "Timbangan BLE Universal",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = bleState.probingStatusText ?: buildString {
                            append(bleState.connectionStatus.label)
                            if (activeScale != null) {
                                append(" • ")
                                append(activeScale.macAddress)
                            } else {
                                append(" • Ketuk untuk scan semua merek")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (bleState.connectionStatus == BleConnectionStatus.CONNECTED) {
                    Column(horizontalAlignment = Alignment.End) {
                        Surface(
                            color = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, palette.emerald)
                        ) {
                            Text(
                                text = "$liveFormatted kg",
                                style = NumericTypography.totalWeight,
                                color = palette.emeraldBright,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        if (!originalUnitBadge.isNullOrBlank()) {
                            Text(
                                text = "Asli: $originalUnitBadge",
                                style = NumericTypography.badgeValue,
                                color = palette.amberBright
                            )
                        }
                    }
                }

                if (activeScale == null) {
                    OutlinedButton(
                        onClick = onOpenManager,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 40.dp),
                        border = BorderStroke(1.dp, palette.teal)
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = "Atur Timbangan", modifier = Modifier.size(16.dp), tint = palette.tealBright)
                        Spacer(Modifier.width(4.dp))
                        Text("Atur", style = MaterialTheme.typography.labelMedium, color = palette.tealBright)
                    }
                } else if (bleState.connectionStatus == BleConnectionStatus.CONNECTED ||
                    bleState.connectionStatus == BleConnectionStatus.CONNECTING ||
                    bleState.connectionStatus == BleConnectionStatus.PROBING
                ) {
                    OutlinedButton(
                        onClick = onQuickDisconnect,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 40.dp),
                        border = BorderStroke(1.dp, palette.coral)
                    ) {
                        Icon(Icons.Default.LinkOff, contentDescription = "Putuskan", modifier = Modifier.size(16.dp), tint = palette.coralBright)
                        Spacer(Modifier.width(4.dp))
                        Text("Putus", style = MaterialTheme.typography.labelMedium, color = palette.coralBright)
                    }
                } else {
                    Button(
                        onClick = onQuickConnect,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 40.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.tealContainer,
                            contentColor = palette.tealBright
                        ),
                        border = BorderStroke(1.dp, palette.teal)
                    ) {
                        Icon(Icons.Default.Link, contentDescription = "Hubungkan", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Konek", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

/**
 * Shared Bluetooth Control Strip displayed when Bluetooth Mode is active on Nota 30 & Nota 300:
 * - Toggle between Manual OK (3s lock) and Auto-Timbang (Hands-Free state machine)
 * - Global Decimal Round-Down selector (2 Desimal 73.55 / 1 Desimal↓ 73.5 / Bulat↓ 73)
 */
@Composable
fun BluetoothModeAndPrecisionStrip(
    autoWeighEnabled: Boolean,
    decimalPrecision: WeightDecimalPrecision,
    onSetAutoWeighEnabled: (Boolean) -> Unit,
    onSetDecimalPrecision: (WeightDecimalPrecision) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.surfaceMid,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, palette.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = !autoWeighEnabled,
                    onClick = { onSetAutoWeighEnabled(false) },
                    label = { Text("Manual OK (3 dtk)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = {
                        Icon(Icons.Default.TouchApp, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ble_submode_manual_ok"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = palette.tealContainer,
                        selectedLabelColor = palette.tealBright,
                        selectedLeadingIconColor = palette.tealBright
                    )
                )
                FilterChip(
                    selected = autoWeighEnabled,
                    onClick = { onSetAutoWeighEnabled(true) },
                    label = { Text("Auto-Timbang", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = {
                        Icon(Icons.Default.AutoMode, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ble_submode_auto_weigh"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = palette.emeraldContainer,
                        selectedLabelColor = palette.emeraldBright,
                        selectedLeadingIconColor = palette.emeraldBright
                    )
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Desimal:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState())
                        .testTag("precision_chips_row"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    WeightDecimalPrecision.entries.forEach { prec ->
                        FilterChip(
                            selected = decimalPrecision == prec,
                            onClick = { onSetDecimalPrecision(prec) },
                            label = {
                                Text(
                                    text = "${prec.label} (${prec.exampleLabel})",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            modifier = Modifier.testTag("precision_chip_${prec.id}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.amberContainer,
                                selectedLabelColor = palette.amberBright
                            )
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact Hands-Free Auto-Weighing Banner & Progress Card (WAITING_FOR_LOAD -> STABILIZING -> LOCKED_WAITING_ZERO)
 * with inline Min Berat & Tahan Diam controls plus expandable Toleransi & Batas Reset Nol.
 */
@Composable
fun AutoWeighStatusCard(
    bleState: BleScaleUiState,
    targetCellNumber: Int,
    onSetMinThreshold: (Double) -> Unit,
    onSetStabilityDuration: (Int) -> Unit,
    onSetTolerance: (Double) -> Unit,
    onSetZeroReset: (Double) -> Unit,
    onOpenScaleManager: () -> Unit,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    val cfg = bleState.autoWeighConfig
    val rt = bleState.autoWeighRuntime
    val isConnected = bleState.connectionStatus == BleConnectionStatus.CONNECTED
    val liveFormatted = bleState.formattedLiveWeightForPrecision()
    val originalUnitBadge = bleState.liveReading?.originalUnitBadge()

    val requiredMs = (cfg.stabilityDurationSeconds.coerceIn(2, 10) * 1000L).toFloat()
    val rawProgress = when (rt.phase) {
        AutoWeighPhase.WAITING_FOR_LOAD -> 0f
        AutoWeighPhase.STABILIZING -> (rt.stabilizingElapsedMs.toFloat() / requiredMs).coerceIn(0f, 1f)
        AutoWeighPhase.LOCKED_WAITING_ZERO -> 1f
    }
    val animatedProgress by animateFloatAsState(
        targetValue = if (isConnected) rawProgress else 0f,
        animationSpec = tween(durationMillis = 90),
        label = "auto_weigh_progress"
    )

    val phaseAccent = when {
        !isConnected -> palette.coralBright
        rt.phase == AutoWeighPhase.STABILIZING -> palette.amberBright
        rt.phase == AutoWeighPhase.LOCKED_WAITING_ZERO -> palette.emeraldBright
        else -> palette.tealBright
    }
    val cardBg = when {
        !isConnected -> palette.coralContainer.copy(alpha = 0.28f)
        rt.phase == AutoWeighPhase.STABILIZING -> palette.amberContainer.copy(alpha = 0.38f)
        rt.phase == AutoWeighPhase.LOCKED_WAITING_ZERO -> palette.emeraldContainer.copy(alpha = 0.50f)
        else -> palette.surfaceLow
    }

    val elapsedSec = rt.stabilizingElapsedMs / 1000.0
    val statusHeadline = when {
        !isConnected -> bleState.probingStatusText ?: "Timbangan belum terhubung"
        rt.phase == AutoWeighPhase.WAITING_FOR_LOAD ->
            "Siap — Naikkan barang ≥ ${String.format(Locale.US, "%.1f", cfg.minThresholdWeight)} kg"
        rt.phase == AutoWeighPhase.STABILIZING ->
            "Menahan stabil... ${String.format(Locale.US, "%.1f", elapsedSec)} / ${cfg.stabilityDurationSeconds}.0 dtk ($liveFormatted kg)"
        else ->
            "Tercatat${rt.lastCapturedWeightFormatted?.let { " ($it kg)" } ?: ""}! Turunkan barang ke ≤ ${String.format(Locale.US, "%.1f", cfg.zeroResetThreshold)} kg untuk ulang"
    }

    var showSettings by remember { mutableStateOf(false) }
    var customMinText by remember(cfg.minThresholdWeight) {
        mutableStateOf(
            if (cfg.minThresholdWeight % 1.0 == 0.0) cfg.minThresholdWeight.toInt().toString()
            else String.format(Locale.US, "%.1f", cfg.minThresholdWeight)
        )
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("auto_weigh_status_card"),
        color = cardBg,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.5.dp, phaseAccent)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoMode,
                        contentDescription = null,
                        tint = phaseAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "AUTO-TIMBANG OTOMATIS • TARGET #$targetCellNumber",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = phaseAccent
                        )
                        Text(
                            text = statusHeadline,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Surface(
                        color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, phaseAccent.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = if (isConnected) "$liveFormatted kg" else "--.-- kg",
                            style = NumericTypography.heroWeight,
                            color = phaseAccent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    if (!originalUnitBadge.isNullOrBlank() && isConnected) {
                        Text(
                            text = "Asli: $originalUnitBadge",
                            style = NumericTypography.badgeValue,
                            color = palette.amberBright
                        )
                    }
                }
            }

            // Animated stability linear progress bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animatedProgress)
                        .clip(RoundedCornerShape(4.dp))
                        .background(phaseAccent)
                )
            }

            // Quick inline controls: Min Berat, Tahan Diam, and expand Advanced
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.background.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, palette.border)
                    ) {
                        Text(
                            text = "Min: ${String.format(Locale.US, "%.1f", cfg.minThresholdWeight)} kg",
                            style = NumericTypography.badgeValue,
                            color = palette.tealBright,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.background.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, palette.border)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { onSetStabilityDuration((cfg.stabilityDurationSeconds - 1).coerceAtLeast(2)) },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Default.Remove, contentDescription = "Kurangi detik", modifier = Modifier.size(14.dp))
                            }
                            Text(
                                text = "Diam ${cfg.stabilityDurationSeconds} dtk",
                                style = NumericTypography.badgeValue,
                                color = palette.amberBright
                            )
                            IconButton(
                                onClick = { onSetStabilityDuration((cfg.stabilityDurationSeconds + 1).coerceAtMost(10)) },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Tambah detik", modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = { showSettings = !showSettings },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .testTag("auto_weigh_toggle_settings"),
                    border = BorderStroke(1.dp, palette.borderStrong)
                ) {
                    Text(
                        text = if (showSettings) "Tutup" else "Atur",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Icon(
                        imageVector = if (showSettings) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (!isConnected) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = if (bleState.activeScale != null) onReconnect else onOpenScaleManager,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        border = BorderStroke(1.dp, palette.teal)
                    ) {
                        Icon(Icons.Default.BluetoothSearching, contentDescription = null, tint = palette.tealBright)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (bleState.activeScale != null) "Hubungkan Ulang" else "Pilih / Scan Timbangan",
                            color = palette.tealBright,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenScaleManager,
                        modifier = Modifier.heightIn(min = 48.dp),
                        border = BorderStroke(1.dp, palette.borderStrong)
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = "Kelola Timbangan", tint = palette.tealBright)
                    }
                }
            }

            AnimatedVisibility(visible = showSettings) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizontalDivider(color = palette.border)
                    Text(
                        text = "BATAS MINIMUM BERAT (kg)",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.tealBright
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("min_weight_chips_row"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(5.0, 10.0, 25.0, 50.0, 100.0).forEach { preset ->
                            FilterChip(
                                selected = kotlin.math.abs(cfg.minThresholdWeight - preset) < 0.01,
                                onClick = { onSetMinThreshold(preset) },
                                label = {
                                    Text(
                                        text = "${preset.toInt()} kg",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.tealContainer,
                                    selectedLabelColor = palette.tealBright
                                )
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Kustom:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = customMinText,
                            onValueChange = { raw ->
                                customMinText = raw.filter { it.isDigit() || it == '.' || it == ',' }.take(6)
                            },
                            placeholder = { Text("kg", style = MaterialTheme.typography.bodySmall) },
                            suffix = { Text("kg", style = MaterialTheme.typography.labelSmall, color = palette.textMuted) },
                            singleLine = true,
                            textStyle = NumericTypography.cellValue.copy(color = MaterialTheme.colorScheme.onSurface),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier
                                .width(116.dp)
                                .testTag("custom_min_weight_input"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = palette.teal,
                                unfocusedBorderColor = palette.borderStrong
                            )
                        )
                        Button(
                            onClick = {
                                val parsed = customMinText.replace(',', '.').toDoubleOrNull()
                                if (parsed != null && parsed >= 0.1) {
                                    onSetMinThreshold(parsed)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("apply_custom_min_weight_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.teal)
                        ) {
                            Text("Pakai", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                    }

                    Text(
                        text = "TOLERANSI GOYANG (± kg)",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.amberBright
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("stability_tolerance_chips_row"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(0.0, 0.02, 0.05, 0.1, 0.2).forEach { tol ->
                            FilterChip(
                                selected = kotlin.math.abs(cfg.stabilityTolerance - tol) < 0.001,
                                onClick = { onSetTolerance(tol) },
                                label = {
                                    Text(
                                        text = if (tol == 0.0) "Persis (0)" else "±${String.format(Locale.US, "%.2f", tol)} kg",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.amberContainer,
                                    selectedLabelColor = palette.amberBright
                                )
                            )
                        }
                    }

                    Text(
                        text = "BATAS RESET NOL (Turunkan barang ≤ kg)",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.emeraldBright
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("zero_reset_chips_row"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(0.1, 0.2, 0.5, 1.0, 2.0).forEach { zeroLim ->
                            FilterChip(
                                selected = kotlin.math.abs(cfg.zeroResetThreshold - zeroLim) < 0.001,
                                onClick = { onSetZeroReset(zeroLim) },
                                label = {
                                    Text(
                                        text = "≤ ${String.format(Locale.US, "%.1f", zeroLim)} kg",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.emeraldContainer,
                                    selectedLabelColor = palette.emeraldBright
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Manual OK 3-Second Stability Lock HUD integrated inside Nota 30 & Nota 300.
 * Displays live weight (applying active round-down precision), 3.0s stability bar,
 * and unlocks bright green OK button to commit & advance to the next blank cell.
 */
@Composable
fun BluetoothWeighingTargetHud(
    bleState: BleScaleUiState,
    targetCellNumber: Int,
    stableElapsedMs: Long,
    isStableReady: Boolean,
    onConfirmOk: (formattedWeight: String) -> Unit,
    onOpenScaleManager: () -> Unit,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    val isConnected = bleState.connectionStatus == BleConnectionStatus.CONNECTED
    val weightKg = bleState.roundedLiveWeightKgForPrecision()
    val formatted = bleState.formattedLiveWeightForPrecision()
    val originalUnitBadge = bleState.liveReading?.originalUnitBadge()
    val progress = (stableElapsedMs.toFloat() / 3000f).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = if (isConnected && weightKg > 0.0) progress else 0f,
        animationSpec = tween(durationMillis = 90),
        label = "ble_stability_progress"
    )

    val okButtonColor by animateColorAsState(
        targetValue = if (isStableReady) palette.emerald else palette.surfaceHigh,
        animationSpec = tween(durationMillis = 160),
        label = "ble_ok_color"
    )

    val borderColor = when {
        isStableReady -> palette.emeraldBright
        isConnected && weightKg > 0.0 -> palette.amber
        isConnected -> palette.teal
        else -> palette.coral
    }

    val remainingSeconds = ((3000L - stableElapsedMs).coerceAtLeast(0L) / 100L) / 10.0

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("ble_target_hud"),
        color = if (isStableReady) palette.emeraldContainer.copy(alpha = 0.65f) else palette.surfaceLow,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.5.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Scale,
                        contentDescription = null,
                        tint = borderColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = if (isConnected) {
                                "MANUAL OK BLUETOOTH • TARGET #$targetCellNumber"
                            } else {
                                "TIMBANGAN BELUM TERHUBUNG"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = borderColor
                        )
                        Text(
                            text = when {
                                !isConnected -> bleState.probingStatusText
                                    ?: bleState.errorMessage
                                    ?: "Ketuk Atur / Konek untuk menyambung timbangan BLE."
                                weightKg <= 0.0 -> "Naikkan barang (> 0 kg) untuk mulai hitung stabil 3 detik"
                                isStableReady -> "Angka tenang 3 detik! Tekan OK untuk simpan & lanjut"
                                else -> "Menahan angka tetap ${String.format(Locale.US, "%.1f", remainingSeconds)} dtk lagi..."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Surface(
                        color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, borderColor.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = if (isConnected) "$formatted kg" else "--.-- kg",
                            style = NumericTypography.heroWeight,
                            color = if (isStableReady) palette.emeraldBright else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                    if (!originalUnitBadge.isNullOrBlank() && isConnected) {
                        Text(
                            text = "Asli: $originalUnitBadge",
                            style = NumericTypography.badgeValue,
                            color = palette.amberBright
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animatedProgress)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (isStableReady) palette.emeraldBright else palette.amberBright)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!isConnected) {
                    OutlinedButton(
                        onClick = if (bleState.activeScale != null) onReconnect else onOpenScaleManager,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp),
                        border = BorderStroke(1.dp, palette.teal)
                    ) {
                        Icon(Icons.Default.BluetoothSearching, contentDescription = null, tint = palette.tealBright)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (bleState.activeScale != null) "Hubungkan Ulang" else "Pilih / Scan Timbangan",
                            color = palette.tealBright,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Button(
                        onClick = { onConfirmOk(formatted) },
                        enabled = isStableReady,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .testTag("ble_confirm_ok_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = okButtonColor,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            disabledContainerColor = palette.surfaceMid,
                            disabledContentColor = palette.textMuted
                        ),
                        border = BorderStroke(
                            1.5.dp,
                            if (isStableReady) palette.emeraldBright else palette.borderStrong
                        )
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = "OK Simpan Berat")
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = when {
                                isStableReady -> "OK • Simpan $formatted kg → #${targetCellNumber + 1}"
                                weightKg <= 0.0 -> "OK (Wajib > 0 kg)"
                                else -> "OK (Tunggu ${String.format(Locale.US, "%.1f", remainingSeconds)} dtk)"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                OutlinedButton(
                    onClick = onOpenScaleManager,
                    modifier = Modifier.heightIn(min = 52.dp),
                    border = BorderStroke(1.dp, palette.borderStrong),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    Icon(Icons.Default.Tune, contentDescription = "Kelola Timbangan", tint = palette.tealBright)
                }
            }
        }
    }
}
