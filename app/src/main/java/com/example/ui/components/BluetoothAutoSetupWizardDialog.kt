package com.example.ui.components

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Scale
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.BleConnectionStatus
import com.example.domain.BleDiscoveredDevice
import com.example.domain.BleScaleUiState
import com.example.domain.SavedScale
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography
import kotlinx.coroutines.delay
import java.util.Locale

private enum class AutoSetupWizardPhase {
    PREPARE_PROMPT,
    VERIFYING_SAVED,
    AUTO_SCANNING,
    VERIFYING_CANDIDATE,
    MANUAL_PICK,
    READY
}

private const val SCAN_WINDOW_MS = 5_000L
private const val RSSI_SETTLE_MS = 1_500L
private const val VERIFY_WEIGHT_TIMEOUT_MS = 10_000L
private const val ERROR_GRACE_MS = 700L

/**
 * Selects the closest untried BLE candidate:
 * 1. Prioritizes likely weight scales (name/UUID match) with strongest RSSI (closest signal).
 * 2. Falls back to the strongest RSSI among all discovered BLE devices.
 */
private fun pickClosestUntriedCandidate(
    devices: List<BleDiscoveredDevice>,
    excludedMacs: Set<String>
): BleDiscoveredDevice? {
    return devices
        .filter { it.macAddress.uppercase(Locale.US) !in excludedMacs }
        .sortedWith(
            compareByDescending<BleDiscoveredDevice> { it.isLikelyScale }
                .thenByDescending { it.rssi }
        )
        .firstOrNull()
}

/**
 * Guided Bluetooth Auto-Setup Wizard shown when tapping "Mode Bluetooth" while disconnected:
 * 1. Instructs user to power on scale & place a load (> 0 kg), starts after tapping "Mulai".
 * 2. Tries saved scale first (10s verification for > 0 kg); if it fails, auto-deletes saved & scans.
 * 3. Runs 5s auto-scan and auto-picks closest signal (likely scale priority, strongest RSSI fallback).
 *    If 5s elapses with no devices found, switches to Manual Pick.
 * 4. Saves & connects chosen device, verifies weight > 0 kg within 10s. If not read, auto-deletes,
 *    skips failed MAC for current pass, re-scans and auto-picks next closest signal continuously.
 * 5. Once > 0 kg is verified, auto-closes and returns straight to the originating weighing screen.
 */
