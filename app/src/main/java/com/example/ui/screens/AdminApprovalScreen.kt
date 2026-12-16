package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.export.BackupExportManager
import com.example.domain.ApprovedTicket
import com.example.domain.AuditPhotoRecord
import com.example.domain.Commodity
import com.example.domain.NotaMode
import com.example.domain.WeighingCalculator
import com.example.ui.components.AuditPhotoLightboxDialog
import com.example.ui.components.TicketAuditPhotoGalleryCard
import com.example.ui.components.bringIntoViewOnFocus
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography

data class ApprovalDraftInput(
    val pendingTicketId: String?,
    val depositorName: String,
    val commodity: Commodity,
    val mode: NotaMode,
    val weights: List<Double>,
    val weigherName: String
)

/**
 * Admin Process & Deductions Screen:
 * - Zero prices/rupiah, zero percentage calculation!
 * - Auto Sack Tare (totalSacks * autoSackTareKg), manually editable in decimal kg.
 * - Moisture Deduction (kg) & Impurity Deduction (kg) are OPTIONAL direct decimal kg inputs.
 * - Live Netto = Bruto - SackTare - MoistureKg - ImpurityKg.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AdminApprovalScreen(
    draft: ApprovalDraftInput,
    workspaceName: String,
    isBusy: Boolean,
    isBackingUpPhotosDrive: Boolean = false,
    onLoadAuditPhotos: suspend (String) -> List<AuditPhotoRecord> = { emptyList() },
    onBackupPhotosToDrive: (ticketId: String, depositorName: String) -> Unit = { _, _ -> },
    onBack: () -> Unit,
    onApprove: (
        sackTareKg: Double,
        moistureKg: Double,
        impurityKg: Double,
        adminNote: String,
        onComplete: (ApprovedTicket) -> Unit
    ) -> Unit
) {
    BackHandler { onBack() }

    val palette = LocalIndustrialPalette.current
    val context = LocalContext.current

    val summary = remember(draft.weights, draft.commodity.sackThresholdKg) {
        WeighingCalculator.summarizeWeights(draft.weights, draft.commodity.sackThresholdKg)
    }
    val defaultTare = remember(summary.totalSacks, draft.commodity.autoSackTareKg) {
        WeighingCalculator.defaultSackTare(summary.totalSacks, draft.commodity.autoSackTareKg)
    }

    var sackTareInput by remember(draft) { mutableStateOf(WeighingCalculator.formatKg(defaultTare)) }
    var moistureKgInput by remember(draft) { mutableStateOf("") } // Optional — empty means 0.0 kg
    var impurityKgInput by remember(draft) { mutableStateOf("") } // Optional — empty means 0.0 kg
    var adminNote by remember(draft) { mutableStateOf("") }
    var approvedResult by remember(draft) { mutableStateOf<ApprovedTicket?>(null) }

    var auditPhotos by remember(draft) { mutableStateOf<List<AuditPhotoRecord>>(emptyList()) }
    var isLoadingAuditPhotos by remember(draft) { mutableStateOf(true) }
    var lightboxInitialIndex by remember { mutableStateOf<Int?>(null) }

    val activePhotoTicketId = approvedResult?.id
        ?: draft.pendingTicketId?.takeIf { it.isNotBlank() }
        ?: "DRAFT_${draft.mode.name}"

    LaunchedEffect(activePhotoTicketId, isBackingUpPhotosDrive) {
        if (!isBackingUpPhotosDrive) {
            isLoadingAuditPhotos = true
            auditPhotos = onLoadAuditPhotos(activePhotoTicketId)
            isLoadingAuditPhotos = false
        }
    }

    val sackTareKg by remember { derivedStateOf { WeighingCalculator.parseWeightInput(sackTareInput) } }
    val moistureKg by remember { derivedStateOf { WeighingCalculator.parseWeightInput(moistureKgInput) } }
    val impurityKg by remember { derivedStateOf { WeighingCalculator.parseWeightInput(impurityKgInput) } }
    val nettoKg by remember {
        derivedStateOf {
            WeighingCalculator.calculateNetto(
                totalBrutoKg = summary.totalBrutoKg,
                sackTareKg = sackTareKg,
                moistureDeductionKg = moistureKg,
                impurityDeductionKg = impurityKg
            )
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = palette.surfaceLow),
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("approval_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = if (approvedResult == null) "Proses & Potongan Timbangan" else "Nota Disetujui",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${draft.depositorName} • ${draft.commodity.name} (${draft.mode.label})",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.amberBright
                        )
                    }
                }
            )
        }
    ) { padding ->
        val done = approvedResult
        if (done != null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    color = palette.emeraldContainer,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(2.dp, palette.emerald),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Verified, contentDescription = "Approved", tint = palette.emeraldBright, modifier = Modifier.size(56.dp))
                        Text("APPROVED & TERSIMPAN", style = MaterialTheme.typography.titleMedium, color = palette.emeraldBright, fontWeight = FontWeight.Bold)
                        Text(
                            text = "${WeighingCalculator.formatKg(done.nettoKg)} kg",
                            style = NumericTypography.heroWeight,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Berat Bersih (Netto) • ${done.depositorName} (${done.commodityName})",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Nota telah dipindahkan ke Riwayat Besar Admin & dihapus otomatis dari HP Karyawan.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.emeraldBright
                        )
                    }
                }

                if (isLoadingAuditPhotos || auditPhotos.isNotEmpty()) {
                    TicketAuditPhotoGalleryCard(
                        photos = auditPhotos,
                        isLoading = isLoadingAuditPhotos,
                        isBackingUpDrive = isBackingUpPhotosDrive,
                        onBackupToDrive = { onBackupPhotosToDrive(done.id, done.depositorName) },
                        onOpenLightbox = { idx -> lightboxInitialIndex = idx }
                    )
                }

                Button(
                    onClick = { BackupExportManager.shareReceiptText(context, done, workspaceName) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("share_receipt_text_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.emerald)
                ) {
                    Icon(Icons.Default.Share, contentDescription = "Bagikan Teks")
                    Spacer(Modifier.width(10.dp))
                    Text("Bagikan Struk Teks (WhatsApp)", fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = { BackupExportManager.shareReceiptImage(context, done, workspaceName) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("share_receipt_image_button"),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.5.dp, palette.teal)
                ) {
                    Icon(Icons.Default.Image, contentDescription = "Bagikan Gambar", tint = palette.tealBright)
                    Spacer(Modifier.width(10.dp))
                    Text("Bagikan Struk Gambar PNG (WhatsApp)", color = palette.tealBright, fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("done_return_queue_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Kembali ke Antrean Masuk")
                }
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Bruto & Karung Summary Card
            Surface(
                color = palette.surfaceLow,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, palette.border)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("TOTAL BRUTO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${WeighingCalculator.formatKg(summary.totalBrutoKg)} kg", style = NumericTypography.heroWeight, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("TOTAL KARUNG", style = MaterialTheme.typography.labelSmall, color = palette.amberBright)
                            Text("${summary.totalSacks} Krg", style = NumericTypography.heroWeight, color = palette.amberBright)
                        }
                    }
                    Text(
                        text = "Penimbang: ${draft.weigherName} • ${draft.weights.size} kotak terisi • Batas 2 karung: > ${WeighingCalculator.formatKg(draft.commodity.sackThresholdKg)} kg",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 2. Full Cell Breakdown
            Surface(
                color = palette.surfaceLow,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, palette.border)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("RINCIAN KOTAK TIMBANGAN", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        draft.weights.forEachIndexed { idx, w ->
                            val isTwo = w > draft.commodity.sackThresholdKg
                            Surface(
                                color = if (isTwo) palette.amberContainer else palette.surfaceMid,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, if (isTwo) palette.amber else palette.border)
                            ) {
                                Text(
                                    text = "#${idx + 1}: ${WeighingCalculator.formatKg(w)}" + if (isTwo) " (2)" else "",
                                    style = NumericTypography.badgeValue,
                                    color = if (isTwo) palette.amberBright else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 2b. Audit Photo Evidence Gallery (from Employee or Admin Smart Floating Camera)
            if (isLoadingAuditPhotos || auditPhotos.isNotEmpty()) {
                TicketAuditPhotoGalleryCard(
                    photos = auditPhotos,
                    isLoading = isLoadingAuditPhotos,
                    isBackingUpDrive = isBackingUpPhotosDrive,
                    onBackupToDrive = { onBackupPhotosToDrive(activePhotoTicketId, draft.depositorName) },
                    onOpenLightbox = { idx -> lightboxInitialIndex = idx }
                )
            }

            // 3. Deduction Inputs (Decimal kg only — Moisture & Impurity are OPTIONAL, NO %)
            Surface(
                color = palette.surfaceLow,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, palette.borderStrong)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "POTONGAN TIMBANGAN (DALAM KG DESIMAL • TANPA HARGA)",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.coralBright
                    )

                    OutlinedTextField(
                        value = sackTareInput,
                        onValueChange = { sackTareInput = WeighingCalculator.sanitizeDecimalText(it) },
                        label = { Text("Potongan Karung (kg)") },
                        supportingText = {
                            Text("Otomatis: ${summary.totalSacks} karung × ${WeighingCalculator.formatKg(draft.commodity.autoSackTareKg)} kg = ${WeighingCalculator.formatKg(defaultTare)} kg (bisa diubah manual)")
                        },
                        suffix = { Text("kg", style = NumericTypography.cellValue) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .fillMaxWidth()
                            .bringIntoViewOnFocus(72.dp)
                            .testTag("approval_sack_tare_input"),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.amber)
                    )

                    OutlinedTextField(
                        value = moistureKgInput,
                        onValueChange = { moistureKgInput = WeighingCalculator.sanitizeDecimalText(it) },
                        label = { Text("Potongan Kadar Air — Opsional (kg)") },
                        placeholder = { Text("0.0 (kosongkan jika tidak ada)") },
                        suffix = { Text("kg", style = NumericTypography.cellValue) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .fillMaxWidth()
                            .bringIntoViewOnFocus(72.dp)
                            .testTag("approval_moisture_input"),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.teal)
                    )

                    OutlinedTextField(
                        value = impurityKgInput,
                        onValueChange = { impurityKgInput = WeighingCalculator.sanitizeDecimalText(it) },
                        label = { Text("Potongan Kotoran — Opsional (kg)") },
                        placeholder = { Text("0.0 (kosongkan jika tidak ada)") },
                        suffix = { Text("kg", style = NumericTypography.cellValue) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .fillMaxWidth()
                            .bringIntoViewOnFocus(72.dp)
                            .testTag("approval_impurity_input"),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.coral)
                    )

                    OutlinedTextField(
                        value = adminNote,
                        onValueChange = { adminNote = it.take(500) },
                        label = { Text("Catatan Admin (Opsional)") },
                        placeholder = { Text("Contoh: Kualitas kering merata, karung utuh") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.Notes, contentDescription = "Catatan") },
                        minLines = 2,
                        maxLines = 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .bringIntoViewOnFocus(84.dp)
                            .testTag("approval_note_input")
                    )
                }
            }

            // 4. Final Netto Calculation Breakdown (No Price)
            Surface(
                color = palette.emeraldContainer.copy(alpha = 0.7f),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.5.dp, palette.emerald)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SummaryRow("Total Bruto", "${WeighingCalculator.formatKg(summary.totalBrutoKg)} kg", MaterialTheme.colorScheme.onSurface)
                    SummaryRow("Potongan Karung", "-${WeighingCalculator.formatKg(sackTareKg)} kg", palette.coralBright)
                    if (moistureKg > 0.0) {
                        SummaryRow("Potongan Kadar Air", "-${WeighingCalculator.formatKg(moistureKg)} kg", palette.coralBright)
                    }
                    if (impurityKg > 0.0) {
                        SummaryRow("Potongan Kotoran", "-${WeighingCalculator.formatKg(impurityKg)} kg", palette.coralBright)
                    }
                    HorizontalDivider(color = palette.emerald.copy(alpha = 0.4f), modifier = Modifier.padding(vertical = 4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "BERAT BERSIH (NETTO)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.emeraldBright
                        )
                        Text(
                            text = "${WeighingCalculator.formatKg(nettoKg)} kg",
                            style = NumericTypography.heroWeight,
                            color = palette.emeraldBright
                        )
                    }
                }
            }

            // 5. Primary Approve & Save Button
            Button(
                onClick = {
                    onApprove(sackTareKg, moistureKg, impurityKg, adminNote) { saved ->
                        approvedResult = saved
                    }
                },
                enabled = !isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .testTag("approve_and_save_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.emerald,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(Icons.Default.CheckCircle, contentDescription = "Approve")
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (isBusy) "Menyimpan..." else "Approve & Simpan (${WeighingCalculator.formatKg(nettoKg)} kg)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    lightboxInitialIndex?.let { idx ->
        AuditPhotoLightboxDialog(
            photos = auditPhotos,
            initialIndex = idx,
            onDismiss = { lightboxInitialIndex = null }
        )
    }
}

@Composable
private fun SummaryRow(label: String, value: String, valueColor: androidx.compose.ui.graphics.Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value, style = NumericTypography.cellValue, color = valueColor)
    }
}
