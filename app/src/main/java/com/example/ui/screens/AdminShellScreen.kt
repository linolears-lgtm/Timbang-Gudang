package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Scale
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.Commodity
import com.example.domain.NotaMode
import com.example.domain.PendingTicket
import com.example.domain.StockMeta
import com.example.domain.WeighingCalculator
import com.example.ui.components.ScaleManagerDialog
import com.example.ui.components.WeighingGridScreen
import com.example.ui.components.rememberIsKeyboardVisible
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography
import com.example.viewmodel.AccountDeletionState
import com.example.viewmodel.TimbangViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class AdminNavDest(
    val index: Int,
    val label: String,
    val icon: ImageVector,
    val testTag: String
)

/**
 * Adaptive Admin Workspace Shell:
 * - Uses NavigationRail on Medium/Expanded screens (tablets/foldables >= 600dp)
 * - Uses NavigationBar on phones
 * - Supports Real-time Pending Queue, Admin Direct Weighing (Nota 30/300), Process/Approval,
 *   Big History, Master Commodities, LAN Alert Panel, and Team & Data Center.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminShellScreen(
    viewModel: TimbangViewModel,
    onSignOut: () -> Unit,
    accountDeletionState: AccountDeletionState = AccountDeletionState.Idle,
    onConfirmDeleteAccount: () -> Unit = {},
    onDismissDeleteAccountError: () -> Unit = {},
    onReturnToSourceAppInBackground: (String) -> Unit = {}
) {
    val palette = LocalIndustrialPalette.current

    val session by viewModel.sessionConfig.collectAsStateWithLifecycle()
    val workspace by viewModel.workspaceInfo.collectAsStateWithLifecycle()
    val commodities by viewModel.commodities.collectAsStateWithLifecycle()
    val pendingTickets by viewModel.pendingTickets.collectAsStateWithLifecycle()
    val approvedHistory by viewModel.approvedHistory.collectAsStateWithLifecycle()
    val pairedDevices by viewModel.pairedDevices.collectAsStateWithLifecycle()
    val lanPeers by viewModel.lanPeers.collectAsStateWithLifecycle()
    val isScanningLan by viewModel.isScanningLan.collectAsStateWithLifecycle()
    val adminAlerts by viewModel.adminAlerts.collectAsStateWithLifecycle()
    val adminTargetSelection by viewModel.adminTargetSelection.collectAsStateWithLifecycle()
    val pendingSharedInvoice by viewModel.pendingSharedInvoice.collectAsStateWithLifecycle()
    val stockMeta by viewModel.stockMeta.collectAsStateWithLifecycle()
    val stockItems by viewModel.stockItems.collectAsStateWithLifecycle()
    val stockOverrides by viewModel.stockOverrides.collectAsStateWithLifecycle()
    val pendingCsvImport by viewModel.pendingCsvImport.collectAsStateWithLifecycle()
    val appUpdateConfig by viewModel.appUpdateConfig.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val isSyncingSheets by viewModel.isSyncingSheets.collectAsStateWithLifecycle()
    val statusMsg by viewModel.statusMessage.collectAsStateWithLifecycle()
    val bleState by viewModel.bleUiState.collectAsStateWithLifecycle()
    val ocrWeighConfig by viewModel.ocrWeighConfig.collectAsStateWithLifecycle()
    val ocrLearningProfile by viewModel.ocrLearningProfile.collectAsStateWithLifecycle()
    val ocrVisionVerifyState by viewModel.ocrVisionVerifyState.collectAsStateWithLifecycle()
    val workspaceCameraPolicy by viewModel.workspaceCameraPolicy.collectAsStateWithLifecycle()
    val globalOcrExemplars by viewModel.globalOcrExemplars.collectAsStateWithLifecycle()
    val globalOcrStats by viewModel.globalOcrStats.collectAsStateWithLifecycle()
    val autoLearnedEmployeeRoi by viewModel.autoLearnedEmployeeRoi.collectAsStateWithLifecycle()
    val isBackingUpPhotosDrive by viewModel.isBackingUpPhotosDrive.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var activeApprovalDraft by remember { mutableStateOf<ApprovalDraftInput?>(null) }
    var adminWeighingMode by remember { mutableStateOf<NotaMode?>(null) }
    var showScaleManager by remember { mutableStateOf(false) }
    var manualBleCaptureSignal by remember { mutableStateOf<Pair<Long, String>?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(statusMsg) {
        statusMsg?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearStatus()
        }
    }

    val destinations = remember {
        listOf(
            AdminNavDest(0, "Antrean", Icons.Default.Inbox, "admin_nav_queue"),
            AdminNavDest(1, "Stok", Icons.Default.MenuBook, "admin_nav_stock"),
            AdminNavDest(2, "Riwayat", Icons.Default.History, "admin_nav_history"),
            AdminNavDest(3, "Barang", Icons.Default.Inventory2, "admin_nav_commodities"),
            AdminNavDest(4, "LAN", Icons.Default.Campaign, "admin_nav_lan"),
            AdminNavDest(5, "Data", Icons.Default.Settings, "admin_nav_data")
        )
    }

    // Sub-screen 1: Admin Approval & Deductions
    activeApprovalDraft?.let { draft ->
        AdminApprovalScreen(
            draft = draft,
            workspaceName = workspace?.workspaceName ?: session.workspaceName,
            isBusy = isBusy,
            isBackingUpPhotosDrive = isBackingUpPhotosDrive,
            onLoadAuditPhotos = { ticketId -> viewModel.loadAuditPhotosForTicket(ticketId) },
            onBackupPhotosToDrive = { ticketId, depositor ->
                viewModel.triggerDrivePhotoBackupForTicket(ticketId, depositor)
            },
            onBack = { activeApprovalDraft = null },
            onApprove = { sackTare, moisture, impurity, note, onComplete ->
                viewModel.approveTicket(
                    pendingTicketId = draft.pendingTicketId,
                    depositorName = draft.depositorName,
                    commodity = draft.commodity,
                    mode = draft.mode,
                    weights = draft.weights,
                    sackTareKg = sackTare,
                    moistureDeductionKg = moisture,
                    impurityDeductionKg = impurity,
                    adminNote = note,
                    weigherName = draft.weigherName,
                    onApproved = onComplete
                )
            }
        )
        return
    }

    // Sub-screen 2: Admin Direct Weighing (Nota 30 / Nota 300)
    adminWeighingMode?.let { mode ->
        BackHandler { adminWeighingMode = null }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = palette.surfaceLow),
                    navigationIcon = {
                        IconButton(onClick = { adminWeighingMode = null }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
                        }
                    },
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Timbang Admin", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            FilterChip(
                                selected = mode == NotaMode.NOTA_30,
                                onClick = { adminWeighingMode = NotaMode.NOTA_30 },
                                label = { Text("Nota 30") },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.emeraldContainer, selectedLabelColor = palette.emeraldBright)
                            )
                            FilterChip(
                                selected = mode == NotaMode.NOTA_300,
                                onClick = { adminWeighingMode = NotaMode.NOTA_300 },
                                label = { Text("Nota 300") },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.tealContainer, selectedLabelColor = palette.tealBright)
                            )
                        }
                    }
                )
            }
        ) { pad ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .consumeWindowInsets(pad)
                    .imePadding()
            ) {
                val scopeId = "DRAFT_${mode.name}"
                val auditPhotosByRow by remember(scopeId) {
                    viewModel.observeAuditPhotosForScope(scopeId)
                }.collectAsStateWithLifecycle(initialValue = emptyMap())
                WeighingGridScreen(
                    mode = mode,
                    commodities = commodities,
                    primaryActionLabel = "Lanjut ke Potongan & Approve",
                    isSubmitting = isBusy,
                    onLoadDraft = { viewModel.loadDraft(mode) },
                    onSaveDraft = { id, dep, commId, cells -> viewModel.saveDraft(mode, id, dep, commId, cells) },
                    onClearDraft = { viewModel.clearDraft(mode) },
                    bleState = bleState,
                    hasBleScanPermissionsProvider = { viewModel.hasBleScanPermissions() },
                    hasBleConnectPermissions = viewModel.hasBleConnectPermissions(),
                    hasBleConnectPermissionsProvider = { viewModel.hasBleConnectPermissions() },
                    bleScanPermissions = viewModel.requiredBleScanPermissions(),
                    bleConnectPermissions = viewModel.requiredBleConnectPermissions(),
                    isBluetoothEnabled = viewModel.isBluetoothEnabled(),
                    isBluetoothEnabledProvider = { viewModel.isBluetoothEnabled() },
                    isBleSupported = viewModel.isBleSupported(),
                    manualBleCaptureSignal = manualBleCaptureSignal,
                    onOpenScaleManager = { showScaleManager = true },
                    onStartBleScan = { viewModel.startBleScan() },
                    onStopBleScan = { viewModel.stopBleScan() },
                    onConnectActiveScale = { viewModel.connectActiveScale() },
                    onSaveAndConnectBleCandidate = { dev -> viewModel.saveAndConnectAutoSetupCandidate(dev) },
                    onRemoveFailedBleScale = { scaleId, mac -> viewModel.removeFailedAutoSetupScale(scaleId, mac) },
                    onClearBleError = { viewModel.clearBleError() },
                    onDisconnectBleScale = { viewModel.disconnectBleScale() },
                    onSetWeighingBleModeActive = { viewModel.setWeighingBleModeActive(it) },
                    onSetAutoWeighEnabled = { viewModel.setAutoWeighEnabled(it) },
                    onSetDecimalPrecision = { viewModel.setWeightDecimalPrecision(it) },
                    onSetAutoWeighMinThreshold = { viewModel.setAutoWeighMinThreshold(it) },
                    onSetAutoWeighStabilityDuration = { viewModel.setAutoWeighStabilityDuration(it) },
                    onSetAutoWeighTolerance = { viewModel.setAutoWeighTolerance(it) },
                    onSetAutoWeighZeroReset = { viewModel.setAutoWeighZeroReset(it) },
                    onResetAutoWeighCycle = { viewModel.resetAutoWeighCycle() },
                    auditPhotosByRow = auditPhotosByRow,
                    onSaveAuditPhoto = { ticketScope, rowIdx, rowId, weightKg, source, bytes ->
                        viewModel.saveCapturedAuditPhoto(ticketScope, rowIdx, rowId, weightKg, source, bytes)
                    },
                    onDeleteAuditPhotoForCell = { ticketScope, rowIdx ->
                        viewModel.deleteAuditPhotoForCell(ticketScope, rowIdx)
                    },
                    ocrWeighConfig = ocrWeighConfig,
                    onSetOcrWeighMode = { viewModel.setOcrWeighMode(it) },
                    onUpdateOcrWeighConfig = { viewModel.updateOcrWeighConfig(it) },
                    ocrLearningProfile = ocrLearningProfile,
                    ocrVisionVerifyState = ocrVisionVerifyState,
                    isEmployeeMode = false,
                    workspaceCameraPolicy = workspaceCameraPolicy,
                    globalOcrExemplars = globalOcrExemplars,
                    globalOcrStats = globalOcrStats,
                    autoLearnedEmployeeRoi = autoLearnedEmployeeRoi,
                    onSaveOcrCalibration = { roi, zoom, contrast ->
                        viewModel.saveOcrCalibration(roi, zoom, contrast)
                    },
                    onRecordSilentOcrLearning = { commId, weightKg, rawOcr, commName ->
                        viewModel.recordSilentOcrLearning(commId, weightKg, rawOcr, commName)
                    },
                    onContributeVisualExemplar = { weightKg, rawOcr, commName, source, hashHex, cropBase64 ->
                        viewModel.contributeGlobalVisualExemplar(
                            weightKg = weightKg,
                            rawOcrText = rawOcr,
                            commodityName = commName,
                            captureSource = source,
                            visualHashHex = hashHex,
                            lcdCropWebpBase64 = cropBase64
                        )
                    },
                    onObserveEmployeeAutoRoi = { box, confirmedKg, detectedKg ->
                        viewModel.observeEmployeeAutoRoiCapture(box, confirmedKg, detectedKg)
                    },
                    onVerifyWithGeminiVision = { bmp, commId, commName, rawOcr, onVerified ->
                        viewModel.verifyScaleDisplayWithGeminiVision(bmp, commId, commName, rawOcr, onVerified)
                    },
                    onClearOcrVisionVerifyState = { viewModel.clearOcrVisionVerifyState() },
                    onSubmit = { depositor, comm, weights ->
                        viewModel.clearDraft(mode, deleteAuditPhotos = false)
                        val adminName = Firebase.auth.currentUser?.displayName ?: "Admin"
                        adminWeighingMode = null
                        activeApprovalDraft = ApprovalDraftInput(
                            pendingTicketId = null,
                            depositorName = depositor,
                            commodity = comm,
                            mode = mode,
                            weights = weights,
                            weigherName = "$adminName (Admin)"
                        )
                    }
                )
            }
        }
        if (showScaleManager) {
            ScaleManagerDialog(
                bleState = bleState,
                hasScanPermissions = viewModel.hasBleScanPermissions(),
                hasConnectPermissions = viewModel.hasBleConnectPermissions(),
                scanPermissions = viewModel.requiredBleScanPermissions(),
                connectPermissions = viewModel.requiredBleConnectPermissions(),
                isBluetoothEnabled = viewModel.isBluetoothEnabled(),
                isBleSupported = viewModel.isBleSupported(),
                onStartScan = { viewModel.startBleScan() },
                onStopScan = { viewModel.stopBleScan() },
                onSwitchAndConnect = { scale -> viewModel.switchAndConnectScale(scale) },
                onDisconnect = { viewModel.disconnectBleScale() },
                onSaveScale = { label, mac, divMode, reverseDigits, editId ->
                    viewModel.saveBleScale(
                        label = label,
                        macAddress = mac,
                        divisorMode = divMode,
                        reverseDigits = reverseDigits,
                        editingId = editId
                    )
                },
                onUpdateActiveCalibration = { scaleId, divMode, reverseDigits ->
                    viewModel.updateActiveScaleCalibration(scaleId, divMode, reverseDigits)
                },
                onDeleteScale = { id -> viewModel.deleteBleScale(id) },
                onToggleAutoFill = { enabled -> viewModel.setBleAutoFillEnabled(enabled) },
                onUseWeightNow = { formatted ->
                    manualBleCaptureSignal = System.currentTimeMillis() to formatted
                },
                onClearError = { viewModel.clearBleError() },
                onDismiss = { showScaleManager = false }
            )
        }
        return
    }

    // Main Responsive Admin Shell (NavigationRail on Tablets, NavigationBar on Phones)
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useRail) {
                NavigationRail(
                    containerColor = palette.surfaceLow,
                    modifier = Modifier
                        .fillMaxHeight()
                        .statusBarsPadding()
                ) {
                    Spacer(Modifier.height(10.dp))
                    Icon(
                        Icons.Default.Scale,
                        contentDescription = "Admin Timbang Gudang",
                        tint = palette.emeraldBright,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(Modifier.height(16.dp))
                    destinations.forEach { dest ->
                        NavigationRailItem(
                            selected = selectedTab == dest.index,
                            onClick = { selectedTab = dest.index },
                            icon = {
                                if (dest.index == 0 && pendingTickets.isNotEmpty()) {
                                    BadgedBox(
                                        badge = {
                                            Badge(containerColor = palette.amber, contentColor = MaterialTheme.colorScheme.onSecondary) {
                                                Text("${pendingTickets.size}", style = NumericTypography.badgeValue)
                                            }
                                        }
                                    ) {
                                        Icon(dest.icon, contentDescription = dest.label)
                                    }
                                } else if (dest.index == 1 && stockMeta.isStaleOver24Hours()) {
                                    BadgedBox(
                                        badge = {
                                            Badge(containerColor = palette.amber)
                                        }
                                    ) {
                                        Icon(dest.icon, contentDescription = dest.label)
                                    }
                                } else {
                                    Icon(dest.icon, contentDescription = dest.label)
                                }
                            },
                            label = { Text(dest.label) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = palette.emeraldBright,
                                selectedTextColor = palette.emeraldBright,
                                indicatorColor = palette.emeraldContainer
                            ),
                            modifier = Modifier.testTag(dest.testTag)
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = palette.surfaceLow),
                        title = {
                            Column {
                                Text(
                                    text = workspace?.workspaceName ?: session.workspaceName,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "ADMIN • ${destinations[selectedTab].label.uppercase()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.emeraldBright
                                )
                            }
                        },
                        actions = {
                            Button(
                                onClick = { adminWeighingMode = NotaMode.NOTA_30 },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.emeraldContainer,
                                    contentColor = palette.emeraldBright
                                ),
                                border = BorderStroke(1.dp, palette.emerald),
                                modifier = Modifier
                                    .padding(end = 10.dp)
                                    .testTag("admin_direct_weigh_button")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Timbang Admin", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Timbang", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    )
                },
                bottomBar = {
                    val isKeyboardVisible = rememberIsKeyboardVisible()
                    if (!useRail && !isKeyboardVisible) {
                        NavigationBar(
                            containerColor = palette.surfaceLow,
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            destinations.forEach { dest ->
                                NavigationBarItem(
                                    selected = selectedTab == dest.index,
                                    onClick = { selectedTab = dest.index },
                                    icon = {
                                        if (dest.index == 0 && pendingTickets.isNotEmpty()) {
                                            BadgedBox(
                                                badge = {
                                                    Badge(containerColor = palette.amber, contentColor = MaterialTheme.colorScheme.onSecondary) {
                                                        Text("${pendingTickets.size}", style = NumericTypography.badgeValue)
                                                    }
                                                }
                                            ) {
                                                Icon(dest.icon, contentDescription = dest.label)
                                            }
                                        } else if (dest.index == 1 && stockMeta.isStaleOver24Hours()) {
                                            BadgedBox(
                                                badge = {
                                                    Badge(containerColor = palette.amber)
                                                }
                                            ) {
                                                Icon(dest.icon, contentDescription = dest.label)
                                            }
                                        } else {
                                            Icon(dest.icon, contentDescription = dest.label)
                                        }
                                    },
                                    label = { Text(dest.label, maxLines = 1) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = palette.emeraldBright,
                                        selectedTextColor = palette.emeraldBright,
                                        indicatorColor = palette.emeraldContainer
                                    ),
                                    modifier = Modifier.testTag(dest.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .imePadding()
                ) {
                    when (selectedTab) {
                        0 -> AdminPendingQueueView(
                            tickets = pendingTickets,
                            commodities = commodities,
                            stockMeta = stockMeta,
                            onImportCsvUri = { uri -> viewModel.onCsvUriReceived(uri, fromExternalShare = false) },
                            onProcessTicket = { ticket ->
                                val resolvedComm = commodities.firstOrNull { it.id == ticket.commodityId }
                                    ?: Commodity(
                                        id = ticket.commodityId,
                                        name = ticket.commodityName,
                                        sackThresholdKg = ticket.sackThresholdKg,
                                        autoSackTareKg = ticket.autoSackTareKg
                                    )
                                activeApprovalDraft = ApprovalDraftInput(
                                    pendingTicketId = ticket.id,
                                    depositorName = ticket.depositorName,
                                    commodity = resolvedComm,
                                    mode = ticket.mode,
                                    weights = ticket.weights,
                                    weigherName = ticket.employeeName
                                )
                            },
                            onStartAdminWeigh = { mode -> adminWeighingMode = mode }
                        )
                        1 -> StockBookScreen(
                            isAdmin = true,
                            items = stockItems,
                            stockMeta = stockMeta,
                            stockOverrides = stockOverrides,
                            isBusy = isBusy,
                            onPickCsvUri = { uri -> viewModel.onCsvUriReceived(uri, fromExternalShare = false) },
                            onSaveItem = { id, name, cat, status, units, uom, rate, sale, rememberCategory ->
                                viewModel.saveStockItem(id, name, cat, status, units, uom, rate, sale, rememberCategory)
                            },
                            onDeleteItem = { id -> viewModel.deleteStockItem(id) },
                            onToggleCategoryPermission = { cat, allowed ->
                                viewModel.toggleStockCategoryPermission(cat, allowed)
                            }
                        )
                        2 -> AdminBigHistoryScreen(
                            tickets = approvedHistory,
                            commodities = commodities,
                            workspaceName = workspace?.workspaceName ?: session.workspaceName,
                            isBackingUpPhotosDrive = isBackingUpPhotosDrive,
                            onLoadAuditPhotos = { ticketId -> viewModel.loadAuditPhotosForTicket(ticketId) },
                            onBackupPhotosToDrive = { ticketId, depositor ->
                                viewModel.triggerDrivePhotoBackupForTicket(ticketId, depositor)
                            }
                        )
                        3 -> AdminCommoditiesScreen(
                            commodities = commodities,
                            onSaveCommodity = { id, name, th, tare -> viewModel.saveCommodity(id, name, th, tare) },
                            onDeleteCommodity = { id -> viewModel.deleteCommodity(id) },
                            onResetDefaults = { viewModel.resetDefaultCommodities() }
                        )
                        4 -> AdminLanAlertScreen(
                            lanPeers = lanPeers,
                            pairedDevices = pairedDevices,
                            isScanning = isScanningLan,
                            sentAlerts = adminAlerts,
                            isBusy = isBusy,
                            targetSelection = adminTargetSelection,
                            onUpdateTargetSelection = { sel -> viewModel.updateAdminTargetSelection(sel) },
                            onScanLan = { viewModel.rescanLan() },
                            onSendAlert = { selection, msg -> viewModel.sendInterruptAlert(selection, msg) },
                            onPickInvoiceImageUri = { uri -> viewModel.onSharedInvoiceUriReceived(uri) }
                        )
                        5 -> AdminTeamAndDataScreen(
                            workspace = workspace,
                            session = session,
                            pairedDevices = pairedDevices,
                            appUpdateConfig = appUpdateConfig,
                            workspaceCameraPolicy = workspaceCameraPolicy,
                            globalOcrStats = globalOcrStats,
                            approvedCount = approvedHistory.size,
                            isSyncingSheets = isSyncingSheets,
                            isBusy = isBusy,
                            onUpdatePinAndName = { pin, wsName -> viewModel.updateTeamPin(pin, wsName) },
                            onRevokeDevice = { uid -> viewModel.revokeDevice(uid) },
                            onRemoveDevice = { uid -> viewModel.removeDevice(uid) },
                            onUpdateCameraPolicy = { allowEmployeeControl, contributeGlobal ->
                                viewModel.updateWorkspaceCameraPolicy(
                                    allowEmployeeCameraControl = allowEmployeeControl,
                                    globalOcrContributeEnabled = contributeGlobal
                                )
                            },
                            onPushAppUpdate = { track, url, notes ->
                                viewModel.pushAppUpdateToEmployees(track, url, notes)
                            },
                            onToggleAutoSync = { enabled -> viewModel.setAutoSyncSheets(enabled) },
                            onManualSyncSheets = { viewModel.triggerGoogleSheetsSync(interactiveConsent = true) },
                            onExportJsonUri = { uri -> viewModel.exportBackupJsonToUri(uri) },
                            onRestoreJsonUri = { uri -> viewModel.restoreBackupJsonFromUri(uri) },
                            onExportCsvUri = { uri -> viewModel.exportApprovedCsvToUri(uri) },
                            onSignOut = onSignOut,
                            accountDeletionState = accountDeletionState,
                            onConfirmDeleteAccount = onConfirmDeleteAccount,
                            onDismissDeleteAccountError = onDismissDeleteAccountError
                        )
                    }
                }
            }
        }
    }

    // Quick-Forward Popup when Admin shares an external invoice image (or picks one)
    pendingSharedInvoice?.let { sharedState ->
        AdminInvoiceForwardDialog(
            state = sharedState,
            pairedDevices = pairedDevices,
            lanPeers = lanPeers,
            isSending = isBusy,
            targetSelection = adminTargetSelection,
            onUpdateTargetSelection = { sel -> viewModel.updateAdminTargetSelection(sel) },
            onRetryExtraction = { viewModel.retrySharedInvoiceExtraction() },
            onExtractOfflineOcr = { viewModel.runOfflineOcrExtraction() },
            onDismiss = { viewModel.dismissSharedInvoice() },
            onForward = { selection, invNo, recipient, note, items ->
                viewModel.forwardInvoiceOrder(
                    selection = selection,
                    invoiceNumber = invNo,
                    recipientName = recipient,
                    noteMessage = note,
                    items = items,
                    onDispatchedToBackground = {
                        onReturnToSourceAppInBackground("Mengirim order nota di latar belakang...")
                    }
                )
            }
        )
    }

    // Book Keeper CSV Import Confirmation Dialog (manual pick or external Share CSV)
    pendingCsvImport?.let { csvState ->
        AdminCsvImportConfirmDialog(
            state = csvState,
            isBusy = isBusy,
            onDismiss = { viewModel.dismissPendingCsvImport() },
            onConfirmImport = {
                viewModel.confirmImportPendingCsv(
                    onDispatchedToBackground = {
                        onReturnToSourceAppInBackground("Mengimpor CSV Buku Stok di latar belakang...")
                    }
                )
            }
        )
    }
}

@Composable
private fun AdminPendingQueueView(
    tickets: List<PendingTicket>,
    commodities: List<Commodity>,
    stockMeta: StockMeta,
    onImportCsvUri: (Uri) -> Unit,
    onProcessTicket: (PendingTicket) -> Unit,
    onStartAdminWeigh: (NotaMode) -> Unit
) {
    val palette = LocalIndustrialPalette.current
    val timeFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.forLanguageTag("id-ID")) }
    val dashboardCsvPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) onImportCsvUri(uri)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (stockMeta.isStaleOver24Hours()) {
            item(key = "dashboard_stock_stale_banner") {
                StockStaleReminderBanner(
                    stockMeta = stockMeta,
                    onImportCsvClick = {
                        dashboardCsvPicker.launch(
                            arrayOf(
                                "text/csv",
                                "text/comma-separated-values",
                                "application/csv",
                                "application/vnd.ms-excel",
                                "text/plain",
                                "*/*"
                            )
                        )
                    }
                )
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .clickable { onStartAdminWeigh(NotaMode.NOTA_30) }
                        .testTag("admin_quick_nota30"),
                    color = palette.emeraldContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, palette.emerald)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = palette.emeraldBright)
                        Spacer(Modifier.width(6.dp))
                        Text("Timbang Nota 30", style = MaterialTheme.typography.titleSmall, color = palette.emeraldBright, fontWeight = FontWeight.Bold)
                    }
                }

                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .clickable { onStartAdminWeigh(NotaMode.NOTA_300) }
                        .testTag("admin_quick_nota300"),
                    color = palette.tealContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, palette.teal)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = palette.tealBright)
                        Spacer(Modifier.width(6.dp))
                        Text("Timbang Nota 300", style = MaterialTheme.typography.titleSmall, color = palette.tealBright, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (tickets.isEmpty()) {
            item {
                Surface(
                    color = palette.surfaceLow,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Inbox, contentDescription = null, tint = palette.emeraldBright, modifier = Modifier.size(48.dp))
                        Text("Antrean Timbangan Kosong", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Nota timbangan dari perangkat Karyawan akan muncul otomatis secara real-time di sini.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            item {
                Text(
                    text = "ANTREAN MASUK DARI KARYAWAN (${tickets.size} PENDING)",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.amberBright
                )
            }

            items(tickets, key = { it.id }) { ticket ->
                val latestThreshold = commodities.firstOrNull { it.id == ticket.commodityId }?.sackThresholdKg
                    ?: ticket.sackThresholdKg
                val liveSummary = WeighingCalculator.summarizeWeights(ticket.weights, latestThreshold)

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onProcessTicket(ticket) }
                        .testTag("queue_ticket_${ticket.id}"),
                    color = palette.surfaceLow,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, palette.amber.copy(alpha = 0.75f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ticket.depositorName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "${ticket.commodityName} • Penimbang: ${ticket.employeeName}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(
                                color = if (ticket.mode == NotaMode.NOTA_300) palette.tealContainer else palette.amberContainer,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = ticket.mode.label.uppercase(),
                                    style = NumericTypography.badgeValue,
                                    color = if (ticket.mode == NotaMode.NOTA_300) palette.tealBright else palette.amberBright,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("BRUTO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${WeighingCalculator.formatKg(liveSummary.totalBrutoKg)} kg", style = NumericTypography.totalWeight, color = palette.emeraldBright)
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("KARUNG", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${liveSummary.totalSacks} Krg", style = NumericTypography.totalWeight, color = palette.amberBright)
                            }
                            Button(
                                onClick = { onProcessTicket(ticket) },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.emerald),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Proses & Approve", fontWeight = FontWeight.Bold)
                            }
                        }

                        Text(
                            text = "Masuk: ${timeFmt.format(Date(ticket.updatedAtMillis))} • ${ticket.weights.size} kotak terisi",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                }
            }
        }
    }
}