@Composable
fun BluetoothAutoSetupWizardDialog(
    bleState: BleScaleUiState,
    hasScanPermissions: () -> Boolean,
    hasConnectPermissions: () -> Boolean,
    scanPermissions: Array<String>,
    isBluetoothEnabled: () -> Boolean,
    isBleSupported: Boolean,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnectActiveScale: () -> Unit,
    onSaveAndConnectCandidate: (BleDiscoveredDevice) -> Unit,
    onRemoveFailedScale: (scaleId: String?, macAddress: String?) -> Unit,
    onClearError: () -> Unit,
    onOpenFullScaleManager: () -> Unit,
    onReadyToWeigh: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    val haptics = LocalHapticFeedback.current
    val latestBleState by rememberUpdatedState(bleState)

    var phase by remember { mutableStateOf(AutoSetupWizardPhase.PREPARE_PROMPT) }
    var cycleNonce by remember { mutableIntStateOf(0) }
    var retryPassCount by remember { mutableIntStateOf(1) }
    var triedFailedMacs by remember { mutableStateOf<Set<String>>(emptySet()) }

    var verifyingScaleId by remember { mutableStateOf<String?>(null) }
    var verifyingLabel by remember { mutableStateOf("") }
    var verifyingMac by remember { mutableStateOf("") }
    var verificationStartedAtMs by remember { mutableLongStateOf(0L) }

    var scanElapsedMs by remember { mutableLongStateOf(0L) }
    var verifyElapsedMs by remember { mutableLongStateOf(0L) }
    var transitionBanner by remember { mutableStateOf<String?>(null) }
    var permissionWarning by remember { mutableStateOf<String?>(null) }

    var readyWeightText by remember { mutableStateOf("") }
    var readyScaleLabel by remember { mutableStateOf("") }

    var pendingStartAfterPerm by remember { mutableStateOf(false) }

    fun beginAutoScan(banner: String? = null) {
        onClearError()
        transitionBanner = banner
        scanElapsedMs = 0L
        cycleNonce++
        phase = AutoSetupWizardPhase.AUTO_SCANNING
        onStartScan()
    }

    fun beginSavedScaleVerification(saved: SavedScale) {
        onClearError()
        onStopScan()
        verifyingScaleId = saved.id
        verifyingLabel = saved.label
        verifyingMac = saved.macAddress.uppercase(Locale.US)
        verificationStartedAtMs = System.currentTimeMillis()
        verifyElapsedMs = 0L
        transitionBanner = "Mencoba timbangan tersimpan terlebih dahulu..."
        cycleNonce++
        phase = AutoSetupWizardPhase.VERIFYING_SAVED
        onConnectActiveScale()
    }

    fun beginCandidateVerification(device: BleDiscoveredDevice, banner: String? = null) {
        onClearError()
        onStopScan()
        verifyingScaleId = null
        verifyingLabel = device.name.ifBlank { "Timbangan BLE" }
        verifyingMac = device.macAddress.uppercase(Locale.US)
        verificationStartedAtMs = System.currentTimeMillis()
        verifyElapsedMs = 0L
        transitionBanner = banner
        cycleNonce++
        phase = AutoSetupWizardPhase.VERIFYING_CANDIDATE
        onSaveAndConnectCandidate(device)
    }

    fun startWizardAfterReadyPermissions() {
        permissionWarning = null
        val saved = latestBleState.activeScale
        if (saved != null) {
            beginSavedScaleVerification(saved)
        } else {
            beginAutoScan("Memindai timbangan terdekat...")
        }
    }

    val btEnableLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (pendingStartAfterPerm) {
            pendingStartAfterPerm = false
            if (isBluetoothEnabled()) {
                startWizardAfterReadyPermissions()
            } else {
                permissionWarning = "Bluetooth masih mati. Nyalakan Bluetooth untuk melanjutkan."
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.all { it }
        if (granted && pendingStartAfterPerm) {
            if (!isBluetoothEnabled()) {
                btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } else {
                pendingStartAfterPerm = false
                startWizardAfterReadyPermissions()
            }
        } else {
            pendingStartAfterPerm = false
            permissionWarning = "Izin Bluetooth/Perangkat Terdekat diperlukan untuk scan otomatis."
        }
    }

    fun launchWizardFlow() {
        permissionWarning = null
        if (!isBleSupported) {
            permissionWarning = "Perangkat ini tidak mendukung Bluetooth Low Energy (BLE)."
            return
        }
        val needsPerm = !hasScanPermissions() || !hasConnectPermissions()
        if (needsPerm && scanPermissions.isNotEmpty()) {
            pendingStartAfterPerm = true
            permLauncher.launch(scanPermissions)
        } else if (!isBluetoothEnabled()) {
            pendingStartAfterPerm = true
            btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else {
            startWizardAfterReadyPermissions()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onStopScan()
        }
    }

    // Auto-Scan 5-second controller: settles RSSI briefly (1.5s), auto-picks closest untried device,
    // or falls back to Manual Pick if 5 seconds elapse with no devices found.
    LaunchedEffect(phase, cycleNonce) {
        if (phase != AutoSetupWizardPhase.AUTO_SCANNING) return@LaunchedEffect
        val startMono = SystemClock.elapsedRealtime()
        scanElapsedMs = 0L

        while (phase == AutoSetupWizardPhase.AUTO_SCANNING) {
            val elapsed = (SystemClock.elapsedRealtime() - startMono).coerceAtLeast(0L)
            scanElapsedMs = elapsed.coerceAtMost(SCAN_WINDOW_MS)

            val discovered = latestBleState.discoveredDevices
            val untried = pickClosestUntriedCandidate(discovered, triedFailedMacs)

            if (untried != null && elapsed >= RSSI_SETTLE_MS) {
                beginCandidateVerification(
                    device = untried,
                    banner = "Sinyal terdekat dipilih: ${untried.name} (${untried.rssi} dBm)"
                )
                return@LaunchedEffect
            }

            if (elapsed >= SCAN_WINDOW_MS) {
                if (untried != null) {
                    beginCandidateVerification(
                        device = untried,
                        banner = "Sinyal terdekat dipilih: ${untried.name} (${untried.rssi} dBm)"
                    )
                    return@LaunchedEffect
                }
                if (discovered.isNotEmpty() && triedFailedMacs.isNotEmpty()) {
                    // All nearby devices were tried in this pass; reset exclusion list for next pass
                    triedFailedMacs = emptySet()
                    retryPassCount++
                    val freshPick = pickClosestUntriedCandidate(discovered, emptySet())
                    if (freshPick != null) {
                        beginCandidateVerification(
                            device = freshPick,
                            banner = "Putaran #$retryPassCount: mencoba ulang sinyal terdekat (${freshPick.name})..."
                        )
                        return@LaunchedEffect
                    }
                }
                // 5 seconds elapsed and no BLE devices found -> let user pick manually
                onStopScan()
                transitionBanner = "5 detik belum ditemukan timbangan sekitar. Silakan pilih sendiri atau scan ulang."
                phase = AutoSetupWizardPhase.MANUAL_PICK
                return@LaunchedEffect
            }

            delay(100L)
        }
    }

    // 10-second weight > 0 kg verification watchdog for both saved scale and auto-picked candidates
    LaunchedEffect(phase, cycleNonce) {
        if (phase != AutoSetupWizardPhase.VERIFYING_SAVED &&
            phase != AutoSetupWizardPhase.VERIFYING_CANDIDATE
        ) return@LaunchedEffect

        val startMono = SystemClock.elapsedRealtime()
        verifyElapsedMs = 0L

        while (phase == AutoSetupWizardPhase.VERIFYING_SAVED ||
            phase == AutoSetupWizardPhase.VERIFYING_CANDIDATE
        ) {
            val elapsed = (SystemClock.elapsedRealtime() - startMono).coerceAtLeast(0L)
            verifyElapsedMs = elapsed.coerceAtMost(VERIFY_WEIGHT_TIMEOUT_MS)

            val state = latestBleState
            val reading = state.liveReading
            val isConnected = state.connectionStatus == BleConnectionStatus.CONNECTED
            val isFresh = reading != null && reading.timestampMillis >= verificationStartedAtMs
            val isPositiveWeight = reading != null && reading.weightKg > 0.0

            if (isConnected && isFresh && isPositiveWeight) {
                readyWeightText = state.formattedLiveWeightForPrecision()
                readyScaleLabel = state.activeScale?.label ?: verifyingLabel
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                phase = AutoSetupWizardPhase.READY
                return@LaunchedEffect
            }

            val hitError = elapsed >= ERROR_GRACE_MS && state.connectionStatus == BleConnectionStatus.ERROR
            val timedOut = elapsed >= VERIFY_WEIGHT_TIMEOUT_MS

            if (hitError || timedOut) {
                val failedMac = verifyingMac.uppercase(Locale.US)
                val failedId = verifyingScaleId ?: state.activeScale
                    ?.takeIf { it.macAddress.equals(failedMac, ignoreCase = true) }
                    ?.id
                onRemoveFailedScale(failedId, failedMac)
                if (failedMac.isNotBlank()) {
                    triedFailedMacs = triedFailedMacs + failedMac
                }
                val reason = if (hitError) {
                    "Gagal konek ke $verifyingLabel"
                } else {
                    "Berat > 0 kg belum terbaca dalam 10 dtk dari $verifyingLabel"
                }
                transitionBanner = "$reason • Dihapus otomatis, memindai ulang..."
                delay(450L)
                if (phase == AutoSetupWizardPhase.VERIFYING_SAVED ||
                    phase == AutoSetupWizardPhase.VERIFYING_CANDIDATE
                ) {
                    beginAutoScan(transitionBanner)
                }
                return@LaunchedEffect
            }

            delay(100L)
        }
    }

    // Auto-close and return straight back to originating weighing screen once READY
    LaunchedEffect(phase) {
        if (phase == AutoSetupWizardPhase.READY) {
            delay(700L)
            onReadyToWeigh()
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
                .fillMaxWidth(0.94f)
                .widthIn(max = 520.dp)
                .heightIn(max = 720.dp)
                .testTag("ble_auto_setup_wizard_dialog"),
            shape = RoundedCornerShape(20.dp),
            color = palette.surfaceLow,
            border = BorderStroke(
                1.5.dp,
                when (phase) {
                    AutoSetupWizardPhase.READY -> palette.emeraldBright
                    AutoSetupWizardPhase.VERIFYING_SAVED, AutoSetupWizardPhase.VERIFYING_CANDIDATE -> palette.amber
                    else -> palette.teal
                }
            )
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
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            color = when (phase) {
                                AutoSetupWizardPhase.READY -> palette.emeraldContainer
                                AutoSetupWizardPhase.VERIFYING_SAVED, AutoSetupWizardPhase.VERIFYING_CANDIDATE -> palette.amberContainer
                                else -> palette.tealContainer
                            },
                            shape = CircleShape,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = when (phase) {
                                        AutoSetupWizardPhase.READY -> Icons.Default.BluetoothConnected
                                        AutoSetupWizardPhase.AUTO_SCANNING -> Icons.Default.BluetoothSearching
                                        else -> Icons.Default.Bluetooth
                                    },
                                    contentDescription = null,
                                    tint = when (phase) {
                                        AutoSetupWizardPhase.READY -> palette.emeraldBright
                                        AutoSetupWizardPhase.VERIFYING_SAVED, AutoSetupWizardPhase.VERIFYING_CANDIDATE -> palette.amberBright
                                        else -> palette.tealBright
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "Mode Bluetooth Otomatis",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = when (phase) {
                                    AutoSetupWizardPhase.PREPARE_PROMPT -> "Langkah persiapan sebelum konek"
                                    AutoSetupWizardPhase.VERIFYING_SAVED -> "Memeriksa timbangan tersimpan"
                                    AutoSetupWizardPhase.AUTO_SCANNING -> "Auto-scan & pilih sinyal terdekat"
                                    AutoSetupWizardPhase.VERIFYING_CANDIDATE -> "Verifikasi angka berat > 0 kg"
                                    AutoSetupWizardPhase.MANUAL_PICK -> "Pilih perangkat secara manual"
                                    AutoSetupWizardPhase.READY -> "Siap pakai — kembali ke penimbangan"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            onStopScan()
                            onDismiss()
                        },
                        modifier = Modifier.testTag("ble_wizard_close_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup")
                    }
                }

                permissionWarning?.let { warn ->
                    Surface(
                        color = palette.coralContainer,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, palette.coral)
                    ) {
                        Text(
                            text = warn,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.coralBright,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                AnimatedContent(
                    targetState = phase,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                    label = "ble_wizard_phase"
                ) { currentPhase ->
                    when (currentPhase) {
                        AutoSetupWizardPhase.PREPARE_PROMPT -> {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Surface(
                                    color = palette.surfaceMid,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, palette.borderStrong)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        WizardStepInstructionRow(
                                            stepNumber = "1",
                                            icon = Icons.Default.PowerSettingsNew,
                                            accent = palette.tealBright,
                                            title = "Nyalakan Timbangan Dulu",
                                            subtitle = "Pastikan indikator Bluetooth timbangan aktif dan berada dekat HP/tablet."
                                        )
                                        HorizontalDivider(color = palette.border)
                                        WizardStepInstructionRow(
                                            stepNumber = "2",
                                            icon = Icons.Default.Scale,
                                            accent = palette.amberBright,
                                            title = "Langsung Naikkan Beban",
                                            subtitle = "Letakkan barang (> 0 kg) di atas timbangan agar aplikasi bisa langsung memastikan angka terbaca otomatis."
                                        )
                                    }
                                }

                                bleState.activeScale?.let { saved ->
                                    Surface(
                                        color = palette.tealContainer.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, palette.teal.copy(alpha = 0.6f))
                                    ) {
                                        Text(
                                            text = "Timbangan tersimpan '${saved.label}' akan dicoba dulu. Jika gagal baca > 0 kg, otomatis dihapus lalu auto-scan timbangan terdekat.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.tealBright,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }

                                Button(
                                    onClick = { launchWizardFlow() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                        .testTag("ble_wizard_start_button"),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.emerald,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                ) {
                                    Icon(Icons.Default.BluetoothSearching, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Mulai Konek & Auto-Scan",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(
                                        onClick = {
                                            onStopScan()
                                            onOpenFullScaleManager()
                                        },
                                        modifier = Modifier.testTag("ble_wizard_open_manual_manager")
                                    ) {
                                        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.tealBright)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Kelola / Input MAC", color = palette.tealBright)
                                    }
                                    TextButton(onClick = {
                                        onStopScan()
                                        onDismiss()
                                    }) {
                                        Text("Batal", color = palette.textMuted)
                                    }
                                }
                            }
                        }

                        AutoSetupWizardPhase.AUTO_SCANNING -> {
                            val remainingSec = ((SCAN_WINDOW_MS - scanElapsedMs).coerceAtLeast(0L) + 999L) / 1000L
                            val progress by animateFloatAsState(
                                targetValue = (scanElapsedMs.toFloat() / SCAN_WINDOW_MS.toFloat()).coerceIn(0f, 1f),
                                animationSpec = tween(90),
                                label = "scan_progress"
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                transitionBanner?.let { msg ->
                                    Surface(
                                        color = palette.amberContainer.copy(alpha = 0.4f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, palette.amber.copy(alpha = 0.7f))
                                    ) {
                                        Text(
                                            text = msg,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.amberBright,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }

                                Surface(
                                    color = palette.surfaceMid,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, palette.teal)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(22.dp),
                                                strokeWidth = 2.5.dp,
                                                color = palette.tealBright
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "Memindai Sinyal Terdekat...",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = palette.tealBright
                                                )
                                                Text(
                                                    text = "Otomatis memilih kandidat timbangan terkuat • Pilih manual dalam ${remainingSec} dtk jika kosong",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                text = "${remainingSec}s",
                                                style = NumericTypography.totalWeight,
                                                color = palette.tealBright
                                            )
                                        }

                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(7.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.6f))
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxHeight()
                                                    .fillMaxWidth(progress)
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(palette.tealBright)
                                            )
                                        }
                                    }
                                }

                                if (bleState.discoveredDevices.isNotEmpty()) {
                                    Text(
                                        text = "TERDETEKSI SEKITAR (${bleState.discoveredDevices.size}) — KETUK UNTUK PILIH LANGSUNG",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.emeraldBright
                                    )
                                    DiscoveredCandidateList(
                                        devices = bleState.discoveredDevices,
                                        triedFailedMacs = triedFailedMacs,
                                        onSelectDevice = { dev ->
                                            beginCandidateVerification(
                                                device = dev,
                                                banner = "Dipilih manual: ${dev.name}"
                                            )
                                        }
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            onStopScan()
                                            phase = AutoSetupWizardPhase.MANUAL_PICK
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("ble_wizard_switch_manual_button"),
                                        border = BorderStroke(1.dp, palette.borderStrong)
                                    ) {
                                        Text("Pilih Sendiri")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            onStopScan()
                                            onDismiss()
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                        border = BorderStroke(1.dp, palette.coral)
                                    ) {
                                        Text("Batal", color = palette.coralBright)
                                    }
                                }
                            }
                        }

                        AutoSetupWizardPhase.VERIFYING_SAVED,
                        AutoSetupWizardPhase.VERIFYING_CANDIDATE -> {
                            val remainingSec = ((VERIFY_WEIGHT_TIMEOUT_MS - verifyElapsedMs).coerceAtLeast(0L) + 999L) / 1000L
                            val progress by animateFloatAsState(
                                targetValue = (verifyElapsedMs.toFloat() / VERIFY_WEIGHT_TIMEOUT_MS.toFloat()).coerceIn(0f, 1f),
                                animationSpec = tween(90),
                                label = "verify_progress"
                            )
                            val liveFormatted = if (bleState.liveReading != null) {
                                "${bleState.formattedLiveWeightForPrecision()} kg"
                            } else {
                                "--.- kg"
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                transitionBanner?.let { msg ->
                                    Surface(
                                        color = palette.tealContainer.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, palette.teal.copy(alpha = 0.6f))
                                    ) {
                                        Text(
                                            text = msg,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.tealBright,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }

                                Surface(
                                    color = palette.surfaceMid,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, palette.amber)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = verifyingLabel.ifBlank { "Menghubungkan..." },
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = bleState.probingStatusText
                                                        ?: "${bleState.connectionStatus.label} • $verifyingMac",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = palette.amberBright,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Surface(
                                                color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                                                shape = RoundedCornerShape(10.dp),
                                                border = BorderStroke(1.dp, palette.amber.copy(alpha = 0.6f))
                                            ) {
                                                Text(
                                                    text = liveFormatted,
                                                    style = NumericTypography.totalWeight,
                                                    color = palette.amberBright,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                )
                                            }
                                        }

                                        Text(
                                            text = if (bleState.connectionStatus == BleConnectionStatus.CONNECTED) {
                                                "Terhubung! Menunggu angka berat > 0 kg (pastikan beban sudah naik) • Sisa ${remainingSec} dtk"
                                            } else {
                                                "Menyambung & cek angka > 0 kg... Sisa ${remainingSec} dtk sebelum otomatis hapus & scan ulang"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )

                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(7.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.6f))
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxHeight()
                                                    .fillMaxWidth(progress)
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(palette.amberBright)
                                            )
                                        }

                                        if (bleState.lastRawText.isNotBlank()) {
                                            Text(
                                                text = "RAW: ${bleState.lastRawText}",
                                                style = NumericTypography.badgeValue,
                                                color = palette.textMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            val failedMac = verifyingMac.uppercase(Locale.US)
                                            val failedId = verifyingScaleId ?: bleState.activeScale
                                                ?.takeIf { it.macAddress.equals(failedMac, ignoreCase = true) }
                                                ?.id
                                            onRemoveFailedScale(failedId, failedMac)
                                            if (failedMac.isNotBlank()) {
                                                triedFailedMacs = triedFailedMacs + failedMac
                                            }
                                            phase = AutoSetupWizardPhase.MANUAL_PICK
                                            onStartScan()
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("ble_wizard_verify_manual_pick"),
                                        border = BorderStroke(1.dp, palette.borderStrong)
                                    ) {
                                        Text("Pilih Sendiri")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            onStopScan()
                                            onDismiss()
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                        border = BorderStroke(1.dp, palette.coral)
                                    ) {
                                        Text("Batal", color = palette.coralBright)
                                    }
                                }
                            }
                        }

                        AutoSetupWizardPhase.MANUAL_PICK -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                transitionBanner?.let { msg ->
                                    Surface(
                                        color = palette.amberContainer.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, palette.amber.copy(alpha = 0.65f))
                                    ) {
                                        Text(
                                            text = msg,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.amberBright,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            triedFailedMacs = emptySet()
                                            beginAutoScan("Memindai ulang sinyal terdekat...")
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("ble_wizard_rescan_auto_button"),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.tealContainer,
                                            contentColor = palette.tealBright
                                        ),
                                        border = BorderStroke(1.dp, palette.teal)
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Auto-Scan Ulang", fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            onStopScan()
                                            onOpenFullScaleManager()
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("ble_wizard_manual_mac_button"),
                                        border = BorderStroke(1.dp, palette.borderStrong),
                                        contentPadding = PaddingValues(horizontal = 12.dp)
                                    ) {
                                        Icon(Icons.Default.Tune, contentDescription = "Input MAC Manual", modifier = Modifier.size(18.dp), tint = palette.tealBright)
                                        Spacer(Modifier.width(4.dp))
                                        Text("MAC")
                                    }
                                }

                                if (bleState.discoveredDevices.isEmpty()) {
                                    Surface(
                                        color = palette.surfaceMid,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, palette.border)
                                    ) {
                                        Text(
                                            text = "Belum ada perangkat Bluetooth terdeteksi. Pastikan timbangan menyala, beban sudah naik, lalu tekan Auto-Scan Ulang atau masukkan MAC manual.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(12.dp)
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "PILIH PERANGKAT TIMBANGAN (${bleState.discoveredDevices.size})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.emeraldBright
                                    )
                                    DiscoveredCandidateList(
                                        devices = bleState.discoveredDevices,
                                        triedFailedMacs = triedFailedMacs,
                                        onSelectDevice = { dev ->
                                            beginCandidateVerification(
                                                device = dev,
                                                banner = "Menghubungkan & cek > 0 kg: ${dev.name}"
                                            )
                                        }
                                    )
                                }
                            }
                        }

                        AutoSetupWizardPhase.READY -> {
                            Surface(
                                color = palette.emeraldContainer.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.5.dp, palette.emeraldBright)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(18.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Siap Pakai",
                                        tint = palette.emeraldBright,
                                        modifier = Modifier.size(44.dp)
                                    )
                                    Text(
                                        text = "Timbangan Siap Pakai!",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.emeraldBright
                                    )
                                    Text(
                                        text = "$readyScaleLabel • Terbaca $readyWeightText kg",
                                        style = NumericTypography.totalWeight,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Kembali otomatis ke catatan penimbangan...",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WizardStepInstructionRow(
    stepNumber: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: androidx.compose.ui.graphics.Color,
    title: String,
    subtitle: String
) {
    val palette = LocalIndustrialPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Surface(
            color = accent.copy(alpha = 0.16f),
            shape = CircleShape,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
            modifier = Modifier.size(36.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "$stepNumber. $title",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted
            )
        }
    }
}

