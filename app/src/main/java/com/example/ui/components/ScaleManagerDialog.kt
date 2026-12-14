package com.example.ui.components

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.BleConnectionStatus
import com.example.domain.BleScaleUiState
import com.example.domain.BleScaleUuids
import com.example.domain.MacAddressUtils
import com.example.domain.SavedScale
import com.example.domain.ScaleDivisorMode
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography
import java.util.UUID

/**
 * Universal BLE Weight Scale Manager Dialog (Phone & Tablet responsive):
 * - Brand-agnostic "Scan Timbangan Baru" showing all named/scale-UUID BLE devices with likely scales highlighted
 * - Side-by-side Live Raw Text vs Parsed Result calibration panel with one-tap Divisor & Reverse Digits toggle
 * - Multi-scale MAC profiles (switch in 1 tap, edit, delete) displaying auto-detected GATT UUIDs
 * - Auto-fill toggle and instant "Gunakan Berat Sekarang" button
 */
@Composable
fun ScaleManagerDialog(
    bleState: BleScaleUiState,
    hasScanPermissions: Boolean,
    hasConnectPermissions: Boolean,
    scanPermissions: Array<String>,
    connectPermissions: Array<String>,
    isBluetoothEnabled: Boolean,
    isBleSupported: Boolean,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onSwitchAndConnect: (SavedScale) -> Unit,
    onDisconnect: () -> Unit,
    onSaveScale: (
        label: String,
        macAddress: String,
        divisorMode: ScaleDivisorMode,
        reverseDigits: Boolean,
        editingId: String?
    ) -> Unit,
    onUpdateActiveCalibration: (scaleId: String, divisorMode: ScaleDivisorMode, reverseDigits: Boolean) -> Unit,
    onDeleteScale: (scaleId: String) -> Unit,
    onToggleAutoFill: (Boolean) -> Unit,
    onUseWeightNow: (String) -> Unit,
    onClearError: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    val activeScale = bleState.activeScale

    var editingScaleId by remember { mutableStateOf<String?>(null) }
    var formLabel by remember { mutableStateOf("") }
    var formMac by remember { mutableStateOf("") }
    var formDivisorMode by remember { mutableStateOf(ScaleDivisorMode.AUTO) }
    var formReverseDigits by remember { mutableStateOf(false) }
    var pendingActionAfterPerm by remember { mutableStateOf<(() -> Unit)?>(null) }

    val btEnableLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        pendingActionAfterPerm?.invoke()
        pendingActionAfterPerm = null
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (allGranted) {
            if (!isBluetoothEnabled) {
                btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } else {
                pendingActionAfterPerm?.invoke()
                pendingActionAfterPerm = null
            }
        } else {
            pendingActionAfterPerm = null
        }
    }

    fun runWithScanPermission(action: () -> Unit) {
        onClearError()
        if (!hasScanPermissions) {
            pendingActionAfterPerm = action
            permLauncher.launch(scanPermissions)
        } else if (!isBluetoothEnabled) {
            pendingActionAfterPerm = action
            btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else {
            action()
        }
    }

    fun runWithConnectPermission(action: () -> Unit) {
        onClearError()
        if (!hasConnectPermissions) {
            pendingActionAfterPerm = action
            permLauncher.launch(connectPermissions)
        } else if (!isBluetoothEnabled) {
            pendingActionAfterPerm = action
            btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else {
            action()
        }
    }

    Dialog(
        onDismissRequest = {
            onStopScan()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 640.dp)
                .heightIn(max = 780.dp),
            shape = RoundedCornerShape(20.dp),
            color = palette.surfaceLow,
            border = BorderStroke(1.dp, palette.borderStrong)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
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
                        Icon(Icons.Default.Bluetooth, contentDescription = null, tint = palette.tealBright)
                        Column {
                            Text(
                                text = "Timbangan BLE Universal",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Auto-Deteksi GATT (FFB0 • FFE0 • FFF0 • 181D • Semua Merek)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(onClick = {
                        onStopScan()
                        onDismiss()
                    }) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup")
                    }
                }

                if (!isBleSupported) {
                    Surface(
                        color = palette.coralContainer,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, palette.coral)
                    ) {
                        Text(
                            text = "Perangkat Android ini tidak memiliki dukungan hardware Bluetooth Low Energy (BLE).",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.coralBright,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                bleState.errorMessage?.let { err ->
                    Surface(
                        color = palette.coralContainer,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, palette.coral)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.coralBright,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onClearError) {
                                Text("Tutup", color = palette.coralBright)
                            }
                        }
                    }
                }

                // Live Raw vs Parsed Diagnostic & Quick-Calibration Card
                Surface(
                    color = palette.surfaceMid,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, palette.border)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeScale?.label ?: "Belum ada timbangan aktif",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                val svcShort = shortUuidSafe(bleState.activeServiceUuid)
                                val chrShort = shortUuidSafe(bleState.activeCharacteristicUuid)
                                Text(
                                    text = bleState.probingStatusText ?: buildString {
                                        append("Status: ${bleState.connectionStatus.label}")
                                        if (svcShort != null && chrShort != null) {
                                            append(" • 0x$svcShort→0x$chrShort")
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when (bleState.connectionStatus) {
                                        BleConnectionStatus.CONNECTED -> palette.emeraldBright
                                        BleConnectionStatus.CONNECTING, BleConnectionStatus.PROBING -> palette.amberBright
                                        BleConnectionStatus.ERROR -> palette.coralBright
                                        BleConnectionStatus.DISCONNECTED -> palette.textMuted
                                    }
                                )
                            }
                        }

                        // Side-by-side Live Raw Text vs Parsed Result
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, palette.border)
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = "TEKS MENTAH (RAW)",
                                        style = NumericTypography.badgeValue,
                                        color = palette.textMuted
                                    )
                                    Text(
                                        text = bleState.lastRawText.ifBlank { "Menunggu paket..." },
                                        style = NumericTypography.cellValue,
                                        color = palette.amberBright,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Surface(
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, palette.emerald.copy(alpha = 0.7f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = "HASIL TERBACA (${bleState.decimalPrecision.label.uppercase()})",
                                        style = NumericTypography.badgeValue,
                                        color = palette.emeraldBright,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (bleState.liveReading != null) {
                                            "${bleState.formattedLiveWeightForPrecision()} kg"
                                        } else {
                                            "--.-- kg"
                                        },
                                        style = NumericTypography.totalWeight,
                                        color = if (bleState.connectionStatus == BleConnectionStatus.CONNECTED) {
                                            palette.emeraldBright
                                        } else {
                                            palette.textMuted
                                        }
                                    )
                                    bleState.liveReading?.originalUnitBadge()?.let { orig ->
                                        Text(
                                            text = "Konversi dari $orig",
                                            style = NumericTypography.badgeValue,
                                            color = palette.tealBright
                                        )
                                    }
                                }
                            }
                        }

                        // One-Tap Live Calibration for Active Scale (Divisor + Reverse Digits)
                        if (activeScale != null) {
                            Text(
                                text = "KALIBRASI CEPAT (${activeScale.label.uppercase()})",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.tealBright
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ScaleDivisorMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = activeScale.divisorMode == mode,
                                        onClick = {
                                            onUpdateActiveCalibration(
                                                activeScale.id,
                                                mode,
                                                activeScale.reverseDigits
                                            )
                                        },
                                        label = {
                                            Text(
                                                mode.label,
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
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = palette.amberBright, modifier = Modifier.size(18.dp))
                                    Column {
                                        Text(
                                            text = "Balik Urutan Digit (Reverse)",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Untuk indikator A12E / XK3190 (mis. \"05.51=\" → 15.50)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Switch(
                                    checked = activeScale.reverseDigits,
                                    onCheckedChange = { rev ->
                                        onUpdateActiveCalibration(activeScale.id, activeScale.divisorMode, rev)
                                    },
                                    modifier = Modifier.testTag("ble_active_reverse_switch"),
                                    colors = SwitchDefaults.colors(checkedTrackColor = palette.amber)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Auto-Isi ke Kolom Target",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Tampilkan angka timbangan langsung di kotak target aktif.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = bleState.autoFillEnabled,
                                onCheckedChange = onToggleAutoFill,
                                colors = SwitchDefaults.colors(checkedTrackColor = palette.emerald)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    if (bleState.liveReading == null) return@Button
                                    onUseWeightNow(bleState.formattedLiveWeightForPrecision())
                                    onDismiss()
                                },
                                enabled = bleState.connectionStatus == BleConnectionStatus.CONNECTED && bleState.liveReading != null,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("ble_use_weight_button"),
                                colors = ButtonDefaults.buttonColors(containerColor = palette.emerald)
                            ) {
                                Text("Gunakan Berat Sekarang", fontWeight = FontWeight.Bold)
                            }
                            if (bleState.connectionStatus == BleConnectionStatus.CONNECTED ||
                                bleState.connectionStatus == BleConnectionStatus.CONNECTING ||
                                bleState.connectionStatus == BleConnectionStatus.PROBING
                            ) {
                                OutlinedButton(
                                    onClick = onDisconnect,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    border = BorderStroke(1.dp, palette.coral)
                                ) {
                                    Text("Putus", color = palette.coralBright)
                                }
                            }
                        }
                    }
                }

                // Saved Scales List
                Text(
                    text = "TIMBANGAN TERSIMPAN (${bleState.savedScales.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.tealBright
                )

                if (bleState.savedScales.isEmpty()) {
                    Surface(
                        color = palette.surfaceMid,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.border)
                    ) {
                        Text(
                            text = "Belum ada timbangan tersimpan. Gunakan Scan Timbangan Baru atau masukkan alamat MAC secara manual di bawah.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        bleState.savedScales.forEach { scale ->
                            val isActive = scale.id == activeScale?.id
                            val isThisConnected = isActive && bleState.connectionStatus == BleConnectionStatus.CONNECTED
                            val isThisBusy = isActive && (
                                bleState.connectionStatus == BleConnectionStatus.CONNECTING ||
                                    bleState.connectionStatus == BleConnectionStatus.PROBING
                                )
                            val savedSvcShort = shortUuidSafe(scale.serviceUuid)
                            val savedChrShort = shortUuidSafe(scale.notifyCharacteristicUuid)

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        runWithConnectPermission {
                                            onSwitchAndConnect(scale)
                                        }
                                    },
                                color = if (isActive) palette.tealContainer.copy(alpha = 0.45f) else palette.surfaceMid,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(
                                    1.dp,
                                    when {
                                        isThisConnected -> palette.emeraldBright
                                        isActive -> palette.teal
                                        else -> palette.border
                                    }
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = scale.label,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                            if (isThisConnected) {
                                                Text("AKTIF", style = NumericTypography.badgeValue, color = palette.emeraldBright)
                                            } else if (isThisBusy) {
                                                Text("PROSES...", style = NumericTypography.badgeValue, color = palette.amberBright)
                                            }
                                            if (scale.reverseDigits) {
                                                Text("REV", style = NumericTypography.badgeValue, color = palette.amberBright)
                                            }
                                        }
                                        Text(
                                            text = buildString {
                                                append(scale.macAddress)
                                                append(" • ")
                                                append(scale.divisorMode.shortLabel)
                                                if (savedSvcShort != null && savedChrShort != null) {
                                                    append(" • 0x$savedSvcShort/0x$savedChrShort")
                                                }
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row {
                                        IconButton(onClick = {
                                            editingScaleId = scale.id
                                            formLabel = scale.label
                                            formMac = scale.macAddress
                                            formDivisorMode = scale.divisorMode
                                            formReverseDigits = scale.reverseDigits
                                        }) {
                                            Icon(Icons.Default.Edit, contentDescription = "Edit Timbangan", tint = palette.amberBright)
                                        }
                                        IconButton(onClick = {
                                            if (editingScaleId == scale.id) {
                                                editingScaleId = null
                                                formLabel = ""
                                                formMac = ""
                                                formDivisorMode = ScaleDivisorMode.AUTO
                                                formReverseDigits = false
                                            }
                                            onDeleteScale(scale.id)
                                        }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Hapus Timbangan", tint = palette.coralBright)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = palette.border)

                // Universal Brand-Agnostic BLE Scanner Section
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SCAN TIMBANGAN BARU (SEMUA MEREK)",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.emeraldBright
                        )
                        Text(
                            text = "Menampilkan semua perangkat BLE sekitar • Kandidat timbangan di atas",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (bleState.isScanning) {
                                onStopScan()
                            } else {
                                runWithScanPermission { onStartScan() }
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("ble_scan_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (bleState.isScanning) palette.amberContainer else palette.emeraldContainer,
                            contentColor = if (bleState.isScanning) palette.amberBright else palette.emeraldBright
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (bleState.isScanning) palette.amber else palette.emerald
                        )
                    ) {
                        if (bleState.isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = palette.amberBright
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Stop")
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Scan")
                        }
                    }
                }

                if (bleState.discoveredDevices.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        bleState.discoveredDevices.forEach { dev ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        editingScaleId = null
                                        formMac = dev.macAddress
                                        if (formLabel.isBlank()) {
                                            formLabel = if (dev.isLikelyScale) {
                                                dev.name.take(30)
                                            } else {
                                                "Timbangan ${bleState.savedScales.size + 1}"
                                            }
                                        }
                                    },
                                color = if (dev.isLikelyScale) palette.emeraldContainer.copy(alpha = 0.45f) else palette.surfaceMid,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, if (dev.isLikelyScale) palette.emerald else palette.border)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = dev.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (dev.isLikelyScale) {
                                                Text(
                                                    text = if (dev.isBleSeriaPort) "ALEXA TM2" else "TIMBANGAN",
                                                    style = NumericTypography.badgeValue,
                                                    color = palette.emeraldBright
                                                )
                                            }
                                        }
                                        val advTag = dev.advertisedServiceUuids
                                            .mapNotNull { shortUuidSafe(it) }
                                            .take(2)
                                            .joinToString(",") { "0x$it" }
                                        Text(
                                            text = buildString {
                                                append("${dev.macAddress} • ${dev.rssi} dBm")
                                                if (advTag.isNotBlank()) append(" • $advTag")
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(onClick = {
                                        val autoLabel = formLabel.ifBlank {
                                            dev.name.ifBlank { "Timbangan ${bleState.savedScales.size + 1}" }.take(32)
                                        }
                                        runWithConnectPermission {
                                            onStopScan()
                                            onSaveScale(
                                                autoLabel,
                                                dev.macAddress,
                                                ScaleDivisorMode.AUTO,
                                                false,
                                                null
                                            )
                                        }
                                    }) {
                                        Text("Simpan", color = palette.emeraldBright, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = palette.border)

                // Manual MAC Address Entry / Edit Form
                Text(
                    text = if (editingScaleId == null) "TAMBAH TIMBANGAN MANUAL (MAC)" else "EDIT PROFIL TIMBANGAN",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.amberBright
                )

                OutlinedTextField(
                    value = formLabel,
                    onValueChange = { formLabel = it.take(40) },
                    label = { Text("Nama Timbangan (cth: Timbangan 1 / A12E)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ble_scale_label_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.teal,
                        unfocusedBorderColor = palette.borderStrong
                    )
                )

                val macValid = MacAddressUtils.isValidMac(formMac)
                OutlinedTextField(
                    value = formMac,
                    onValueChange = { raw -> formMac = MacAddressUtils.formatMacInput(raw) },
                    label = { Text("Alamat MAC (cth: 97:02:02:27:12:23)") },
                    placeholder = { Text("97:02:02:27:12:23") },
                    supportingText = {
                        Text(
                            text = when {
                                formMac.isEmpty() -> "Ketik 12 karakter heksadesimal, tanda ':' otomatis terisi."
                                macValid -> "Format MAC valid"
                                else -> "Masukkan 12 karakter heksadesimal (XX:XX:XX:XX:XX:XX)"
                            },
                            color = if (macValid) palette.emeraldBright else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ble_scale_mac_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = if (macValid) palette.emerald else palette.amber,
                        unfocusedBorderColor = palette.borderStrong
                    )
                )

                Text(
                    text = "Format Pembagi Berat",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ScaleDivisorMode.entries.forEach { mode ->
                        FilterChip(
                            selected = formDivisorMode == mode,
                            onClick = { formDivisorMode = mode },
                            label = {
                                Text(
                                    mode.label,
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
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Balik Urutan Digit (Reverse — A12E / XK3190)",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = formReverseDigits,
                        onCheckedChange = { formReverseDigits = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = palette.amber)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (editingScaleId != null) {
                        OutlinedButton(
                            onClick = {
                                editingScaleId = null
                                formLabel = ""
                                formMac = ""
                                formDivisorMode = ScaleDivisorMode.AUTO
                                formReverseDigits = false
                            },
                            modifier = Modifier.heightIn(min = 50.dp)
                        ) {
                            Text("Batal Edit")
                        }
                    }
                    Button(
                        onClick = {
                            val labelToSave = formLabel.trim().ifBlank {
                                "Timbangan ${bleState.savedScales.size + 1}"
                            }
                            runWithConnectPermission {
                                onStopScan()
                                onSaveScale(
                                    labelToSave,
                                    formMac,
                                    formDivisorMode,
                                    formReverseDigits,
                                    editingScaleId
                                )
                                editingScaleId = null
                                formLabel = ""
                                formMac = ""
                                formDivisorMode = ScaleDivisorMode.AUTO
                                formReverseDigits = false
                            }
                        },
                        enabled = macValid,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("ble_save_scale_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.emerald)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (editingScaleId == null) "Simpan & Hubungkan" else "Simpan Perubahan",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

private fun shortUuidSafe(uuidString: String?): String? {
    if (uuidString.isNullOrBlank()) return null
    return try {
        BleScaleUuids.shortUuidHex(UUID.fromString(uuidString))
    } catch (_: Exception) {
        null
    }
}
