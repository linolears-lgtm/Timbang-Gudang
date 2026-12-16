package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.TableView
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.ai.getCurrentAppCheckDebugToken
import com.example.data.ai.verifyAppCheckToken
import com.example.data.export.BackupExportManager
import com.example.domain.AdminTargetSelection
import com.example.domain.AppUpdateConfig
import com.example.domain.ApprovedTicket
import com.example.domain.AuditPhotoRecord
import com.example.domain.Commodity
import com.example.domain.GlobalOcrStats
import com.example.domain.LanAlert
import com.example.domain.LanPeer
import com.example.domain.NotaMode
import com.example.domain.PairedDevice
import com.example.domain.PlayTestingTrack
import com.example.domain.SessionConfig
import com.example.domain.WeighingCalculator
import com.example.domain.WorkspaceCameraPolicy
import com.example.domain.WorkspaceInfo
import com.example.ui.components.AdminRecipientMultiSelector
import com.example.ui.components.AuditPhotoLightboxDialog
import com.example.ui.components.DeleteAccountDangerCard
import com.example.ui.components.NotificationOptimizationCard
import com.example.ui.components.TicketAuditPhotoGalleryCard
import com.example.ui.components.bringIntoViewOnFocus
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography
import com.example.viewmodel.AccountDeletionState
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// ==================== 1. ADMIN BIG HISTORY SCREEN ====================