@Composable
private fun DiscoveredCandidateList(
    devices: List<BleDiscoveredDevice>,
    triedFailedMacs: Set<String>,
    onSelectDevice: (BleDiscoveredDevice) -> Unit
) {
    val palette = LocalIndustrialPalette.current
    val sorted = remember(devices) {
        devices.sortedWith(
            compareByDescending<BleDiscoveredDevice> { it.isLikelyScale }
                .thenByDescending { it.rssi }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        sorted.take(8).forEach { dev ->
            val alreadyFailed = dev.macAddress.uppercase(Locale.US) in triedFailedMacs
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelectDevice(dev) },
                color = when {
                    alreadyFailed -> palette.surfaceMid.copy(alpha = 0.65f)
                    dev.isLikelyScale -> palette.emeraldContainer.copy(alpha = 0.42f)
                    else -> palette.surfaceMid
                },
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    1.dp,
                    when {
                        alreadyFailed -> palette.border
                        dev.isLikelyScale -> palette.emerald
                        else -> palette.borderStrong
                    }
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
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
                                    text = "TIMBANGAN",
                                    style = NumericTypography.badgeValue,
                                    color = palette.emeraldBright
                                )
                            }
                            if (alreadyFailed) {
                                Text(
                                    text = "GAGAL TADI",
                                    style = NumericTypography.badgeValue,
                                    color = palette.coralBright
                                )
                            }
                        }
                        Text(
                            text = "${dev.macAddress} • ${dev.rssi} dBm",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "Pilih",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.tealBright
                    )
                }
            }
        }
    }
}
