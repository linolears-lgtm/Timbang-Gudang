package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Wifi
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.ai.ExtractionSource
import com.example.domain.LanPeer
import com.example.domain.OrderChecklistItem
import com.example.domain.PairedDevice
import com.example.ui.components.bringIntoViewOnFocus
import com.example.ui.theme.LocalIndustrialPalette
import com.example.viewmodel.PendingSharedInvoiceState
import java.util.UUID

/**
 * Quick-Forward popup shown immediately when Admin shares an invoice image from an external
 * pernotaan app into Timbang Gudang (or picks one via Android Photo Picker).
 * Displays extracted price-free picking items (editable), target picker (All or specific employee),
 * and 1-tap Send.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdminInvoiceForwardDialog(
    state: PendingSharedInvoiceState,
    pairedDevices: List<PairedDevice>,
    lanPeers: List<LanPeer>,
    isSending: Boolean,
    onRetryExtraction: () -> Unit,
    onExtractOfflineOcr: () -> Unit,
    onDismiss: () -> Unit,
    onForward: (
        targetEmployeeUidOrAll: String,
        invoiceNumber: String,
        recipientName: String,
        noteMessage: String,
        items: List<OrderChecklistItem>
    ) -> Unit
) {
    val palette = LocalIndustrialPalette.current
    val activeDevices = remember(pairedDevices) { pairedDevices.filter { it.status == "active" } }
    val onlineUids = remember(lanPeers) { lanPeers.map { it.employeeUid }.toSet() }

    var selectedTarget by remember { mutableStateOf("ALL") }
    var invoiceNumber by remember(state.sessionId) { mutableStateOf(state.invoiceNumber) }
    var recipientName by remember(state.sessionId) { mutableStateOf(state.recipientName) }
    var noteMessage by remember(state.sessionId) { mutableStateOf("Siapkan barang sesuai daftar order ini") }
    val editableItems = remember(state.sessionId) { mutableStateListOf<OrderChecklistItem>() }

    // Sync extracted values when AI extraction completes
    LaunchedEffect(state.extractionVersion) {
        if (state.invoiceNumber.isNotBlank()) invoiceNumber = state.invoiceNumber
        if (state.recipientName.isNotBlank()) recipientName = state.recipientName
        if (state.extractedItems.isNotEmpty()) {
            editableItems.clear()
            editableItems.addAll(state.extractedItems)
        }
    }

    Dialog(
        onDismissRequest = { if (!isSending) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 20.dp),
            color = palette.surfaceLow,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.5.dp, palette.emerald)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null, tint = palette.emeraldBright)
                        Column {
                            Text(
                                text = "Teruskan Nota ke Karyawan",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Checklist tanpa harga • Gambar dibuka setelah tekan Siap",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.tealBright
                            )
                        }
                    }
                    IconButton(onClick = { if (!isSending) onDismiss() }) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup")
                    }
                }

                // Preview thumbnail + extraction status
                state.previewBitmap?.let { bmp ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Pratinjau Nota",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 84.dp, height = 104.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.surfaceMid)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            when {
                                state.isExtracting -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = palette.emeraldBright
                                        )
                                        Text(
                                            text = "Membaca daftar barang otomatis (menyaring harga)...",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.emeraldBright
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = onExtractOfflineOcr,
                                        border = BorderStroke(1.dp, palette.teal),
                                        modifier = Modifier.testTag("quick_offline_ocr_button")
                                    ) {
                                        Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.tealBright)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Baca Cepat Offline (OCR HP)", color = palette.tealBright, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                state.extractionError != null -> {
                                    Text(
                                        text = "Pembacaan otomatis gagal: ${state.extractionError}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.coralBright
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = onRetryExtraction,
                                            border = BorderStroke(1.dp, palette.amber)
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.amberBright)
                                            Spacer(Modifier.width(4.dp))
                                            Text("Coba AI", color = palette.amberBright, style = MaterialTheme.typography.labelMedium)
                                        }
                                        OutlinedButton(
                                            onClick = onExtractOfflineOcr,
                                            border = BorderStroke(1.dp, palette.teal),
                                            modifier = Modifier.testTag("retry_offline_ocr_button")
                                        ) {
                                            Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.tealBright)
                                            Spacer(Modifier.width(4.dp))
                                            Text("OCR Offline", color = palette.tealBright, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                                else -> {
                                    val isOffline = state.extractionSource == ExtractionSource.LOCAL_OCR
                                    Surface(
                                        color = if (isOffline) palette.tealContainer else palette.emeraldContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = if (isOffline) {
                                                "OCR Lokal Offline (Tanpa Harga)"
                                            } else {
                                                "Cloud AI (Tanpa Harga)"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isOffline) palette.tealBright else palette.emeraldBright,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                    Text(
                                        text = "${editableItems.size} item terdeteksi tanpa harga. Langsung kirim atau koreksi cepat di bawah.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isOffline) palette.tealBright else palette.emeraldBright
                                    )
                                    if (!state.cloudFallbackNotice.isNullOrBlank()) {
                                        Text(
                                            text = "Info Cloud AI: ${state.cloudFallbackNotice}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.amberBright
                                        )
                                    }
                                    if (isOffline) {
                                        OutlinedButton(
                                            onClick = onRetryExtraction,
                                            border = BorderStroke(1.dp, palette.amber.copy(alpha = 0.7f))
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp), tint = palette.amberBright)
                                            Spacer(Modifier.width(4.dp))
                                            Text("Coba Ulang Cloud AI", color = palette.amberBright, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = palette.border)

                // Target Recipient Picker (All or specific employee)
                Text(
                    text = "KIRIM KE KARYAWAN",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.amberBright
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedTarget == "ALL",
                        onClick = { selectedTarget = "ALL" },
                        label = { Text("Semua Karyawan (${activeDevices.size})") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = palette.emeraldContainer,
                            selectedLabelColor = palette.emeraldBright
                        ),
                        modifier = Modifier.testTag("forward_target_all")
                    )
                    activeDevices.forEach { dev ->
                        val isLanOnline = dev.employeeUid in onlineUids
                        FilterChip(
                            selected = selectedTarget == dev.employeeUid,
                            onClick = { selectedTarget = dev.employeeUid },
                            leadingIcon = if (isLanOnline) {
                                { Icon(Icons.Default.Wifi, contentDescription = "LAN", modifier = Modifier.size(16.dp), tint = palette.tealBright) }
                            } else null,
                            label = { Text(dev.deviceLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.tealContainer,
                                selectedLabelColor = palette.tealBright
                            ),
                            modifier = Modifier.testTag("forward_target_${dev.employeeUid}")
                        )
                    }
                }

                // Order Metadata (No Prices!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = invoiceNumber,
                        onValueChange = { invoiceNumber = it.take(60) },
                        label = { Text("No. Nota") },
                        singleLine = true,
                        modifier = Modifier.weight(0.45f).bringIntoViewOnFocus(64.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.emerald)
                    )
                    OutlinedTextField(
                        value = recipientName,
                        onValueChange = { recipientName = it.take(120) },
                        label = { Text("Kepada / Tujuan") },
                        singleLine = true,
                        modifier = Modifier.weight(0.55f).bringIntoViewOnFocus(64.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.emerald)
                    )
                }

                OutlinedTextField(
                    value = noteMessage,
                    onValueChange = { noteMessage = it.take(280) },
                    label = { Text("Pesan Singkat untuk Karyawan") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().bringIntoViewOnFocus(64.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.teal)
                )

                // Editable Price-Free Checklist
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "DAFTAR BARANG TANPA HARGA (${editableItems.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.tealBright
                    )
                    OutlinedButton(
                        onClick = {
                            editableItems.add(
                                OrderChecklistItem(
                                    id = "m_${UUID.randomUUID().toString().take(6)}",
                                    name = "",
                                    quantity = "",
                                    checked = false
                                )
                            )
                        },
                        border = BorderStroke(1.dp, palette.teal)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Tambah Barang", modifier = Modifier.size(16.dp), tint = palette.tealBright)
                        Spacer(Modifier.width(4.dp))
                        Text("Tambah Baris", color = palette.tealBright, style = MaterialTheme.typography.labelMedium)
                    }
                }

                if (editableItems.isEmpty() && !state.isExtracting) {
                    Surface(
                        color = palette.surfaceMid,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, palette.border)
                    ) {
                        Text(
                            text = "Daftar barang kosong — gambar nota tetap akan diteruskan dan tampil setelah karyawan menekan Siap.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        editableItems.forEachIndexed { idx, item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = item.name,
                                    onValueChange = { updated ->
                                        editableItems[idx] = item.copy(name = updated.take(120))
                                    },
                                    label = { Text("Barang #${idx + 1}") },
                                    singleLine = true,
                                    modifier = Modifier.weight(0.60f)
                                )
                                OutlinedTextField(
                                    value = item.quantity,
                                    onValueChange = { updated ->
                                        editableItems[idx] = item.copy(quantity = updated.take(48))
                                    },
                                    label = { Text("Jumlah") },
                                    singleLine = true,
                                    modifier = Modifier.weight(0.32f)
                                )
                                IconButton(
                                    onClick = { editableItems.removeAt(idx) },
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Hapus Baris", tint = palette.coralBright)
                                }
                            }
                        }
                    }
                }

                // Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isSending,
                        modifier = Modifier
                            .weight(0.35f)
                            .heightIn(min = 52.dp)
                    ) {
                        Text("Batal")
                    }
                    Button(
                        onClick = {
                            val cleanItems = editableItems
                                .map { it.copy(name = it.name.trim(), quantity = it.quantity.trim().ifBlank { "1" }) }
                                .filter { it.name.isNotBlank() }
                            val fallbackMsg = buildString {
                                if (noteMessage.isNotBlank()) append(noteMessage.trim())
                                else append("Order barang baru")
                                if (recipientName.isNotBlank()) append(" • $recipientName")
                            }.take(290)
                            onForward(
                                selectedTarget,
                                invoiceNumber.trim(),
                                recipientName.trim(),
                                fallbackMsg,
                                cleanItems
                            )
                        },
                        enabled = !isSending && !state.isExtracting && activeDevices.isNotEmpty(),
                        modifier = Modifier
                            .weight(0.65f)
                            .heightIn(min = 52.dp)
                            .testTag("confirm_forward_invoice_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.emerald,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Kirim Order")
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isSending) "Mengirim..." else "Kirim Order ke Karyawan",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (activeDevices.isEmpty()) {
                    Text(
                        text = "Belum ada perangkat Karyawan aktif yang terhubung ke ruang kerja ini.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.coralBright
                    )
                }
            }
        }
    }
}