@Composable
fun AdminBigHistoryScreen(
    tickets: List<ApprovedTicket>,
    commodities: List<Commodity>,
    workspaceName: String,
    isBackingUpPhotosDrive: Boolean = false,
    onLoadAuditPhotos: suspend (String) -> List<AuditPhotoRecord> = { emptyList() },
    onBackupPhotosToDrive: (ticketId: String, depositorName: String) -> Unit = { _, _ -> }
) {
    val palette = LocalIndustrialPalette.current
    val context = LocalContext.current
    val dateFmt = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.forLanguageTag("id-ID")) }

    var searchQuery by remember { mutableStateOf("") }
    var dateFilter by remember { mutableIntStateOf(0) } // 0=Semua, 1=Hari Ini, 2=7 Hari, 3=30 Hari
    var modeFilter by remember { mutableStateOf<NotaMode?>(null) }
    var commodityFilter by remember { mutableStateOf<String?>(null) }
    var detailTicket by remember { mutableStateOf<ApprovedTicket?>(null) }
    var detailAuditPhotos by remember { mutableStateOf<List<AuditPhotoRecord>>(emptyList()) }
    var isLoadingDetailPhotos by remember { mutableStateOf(false) }
    var detailLightboxIndex by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(detailTicket?.id, isBackingUpPhotosDrive) {
        val t = detailTicket
        if (t == null) {
            detailAuditPhotos = emptyList()
            isLoadingDetailPhotos = false
        } else if (!isBackingUpPhotosDrive) {
            isLoadingDetailPhotos = true
            detailAuditPhotos = onLoadAuditPhotos(t.id)
            isLoadingDetailPhotos = false
        }
    }

    val filtered = remember(tickets, searchQuery, dateFilter, modeFilter, commodityFilter) {
        val now = System.currentTimeMillis()
        val startOfToday = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        tickets.filter { t ->
            val matchQuery = searchQuery.isBlank() ||
                t.depositorName.contains(searchQuery, ignoreCase = true) ||
                t.commodityName.contains(searchQuery, ignoreCase = true) ||
                t.weigherName.contains(searchQuery, ignoreCase = true)
            val matchMode = modeFilter == null || t.mode == modeFilter
            val matchComm = commodityFilter == null || t.commodityId == commodityFilter || t.commodityName == commodityFilter
            val matchDate = when (dateFilter) {
                1 -> t.approvedAtMillis >= startOfToday
                2 -> t.approvedAtMillis >= now - 7L * 24 * 60 * 60 * 1000
                3 -> t.approvedAtMillis >= now - 30L * 24 * 60 * 60 * 1000
                else -> true
            }
            matchQuery && matchMode && matchComm && matchDate
        }
    }

    val totalFilteredNetto = remember(filtered) { WeighingCalculator.round1(filtered.sumOf { it.nettoKg }) }
    val totalFilteredSacks = remember(filtered) { filtered.sumOf { it.totalSacks } }

    Column(modifier = Modifier.fillMaxSize()) {
        // Search & Filter Header
        Surface(color = palette.surfaceLow, border = BorderStroke(1.dp, palette.border)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Cari nama penyetor, barang, atau penimbang...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Cari") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("history_search_input")
                )

                // Date & Mode Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(0 to "Semua Tgl", 1 to "Hari Ini", 2 to "7 Hari", 3 to "30 Hari").forEach { (id, lbl) ->
                        FilterChip(
                            selected = dateFilter == id,
                            onClick = { dateFilter = id },
                            label = { Text(lbl) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.emeraldContainer, selectedLabelColor = palette.emeraldBright)
                        )
                    }
                    FilterChip(
                        selected = modeFilter == NotaMode.NOTA_30,
                        onClick = { modeFilter = if (modeFilter == NotaMode.NOTA_30) null else NotaMode.NOTA_30 },
                        label = { Text("Nota 30") },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.amberContainer, selectedLabelColor = palette.amberBright)
                    )
                    FilterChip(
                        selected = modeFilter == NotaMode.NOTA_300,
                        onClick = { modeFilter = if (modeFilter == NotaMode.NOTA_300) null else NotaMode.NOTA_300 },
                        label = { Text("Nota 300") },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.tealContainer, selectedLabelColor = palette.tealBright)
                    )
                }

                // Commodity Filter Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = commodityFilter == null,
                        onClick = { commodityFilter = null },
                        label = { Text("Semua Barang") }
                    )
                    commodities.forEach { c ->
                        FilterChip(
                            selected = commodityFilter == c.id,
                            onClick = { commodityFilter = if (commodityFilter == c.id) null else c.id },
                            label = { Text(c.name) }
                        )
                    }
                }

                // Filtered Aggregate Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${filtered.size} Nota • $totalFilteredSacks Krg", style = MaterialTheme.typography.labelMedium, color = palette.amberBright)
                    Text("Total Netto: ${WeighingCalculator.formatKg(totalFilteredNetto)} kg", style = NumericTypography.cellValue, color = palette.emeraldBright)
                }
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = "Belum ada riwayat nota disetujui sesuai filter.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filtered, key = { it.id }) { ticket ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { detailTicket = ticket },
                        color = palette.surfaceLow,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, palette.border)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ticket.depositorName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = "${ticket.commodityName} • ${ticket.mode.label} • ${dateFmt.format(Date(ticket.approvedAtMillis))}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (ticket.sheetsSynced) {
                                    Icon(Icons.Default.CloudDone, contentDescription = "Tersinkron Sheets", tint = palette.emeraldBright, modifier = Modifier.size(18.dp))
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Bruto ${WeighingCalculator.formatKg(ticket.totalBrutoKg)} kg • ${ticket.totalSacks} Krg",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.amberBright
                                )
                                Text(
                                    text = "Netto ${WeighingCalculator.formatKg(ticket.nettoKg)} kg",
                                    style = NumericTypography.totalWeight,
                                    color = palette.emeraldBright
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    detailTicket?.let { t ->
        AlertDialog(
            onDismissRequest = { detailTicket = null },
            containerColor = palette.surfaceMid,
            title = { Text("${t.depositorName} • ${t.commodityName}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Tanggal: ${dateFmt.format(Date(t.approvedAtMillis))}", style = MaterialTheme.typography.bodySmall)
                    Text("Penimbang: ${t.weigherName} (${t.mode.label})", style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider(color = palette.border)
                    Text("Total Karung: ${t.totalSacks} karung (${t.weights.size} kotak)", style = NumericTypography.cellValue, color = palette.amberBright)
                    Text("Total Bruto: ${WeighingCalculator.formatKg(t.totalBrutoKg)} kg", style = NumericTypography.cellValue)
                    Text("Pot. Karung: -${WeighingCalculator.formatKg(t.sackTareKg)} kg", style = NumericTypography.cellValue, color = palette.coralBright)
                    Text("Pot. Kadar Air: -${WeighingCalculator.formatKg(t.moistureDeductionKg)} kg", style = NumericTypography.cellValue, color = palette.coralBright)
                    Text("Pot. Kotoran: -${WeighingCalculator.formatKg(t.impurityDeductionKg)} kg", style = NumericTypography.cellValue, color = palette.coralBright)
                    HorizontalDivider(color = palette.border)
                    Text("NETTO: ${WeighingCalculator.formatKg(t.nettoKg)} kg", style = NumericTypography.totalWeight, color = palette.emeraldBright)
                    if (t.adminNote.isNotBlank()) {
                        Text("Catatan: ${t.adminNote}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TicketAuditPhotoGalleryCard(
                        photos = detailAuditPhotos,
                        isLoading = isLoadingDetailPhotos,
                        isBackingUpDrive = isBackingUpPhotosDrive,
                        onBackupToDrive = { onBackupPhotosToDrive(t.id, t.depositorName) },
                        onOpenLightbox = { idx -> detailLightboxIndex = idx }
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { BackupExportManager.shareReceiptText(context, t, workspaceName) }) {
                        Icon(Icons.Default.Share, contentDescription = "Teks", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Teks WA")
                    }
                    Button(
                        onClick = { BackupExportManager.shareReceiptImage(context, t, workspaceName) },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.emerald)
                    ) {
                        Icon(Icons.Default.Image, contentDescription = "Gambar", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Gambar")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { detailTicket = null }) { Text("Tutup") }
            }
        )
    }

    detailLightboxIndex?.let { idx ->
        AuditPhotoLightboxDialog(
            photos = detailAuditPhotos,
            initialIndex = idx,
            onDismiss = { detailLightboxIndex = null }
        )
    }
}

// ==================== 2. ADMIN MASTER COMMODITIES SCREEN (EDITABLE SACK THRESHOLD & TARE) ====================

@Composable
fun AdminCommoditiesScreen(
    commodities: List<Commodity>,
    onSaveCommodity: (existingId: String?, name: String, sackThresholdKg: Double, autoSackTareKg: Double) -> Unit,
    onDeleteCommodity: (String) -> Unit,
    onResetDefaults: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    var editingItem by remember { mutableStateOf<Commodity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 84.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Surface(
                    color = palette.surfaceLow,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, palette.border)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Master Jenis Barang (${commodities.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "Admin dapat mengatur Batas 1 Karung (sackThresholdKg) & Potongan Karung Otomatis tiap barang. Sinkron real-time ke semua HP Karyawan.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = onResetDefaults, modifier = Modifier.testTag("reset_commodities_button")) {
                            Icon(Icons.Default.RestartAlt, contentDescription = "Reset Bawaan", tint = palette.amberBright)
                        }
                    }
                }
            }

            items(commodities, key = { it.id }) { item ->
                Surface(
                    color = palette.surfaceLow,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, palette.border)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(item.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    text = "Batas 1 Krg: ${WeighingCalculator.formatKg(item.sackThresholdKg)} kg",
                                    style = NumericTypography.badgeValue,
                                    color = palette.amberBright
                                )
                                Text(
                                    text = "Pot. Krg: ${WeighingCalculator.formatKg(item.autoSackTareKg)} kg/krg",
                                    style = NumericTypography.badgeValue,
                                    color = palette.tealBright
                                )
                            }
                        }
                        Row {
                            IconButton(
                                onClick = { editingItem = item },
                                modifier = Modifier.testTag("edit_commodity_${item.id}")
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit Barang", tint = palette.emeraldBright)
                            }
                            IconButton(
                                onClick = { onDeleteCommodity(item.id) },
                                modifier = Modifier.testTag("delete_commodity_${item.id}")
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Hapus Barang", tint = palette.coralBright)
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { showAddDialog = true },
            containerColor = palette.emerald,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(18.dp)
                .testTag("add_commodity_fab")
        ) {
            Icon(Icons.Default.Add, contentDescription = "Tambah Jenis Barang")
        }
    }

    if (showAddDialog || editingItem != null) {
        val current = editingItem
        var nameInput by remember(current) { mutableStateOf(current?.name.orEmpty()) }
        var thresholdInput by remember(current) {
            mutableStateOf(if (current != null) WeighingCalculator.formatKg(current.sackThresholdKg) else "80.0")
        }
        var tareInput by remember(current) {
            mutableStateOf(if (current != null) WeighingCalculator.formatKg(current.autoSackTareKg) else "1.0")
        }

        AlertDialog(
            onDismissRequest = {
                showAddDialog = false
                editingItem = null
            },
            containerColor = palette.surfaceMid,
            title = { Text(if (current == null) "Tambah Jenis Barang" else "Edit Jenis Barang") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it.take(80) },
                        label = { Text("Nama Barang") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("commodity_name_input")
                    )
                    OutlinedTextField(
                        value = thresholdInput,
                        onValueChange = { thresholdInput = WeighingCalculator.sanitizeDecimalText(it) },
                        label = { Text("Batas Berat 1 Karung (sackThresholdKg)") },
                        supportingText = { Text("Jika berat kotak > batas ini, otomatis dihitung 2 karung.") },
                        suffix = { Text("kg") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth().testTag("commodity_threshold_input")
                    )
                    OutlinedTextField(
                        value = tareInput,
                        onValueChange = { tareInput = WeighingCalculator.sanitizeDecimalText(it) },
                        label = { Text("Potongan Karung Otomatis (autoSackTareKg)") },
                        suffix = { Text("kg/krg") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth().testTag("commodity_tare_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val th = WeighingCalculator.parseWeightInput(thresholdInput)
                        val tr = WeighingCalculator.parseWeightInput(tareInput)
                        if (nameInput.isNotBlank() && th > 0.0) {
                            onSaveCommodity(current?.id, nameInput, th, tr)
                            showAddDialog = false
                            editingItem = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.emerald),
                    modifier = Modifier.testTag("save_commodity_button")
                ) {
                    Text("Simpan")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAddDialog = false
                    editingItem = null
                }) { Text("Batal") }
            }
        )
    }
}

// ==================== 3. ADMIN LAN DEVICE DISCOVERY & INTERRUPT ALERT SCREEN ====================

@Composable
fun AdminLanAlertScreen(
    lanPeers: List<LanPeer>,
    pairedDevices: List<PairedDevice>,
    isScanning: Boolean,
    sentAlerts: List<LanAlert>,
    isBusy: Boolean,
    targetSelection: AdminTargetSelection = AdminTargetSelection(),
    onUpdateTargetSelection: (AdminTargetSelection) -> Unit = {},
    onScanLan: () -> Unit,
    onSendAlert: (selection: AdminTargetSelection, message: String) -> Unit,
    onPickInvoiceImageUri: (Uri) -> Unit
) {
    val palette = LocalIndustrialPalette.current
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    var messageText by remember { mutableStateOf("") }

    val invoicePhotoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onPickInvoiceImageUri(uri)
        }
    }

    val quickMessages = listOf(
        "Cek ulang timbangan!",
        "Bawa ke gudang utama!",
        "Tunggu sebentar!",
        "Stop timbang, periksa karung!"
    )

    val recipientOptions = remember(pairedDevices, lanPeers) {
        AdminTargetSelection.buildRecipientOptions(pairedDevices, lanPeers)
    }
    val effectiveTargetCount = remember(targetSelection, recipientOptions) {
        targetSelection.effectiveTargetCount(recipientOptions)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Forward External Invoice Image Card (Share Target + Zero-Permission Photo Picker)
        item {
            Surface(
                color = palette.surfaceLow,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, palette.emerald)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                            contentDescription = "Teruskan Nota Order",
                            tint = palette.emeraldBright,
                            modifier = Modifier.size(24.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Teruskan Nota Order (Checklist Tanpa Harga)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Bagikan langsung gambar dari aplikasi pernotaan ke Timbang Gudang, atau pilih gambar nota di sini. Harga otomatis disembunyikan & bel berhenti seketika saat Karyawan tekan Siap.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Button(
                        onClick = {
                            invoicePhotoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("pick_invoice_image_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.emerald,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(Icons.Default.Image, contentDescription = "Pilih Gambar Nota")
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Pilih Gambar Nota & Teruskan ke Karyawan",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Scan LAN Header Card
        item {
            Surface(
                color = palette.surfaceLow,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, palette.teal)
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
                            Text("Panggil / Pesan Layar Karyawan (LAN)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "Deteksi otomatis mDNS/NSD di Wi-Fi lokal + fallback cloud agar layar Karyawan langsung berbunyi & bergetar.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = onScanLan,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.teal),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("scan_lan_button")
                        ) {
                            Icon(Icons.Default.WifiFind, contentDescription = "Scan LAN")
                            Spacer(Modifier.width(6.dp))
                            Text(if (isScanning) "Scan..." else "Scan LAN")
                        }
                    }

                    // Multi-Select Target Selector Chips (All or 1+ specific employees)
                    AdminRecipientMultiSelector(
                        title = "PILIH TARGET PERANGKAT",
                        options = recipientOptions,
                        selection = targetSelection,
                        onSelectionChange = onUpdateTargetSelection,
                        allChipSelectedContainer = palette.coralContainer,
                        allChipSelectedLabel = palette.coralBright,
                        showLanIpInChip = true,
                        testTagPrefix = "lan_target"
                    )

                    // Detected LAN Peer Cards
                    if (lanPeers.isNotEmpty()) {
                        lanPeers.forEach { peer ->
                            Surface(
                                color = palette.tealContainer.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, palette.teal)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.PhoneAndroid, contentDescription = null, tint = palette.tealBright, modifier = Modifier.size(20.dp))
                                        Column {
                                            Text(peer.deviceLabel, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                                            Text("IP LAN: ${peer.ipAddress}:${peer.port}", style = NumericTypography.badgeValue, color = palette.tealBright)
                                        }
                                    }
                                    Surface(color = palette.emeraldContainer, shape = RoundedCornerShape(6.dp)) {
                                        Text("ONLINE LAN", style = NumericTypography.badgeValue, color = palette.emeraldBright, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "Belum ada perangkat terdeteksi via mDNS LAN. Pastikan HP Admin & Karyawan di Wi-Fi yang sama, atau tetap kirim via jalur cloud.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.amberBright
                        )
                    }
                }
            }
        }

        // Compose & Send Alert Card
        item {
            Surface(
                color = palette.surfaceLow,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, palette.coral)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("PESAN CEPAT", style = MaterialTheme.typography.labelSmall, color = palette.coralBright)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        quickMessages.forEach { preset ->
                            OutlinedButton(
                                onClick = { messageText = preset },
                                border = BorderStroke(1.dp, palette.coral.copy(alpha = 0.7f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(preset, color = palette.coralBright, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                    OutlinedTextField(
                        value = messageText,
                        onValueChange = { messageText = it.take(300) },
                        label = { Text("Isi Pesan Peringatan Layar") },
                        placeholder = { Text("Ketik instruksi darurat untuk Karyawan...") },
                        minLines = 2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .bringIntoViewOnFocus(84.dp)
                            .testTag("lan_alert_message_input")
                    )

                    val sendButtonLabel = when {
                        effectiveTargetCount == 0 -> "Pilih Karyawan Tujuan"
                        targetSelection.selectAll -> "Kirim Peringatan ke Semua ($effectiveTargetCount)"
                        else -> "Kirim Peringatan ke $effectiveTargetCount Karyawan"
                    }
                    Button(
                        onClick = {
                            onSendAlert(targetSelection, messageText)
                            messageText = ""
                        },
                        enabled = !isBusy && messageText.isNotBlank() && effectiveTargetCount > 0,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("send_lan_alert_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.coral,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) {
                        Icon(Icons.Default.Campaign, contentDescription = "Kirim Peringatan")
                        Spacer(Modifier.width(10.dp))
                        Text(sendButtonLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Live Read Receipt Status Feed
        item {
            Text(
                text = "STATUS KONFIRMASI BACA KARYAWAN (${sentAlerts.size})",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        items(sentAlerts, key = { it.id }) { alert ->
            val isRead = alert.status == "read"
            val doneItems = alert.checklistItems.count { it.checked }
            val totalItems = alert.checklistItems.size
            Surface(
                color = palette.surfaceLow,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, if (isRead) palette.emerald else palette.amber)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (alert.isOrderInvoice) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = palette.tealContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = if (alert.invoiceNumber.isNotBlank()) "ORDER ${alert.invoiceNumber}" else "ORDER NOTA",
                                        style = NumericTypography.badgeValue,
                                        color = palette.tealBright,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                if (totalItems > 0) {
                                    Text(
                                        text = "$doneItems/$totalItems barang siap",
                                        style = NumericTypography.badgeValue,
                                        color = if (doneItems == totalItems) palette.emeraldBright else palette.amberBright
                                    )
                                }
                            }
                        }
                        Text(
                            text = if (alert.isOrderInvoice && alert.recipientName.isNotBlank()) {
                                "${alert.recipientName} • ${alert.message}"
                            } else {
                                alert.message
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Ke: ${alert.targetDeviceLabel} • ${alert.deliveryChannel} • ${timeFmt.format(Date(alert.sentAtMillis))}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        color = if (isRead) palette.emeraldContainer else palette.amberContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isRead) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = palette.emeraldBright, modifier = Modifier.size(14.dp))
                            }
                            Text(
                                text = if (isRead) "Sudah Dibaca" else "Berbunyi...",
                                style = NumericTypography.badgeValue,
                                color = if (isRead) palette.emeraldBright else palette.amberBright
                            )
                        }
                    }
                }
            }
        }
    }
}

// ==================== 4. ADMIN TEAM PIN, DEVICES & DATA CENTER (DRIVE/SHEETS + SAF) ====================

@Composable
fun AdminTeamAndDataScreen(
    workspace: WorkspaceInfo?,
    session: SessionConfig,
    pairedDevices: List<PairedDevice>,
    appUpdateConfig: AppUpdateConfig = AppUpdateConfig(),
    workspaceCameraPolicy: WorkspaceCameraPolicy = WorkspaceCameraPolicy(),
    globalOcrStats: GlobalOcrStats = GlobalOcrStats(),
    approvedCount: Int,
    isSyncingSheets: Boolean,
    isBusy: Boolean,
    onUpdatePinAndName: (newPin: String, workspaceName: String) -> Unit,
    onRevokeDevice: (String) -> Unit,
    onRemoveDevice: (String) -> Unit,
    onUpdateCameraPolicy: (allowEmployeeCameraControl: Boolean?, globalOcrContributeEnabled: Boolean?) -> Unit = { _, _ -> },
    onPushAppUpdate: (testingTrack: PlayTestingTrack, playStoreUrl: String, releaseNotes: String) -> Unit = { _, _, _ -> },
    onToggleAutoSync: (Boolean) -> Unit,
    onManualSyncSheets: () -> Unit,
    onExportJsonUri: (android.net.Uri) -> Unit,
    onRestoreJsonUri: (android.net.Uri) -> Unit,
    onExportCsvUri: (android.net.Uri) -> Unit,
    onSignOut: () -> Unit,
    accountDeletionState: AccountDeletionState = AccountDeletionState.Idle,
    onConfirmDeleteAccount: () -> Unit = {},
    onDismissDeleteAccountError: () -> Unit = {}
) {
    val palette = LocalIndustrialPalette.current

    var wsNameInput by remember(workspace?.workspaceName) {
        mutableStateOf(workspace?.workspaceName ?: session.workspaceName)
    }
    var newPinInput by remember { mutableStateOf("") }

    var selectedTrack by remember(appUpdateConfig.hasConfig, appUpdateConfig.testingTrack) {
        mutableStateOf(if (appUpdateConfig.hasConfig) appUpdateConfig.testingTrack else PlayTestingTrack.INTERNAL_TESTING)
    }
    var playStoreUrlInput by remember(appUpdateConfig.hasConfig, appUpdateConfig.playStoreUrl) {
        mutableStateOf(
            appUpdateConfig.playStoreUrl.ifBlank {
                PlayTestingTrack.INTERNAL_TESTING.defaultUrl(BuildConfig.APPLICATION_ID)
            }
        )
    }
    var releaseNotesInput by remember(appUpdateConfig.hasConfig, appUpdateConfig.releaseNotes) {
        mutableStateOf(appUpdateConfig.releaseNotes)
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> if (uri != null) onExportJsonUri(uri) }

    val restoreJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onRestoreJsonUri(uri) }

    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> if (uri != null) onExportCsvUri(uri) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Admin Workspace & Team PIN Card
        Surface(
            color = palette.surfaceLow,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, palette.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Ruang Kerja & PIN / Keypass Tim", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = "Email Admin untuk Pairing Karyawan: ${workspace?.adminEmail.orEmpty()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.emeraldBright
                )
                Text(
                    text = "PIN bawaan awal: 123456 (disimpan dalam hash SHA-256 aman). Ubah PIN di bawah kapan saja.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = wsNameInput,
                    onValueChange = { wsNameInput = it.take(80) },
                    label = { Text("Nama Gudang / Ruang Kerja") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().bringIntoViewOnFocus(72.dp)
                )
                OutlinedTextField(
                    value = newPinInput,
                    onValueChange = { newPinInput = it.take(24) },
                    label = { Text("PIN / Keypass Tim Baru (4–24 karakter)") },
                    placeholder = { Text("Contoh: 889900 atau GUDANG01") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().bringIntoViewOnFocus(84.dp).testTag("admin_new_pin_input")
                )
                Button(
                    onClick = {
                        onUpdatePinAndName(newPinInput, wsNameInput)
                        newPinInput = ""
                    },
                    enabled = !isBusy && newPinInput.trim().length >= 4,
                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("admin_save_pin_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.emerald)
                ) {
                    Icon(Icons.Default.LockReset, contentDescription = "Simpan PIN")
                    Spacer(Modifier.width(8.dp))
                    Text("Simpan / Reset PIN Tim", fontWeight = FontWeight.Bold)
                }
            }
        }

        // 2. Connected Employee Devices Registry
        Surface(
            color = palette.surfaceLow,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, palette.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Perangkat Karyawan Terhubung (${pairedDevices.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (pairedDevices.isEmpty()) {
                    Text(
                        text = "Belum ada perangkat Karyawan yang terhubung.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    pairedDevices.forEach { dev ->
                        val active = dev.status == "active"
                        val hasVersion = dev.appVersionCode > 0
                        val isUpToDate = hasVersion && dev.appVersionCode >= BuildConfig.VERSION_CODE
                        Surface(
                            color = palette.surfaceMid,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (active) palette.emerald.copy(alpha = 0.6f) else palette.coral)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(dev.deviceLabel, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = "${dev.employeeEmail} • ${if (active) "AKTIF" else "DICABUT"}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (active) palette.emeraldBright else palette.coralBright,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Surface(
                                        color = when {
                                            !hasVersion -> palette.amberContainer.copy(alpha = 0.55f)
                                            isUpToDate -> palette.emeraldContainer.copy(alpha = 0.55f)
                                            else -> palette.amberContainer.copy(alpha = 0.75f)
                                        },
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isUpToDate) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
                                                contentDescription = null,
                                                tint = if (isUpToDate) palette.emeraldBright else palette.amberBright,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = when {
                                                    !hasVersion -> "Versi APK belum terlapor (versi lama)"
                                                    isUpToDate -> "v${dev.appVersionName} (Kode ${dev.appVersionCode}) • Terbaru"
                                                    else -> "v${dev.appVersionName} (Kode ${dev.appVersionCode}) • Perlu Update"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isUpToDate) palette.emeraldBright else palette.amberBright
                                            )
                                        }
                                    }
                                }
                                if (active) {
                                    OutlinedButton(
                                        onClick = { onRevokeDevice(dev.employeeUid) },
                                        border = BorderStroke(1.dp, palette.coral),
                                        modifier = Modifier.testTag("revoke_device_${dev.employeeUid}")
                                    ) {
                                        Text("Cabut", color = palette.coralBright)
                                    }
                                } else {
                                    IconButton(onClick = { onRemoveDevice(dev.employeeUid) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Hapus", tint = palette.coralBright)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2a. Admin Control: Employee Camera Policy & Global Cloud OCR Learning
        Surface(
            color = palette.surfaceLow,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, palette.teal)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Psychology, contentDescription = null, tint = palette.tealBright)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Kamera Karyawan & Cloud OCR Global",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Kelola kontrol kamera tim & pembelajaran visual OCR kolektif",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Live Global Cloud OCR Stats Strip
                Surface(
                    color = palette.surfaceMid,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.teal.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${globalOcrStats.totalGlobalSamples}",
                                style = NumericTypography.totalWeight,
                                color = palette.emeraldBright
                            )
                            Text(
                                text = "Sampel Global",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${globalOcrStats.exemplarCount}",
                                style = NumericTypography.totalWeight,
                                color = palette.tealBright
                            )
                            Text(
                                text = "Foto Contoh LCD",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${globalOcrStats.contributorCount}",
                                style = NumericTypography.totalWeight,
                                color = palette.amberBright
                            )
                            Text(
                                text = "Kontributor",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                HorizontalDivider(color = palette.border)

                // Toggle 1: Employee Camera Visibility & Bidik LCD Control (Default: OFF = Locked Hidden Background)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.PhotoCamera,
                            contentDescription = null,
                            tint = if (workspaceCameraPolicy.allowEmployeeCameraControl) palette.amberBright else palette.emeraldBright,
                            modifier = Modifier.padding(top = 2.dp).size(18.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Izinkan Karyawan Lihat & Atur Bidik LCD",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (workspaceCameraPolicy.allowEmployeeCameraControl) {
                                    "Aktif: Karyawan boleh tampilkan/sembunyikan pratinjau & atur kunci area LCD sendiri (tetap tidak bisa mematikan kamera)."
                                } else {
                                    "Bawaan Terkunci: Kamera Karyawan wajib aktif tersembunyi di latar belakang (tidak bisa dimatikan/dilihat), otomatis mengunci layar LCD dari hasil foto, dan tetap mengirim latihan ke Cloud OCR."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = workspaceCameraPolicy.allowEmployeeCameraControl,
                        onCheckedChange = { allowed -> onUpdateCameraPolicy(allowed, null) },
                        modifier = Modifier.testTag("admin_allow_employee_camera_switch")
                    )
                }

                HorizontalDivider(color = palette.border)

                // Toggle 2: Global Cloud OCR Contribution Opt-Out (Default: ON)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.CloudSync,
                            contentDescription = null,
                            tint = if (workspaceCameraPolicy.globalOcrContributeEnabled) palette.tealBright else palette.textMuted,
                            modifier = Modifier.padding(top = 2.dp).size(18.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Ikut Latih Model OCR Cloud Global",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Mengirim potongan layar angka LCD + koreksi pola 7-segmen & nama komoditas secara anonim agar seluruh pengguna mendapat OCR lebih pintar. Nama penyetor, nota, dan harga tidak pernah dikirim.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = workspaceCameraPolicy.globalOcrContributeEnabled,
                        onCheckedChange = { enabled -> onUpdateCameraPolicy(null, enabled) },
                        modifier = Modifier.testTag("admin_global_ocr_contribute_switch")
                    )
                }
            }
        }

        // 2b. Push App Update (Play Store Testing Track) to Employees
        val activeDevices = remember(pairedDevices) { pairedDevices.filter { it.status == "active" } }
        val outdatedDevicesCount = remember(activeDevices) {
            activeDevices.count { it.appVersionCode < BuildConfig.VERSION_CODE }
        }
        Surface(
            color = palette.surfaceLow,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, palette.amber)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = palette.amberBright)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Push Pembaruan Aplikasi ke Karyawan",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Versi Admin saat ini: v${BuildConfig.VERSION_NAME} (Kode ${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.emeraldBright
                        )
                    }
                }

                if (activeDevices.isNotEmpty()) {
                    Text(
                        text = if (outdatedDevicesCount > 0) {
                            "$outdatedDevicesCount dari ${activeDevices.size} perangkat Karyawan aktif belum memakai v${BuildConfig.VERSION_NAME}."
                        } else {
                            "Semua ${activeDevices.size} perangkat Karyawan aktif sudah memakai versi terbaru."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (outdatedDevicesCount > 0) palette.amberBright else palette.emeraldBright
                    )
                }

                Text(
                    text = "JALUR TESTING / RILIS PLAY STORE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PlayTestingTrack.entries.forEach { track ->
                        FilterChip(
                            selected = selectedTrack == track,
                            onClick = {
                                val prevDefault = selectedTrack.defaultUrl(BuildConfig.APPLICATION_ID)
                                selectedTrack = track
                                if (playStoreUrlInput.isBlank() || playStoreUrlInput.trim() == prevDefault) {
                                    playStoreUrlInput = track.defaultUrl(BuildConfig.APPLICATION_ID)
                                }
                            },
                            label = { Text(track.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.amberContainer,
                                selectedLabelColor = palette.amberBright
                            ),
                            modifier = Modifier.testTag("track_chip_${track.id}")
                        )
                    }
                }

                Text(
                    text = selectedTrack.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = playStoreUrlInput,
                    onValueChange = { playStoreUrlInput = it.take(500) },
                    label = { Text("Link Play Store (Bisa Diedit Admin)") },
                    placeholder = { Text(selectedTrack.defaultUrl(BuildConfig.APPLICATION_ID)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewOnFocus(72.dp)
                        .testTag("admin_update_url_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = { playStoreUrlInput = selectedTrack.defaultUrl(BuildConfig.APPLICATION_ID) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(15.dp), tint = palette.tealBright)
                        Spacer(Modifier.width(4.dp))
                        Text("Gunakan Link Default ${selectedTrack.label}", style = MaterialTheme.typography.labelSmall, color = palette.tealBright)
                    }
                }

                OutlinedTextField(
                    value = releaseNotesInput,
                    onValueChange = { releaseNotesInput = it.take(500) },
                    label = { Text("Catatan Pembaruan (Opsional)") },
                    placeholder = { Text("Contoh: Fitur Buku Stok & perbaikan sinkronisasi") },
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewOnFocus(84.dp)
                        .testTag("admin_update_notes_input")
                )

                if (appUpdateConfig.hasConfig) {
                    Text(
                        text = "Dorongan aktif: v${appUpdateConfig.targetVersionName} (Kode ${appUpdateConfig.targetVersionCode}) • ${appUpdateConfig.testingTrack.label}",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.tealBright
                    )
                }

                Button(
                    onClick = {
                        onPushAppUpdate(selectedTrack, playStoreUrlInput, releaseNotesInput)
                    },
                    enabled = !isBusy && playStoreUrlInput.trim().startsWith("https://"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.amber,
                        contentColor = MaterialTheme.colorScheme.onSecondary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("admin_push_update_button")
                ) {
                    Icon(Icons.Default.SystemUpdate, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Push Pembaruan v${BuildConfig.VERSION_NAME} ke Karyawan", fontWeight = FontWeight.Bold)
                }
            }
        }

        // 3. Google Drive & Google Sheets Sync Center
        Surface(
            color = palette.surfaceLow,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, palette.teal)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.CloudSync, contentDescription = null, tint = palette.tealBright)
                    Text("Google Drive & Sheets Pribadi Admin", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "Otomatis membuat folder 'Timbang Gudang' di Drive & Spreadsheet 3 tab (Ringkasan Harian/Komoditas, Riwayat Nota Approved, Daftar Jenis Barang).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Sinkron Otomatis saat Approve", style = MaterialTheme.typography.titleSmall)
                        Text("Langsung update Sheets tiap Approve & Simpan", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = session.autoSyncSheets,
                        onCheckedChange = onToggleAutoSync,
                        modifier = Modifier.testTag("auto_sync_sheets_switch")
                    )
                }

                Button(
                    onClick = onManualSyncSheets,
                    enabled = !isSyncingSheets,
                    modifier = Modifier.fillMaxWidth().height(52.dp).testTag("sync_sheets_now_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.teal)
                ) {
                    if (isSyncingSheets) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onTertiary)
                        Spacer(Modifier.width(10.dp))
                        Text("Menyinkronkan ke Google Sheets...")
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Sinkron Sekarang")
                        Spacer(Modifier.width(8.dp))
                        Text("Sinkronkan ke Drive & Sheets ($approvedCount Nota)", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 4. Standalone Offline Backup / Restore (SAF — Zero Broad Storage Permissions)
        Surface(
            color = palette.surfaceLow,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, palette.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Backup, contentDescription = null, tint = palette.amberBright)
                    Text("Backup Mandiri & Ekspor Excel (SAF)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = { exportJsonLauncher.launch("timbang_gudang_backup.json") },
                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("export_json_button"),
                    border = BorderStroke(1.dp, palette.amber)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, tint = palette.amberBright)
                    Spacer(Modifier.width(8.dp))
                    Text("Ekspor Backup Lengkap (.JSON)", color = palette.amberBright)
                }

                OutlinedButton(
                    onClick = { restoreJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("restore_json_button"),
                    border = BorderStroke(1.dp, palette.emerald)
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, tint = palette.emeraldBright)
                    Spacer(Modifier.width(8.dp))
                    Text("Restore Data dari File (.JSON)", color = palette.emeraldBright)
                }

                OutlinedButton(
                    onClick = { exportCsvLauncher.launch("riwayat_timbang_gudang.csv") },
                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("export_csv_button"),
                    border = BorderStroke(1.dp, palette.teal)
                ) {
                    Icon(Icons.Default.TableView, contentDescription = null, tint = palette.tealBright)
                    Spacer(Modifier.width(8.dp))
                    Text("Ekspor Riwayat CSV / Excel (.CSV)", color = palette.tealBright)
                }
            }
        }

        // 4b. Centralized Notification, Bypass DND, Battery & OEM Anti-Kill Optimization
        NotificationOptimizationCard()

        // 5. Firebase App Check Debug Token Helper (Debug & Sideloaded Optimized Builds Only)
        if (BuildConfig.DEBUG || BuildConfig.USE_APP_CHECK_DEBUG) {
            val context = LocalContext.current
            val debugToken = remember { getCurrentAppCheckDebugToken(context) }
            var isCheckingToken by remember { mutableStateOf(false) }
            var tokenCheckSuccess by remember { mutableStateOf<Boolean?>(null) }
            var tokenCheckMessage by remember { mutableStateOf<String?>(null) }

            Surface(
                color = palette.surfaceLow,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, palette.amber)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = palette.amberBright
                        )
                        Text(
                            text = "Firebase App Check Debug Token (Sideload)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Salin token perangkat ini lalu daftarkan di Firebase Console → App Check → Apps → Manage debug tokens agar Cloud AI aktif di APK sideload.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Surface(
                        color = palette.surfaceMid,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, palette.border)
                    ) {
                        Text(
                            text = debugToken ?: "Buka ulang aplikasi untuk membuat debug token.",
                            style = NumericTypography.cellValue,
                            color = palette.amberBright,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (!debugToken.isNullOrBlank()) {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("AppCheckDebugToken", debugToken))
                                    Toast.makeText(
                                        context,
                                        "Debug token disalin! Daftarkan di Firebase Console → App Check.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            },
                            enabled = !debugToken.isNullOrBlank(),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("copy_appcheck_debug_token_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.amber)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Salin Token", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Salin Token", fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = {
                                isCheckingToken = true
                                tokenCheckMessage = null
                                verifyAppCheckToken { ok, msg ->
                                    isCheckingToken = false
                                    tokenCheckSuccess = ok
                                    tokenCheckMessage = msg
                                }
                            },
                            enabled = !isCheckingToken,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("verify_appcheck_token_button"),
                            border = BorderStroke(1.dp, palette.emerald)
                        ) {
                            if (isCheckingToken) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.emeraldBright)
                                Spacer(Modifier.width(6.dp))
                                Text("Menguji...", color = palette.emeraldBright)
                            } else {
                                Icon(Icons.Default.CheckCircle, contentDescription = "Uji Token", modifier = Modifier.size(16.dp), tint = palette.emeraldBright)
                                Spacer(Modifier.width(6.dp))
                                Text("Uji Token", color = palette.emeraldBright)
                            }
                        }
                    }

                    tokenCheckMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (tokenCheckSuccess == true) palette.emeraldBright else palette.coralBright
                        )
                    }
                }
            }
        }

        // Sign Out Button
        OutlinedButton(
            onClick = onSignOut,
            enabled = accountDeletionState !is AccountDeletionState.InProgress,
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("admin_logout_button"),
            border = BorderStroke(1.dp, palette.coral)
        ) {
            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Keluar", tint = palette.coralBright)
            Spacer(Modifier.width(8.dp))
            Text("Keluar Akun Admin", color = palette.coralBright, fontWeight = FontWeight.Bold)
        }

        // 6. Danger Zone: Permanent Account Deletion (Google Play & Privacy Compliance)
        val currentAdminEmail = remember(workspace?.adminEmail) {
            workspace?.adminEmail?.takeIf { it.isNotBlank() }
                ?: Firebase.auth.currentUser?.email.orEmpty()
        }
        DeleteAccountDangerCard(
            adminEmail = currentAdminEmail,
            accountDeletionState = accountDeletionState,
            onConfirmDeleteAccount = onConfirmDeleteAccount,
            onDismissError = onDismissDeleteAccountError
        )

        Spacer(Modifier.height(16.dp))
    }
}
