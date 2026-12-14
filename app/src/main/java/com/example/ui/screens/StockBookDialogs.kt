package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.BookKeeperCsvParser
import com.example.domain.SmartStockCategorizer
import com.example.domain.StockCategory
import com.example.domain.StockFormatter
import com.example.domain.StockItem
import com.example.domain.StockMeta
import com.example.domain.StockStatus
import com.example.ui.components.bringIntoViewOnFocus
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography
import com.example.viewmodel.PendingCsvImportState

/**
 * Admin-only freshness banner shown on Dashboard (Antrean) and Buku Stok
 * when stock data has not been updated for more than 24 hours.
 */
@Composable
fun StockStaleReminderBanner(
    stockMeta: StockMeta,
    onImportCsvClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!stockMeta.isStaleOver24Hours()) return
    val palette = LocalIndustrialPalette.current
    val ageLabel = remember(stockMeta.lastStockUpdatedAtMillis) {
        StockFormatter.formatRelativeUpdateAge(stockMeta.lastStockUpdatedAtMillis)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("admin_stock_stale_banner"),
        color = palette.amberContainer.copy(alpha = 0.72f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.5.dp, palette.amber)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Schedule,
                    contentDescription = "Pengingat Pembaruan Stok",
                    tint = palette.amberBright,
                    modifier = Modifier.size(24.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Pengingat Pembaruan Buku Stok ($ageLabel)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.amberBright
                    )
                    Text(
                        text = "Data stok terakhir diperbarui lebih dari 1 hari lalu. Segera impor CSV terbaru dari Book Keeper agar stok dan harga tetap akurat.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            Button(
                onClick = onImportCsvClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.amber,
                    contentColor = MaterialTheme.colorScheme.onSecondary
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("stale_banner_import_button")
            ) {
                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Impor CSV Terbaru Sekarang", fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * Confirmation & Preview dialog shown to Admin after picking or sharing a Book Keeper CSV file.
 */
@Composable
fun AdminCsvImportConfirmDialog(
    state: PendingCsvImportState,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirmImport: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    val preview = state.preview

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        containerColor = palette.surfaceMid,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.UploadFile, contentDescription = null, tint = palette.emeraldBright)
                Text(
                    text = "Impor CSV Buku Stok",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "File: ${preview.fileName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.tealBright
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CsvStatTile(
                        label = "Total Valid",
                        value = "${preview.items.size}",
                        color = palette.emeraldBright,
                        modifier = Modifier.weight(1f)
                    )
                    CsvStatTile(
                        label = "Stok > 0",
                        value = "${preview.positiveCount}",
                        color = palette.tealBright,
                        modifier = Modifier.weight(1f)
                    )
                    CsvStatTile(
                        label = "Stok 0",
                        value = "${preview.zeroCount}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    CsvStatTile(
                        label = "Cek (?)",
                        value = "${preview.unknownCount}",
                        color = palette.amberBright,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(
                    text = "${preview.skippedRowsCount} baris non-barang (judul laporan, grup tanpa satuan UOM, & TOTAL VALUE) dibersihkan otomatis.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (preview.rememberedOverridesCount > 0) {
                    Surface(
                        color = palette.emeraldContainer.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, palette.emerald.copy(alpha = 0.65f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = palette.emeraldBright,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "${preview.rememberedOverridesCount} barang otomatis memakai kategori edit Admin sebelumnya.",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.emeraldBright
                            )
                        }
                    }
                }

                HorizontalDivider(color = palette.border)

                Text(
                    text = "HASIL KATEGORISASI PINTAR",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.emeraldBright,
                    fontWeight = FontWeight.Bold
                )

                StockCategory.entries.forEach { cat ->
                    val count = preview.categoryCounts[cat] ?: 0
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = cat.displayName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$count item",
                            style = NumericTypography.badgeValue,
                            color = if (count > 0) palette.emeraldBright else palette.textMuted
                        )
                    }
                }

                Surface(
                    color = palette.amberContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, palette.amber.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = palette.amberBright,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (state.isFromExternalShare) {
                                "Seluruh data Buku Stok lama akan diganti dengan isi CSV terbaru. Setelah menekan Impor, Anda langsung kembali ke aplikasi pengirim sambil data disimpan di latar belakang."
                            } else {
                                "Seluruh data Buku Stok lama akan diganti dengan isi CSV terbaru dan disinkronkan ke perangkat Karyawan sesuai izin kategori."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmImport,
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = palette.emerald),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_csv_import_button")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text("Impor & Ganti Stok", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isBusy,
                modifier = Modifier.testTag("cancel_csv_import_button")
            ) {
                Text("Batal")
            }
        }
    )
}

@Composable
private fun CsvStatTile(
    label: String,
    value: String,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    Surface(
        modifier = modifier,
        color = palette.surfaceLow,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, palette.border)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = value, style = NumericTypography.cellValue, color = color, fontWeight = FontWeight.Bold)
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Admin modal to grant or revoke Employee read access per stock category.
 */
@Composable
fun AdminCategoryPermissionsDialog(
    allowedCategories: Set<StockCategory>,
    itemCounts: Map<StockCategory, Int>,
    onToggleCategory: (StockCategory, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalIndustrialPalette.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceMid,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = palette.amberBright)
                Text(
                    text = "Izin Kategori Karyawan",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Matikan saklar untuk mencabut akses (revoke) kategori tertentu. Kategori yang dinonaktifkan otomatis tersembunyi dari daftar, filter, dan pencarian Karyawan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(2.dp))

                StockCategory.entries.forEach { category ->
                    val isAllowed = category in allowedCategories
                    val count = itemCounts[category] ?: 0

                    Surface(
                        color = palette.surfaceLow,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isAllowed) palette.emerald.copy(alpha = 0.5f) else palette.coral.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (isAllowed) Icons.Default.LockOpen else Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = if (isAllowed) palette.emeraldBright else palette.coralBright,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = category.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "$count barang • ${if (isAllowed) "Diizinkan" else "Dicabut (Tersembunyi)"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isAllowed) palette.emeraldBright else palette.coralBright
                                    )
                                }
                            }
                            Switch(
                                checked = isAllowed,
                                onCheckedChange = { checked -> onToggleCategory(category, checked) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                    checkedTrackColor = palette.emerald,
                                    uncheckedThumbColor = palette.coralBright,
                                    uncheckedTrackColor = palette.coralContainer
                                ),
                                modifier = Modifier.testTag("perm_switch_${category.id}")
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = palette.emerald),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Selesai", fontWeight = FontWeight.Bold)
            }
        }
    )
}

/**
 * Admin modal to add a new stock item or edit/re-categorize/fix '?' stock of an existing item.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdminStockItemEditDialog(
    initialItem: StockItem?,
    hasRememberedOverride: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (
        existingId: String?,
        name: String,
        category: StockCategory,
        status: StockStatus,
        units: Double?,
        uom: String,
        ratePerUnit: Double?,
        defaultSalePrice: Double,
        rememberCategory: Boolean
    ) -> Unit,
    onDelete: ((String) -> Unit)? = null
) {
    val palette = LocalIndustrialPalette.current
    val isEdit = initialItem != null

    var nameText by remember(initialItem?.id) { mutableStateOf(initialItem?.name.orEmpty()) }
    var uomText by remember(initialItem?.id) { mutableStateOf(initialItem?.uom ?: "Pcs") }
    var isUnknownStock by remember(initialItem?.id) { mutableStateOf(initialItem?.status == StockStatus.UNKNOWN) }
    var unitsText by remember(initialItem?.id) {
        mutableStateOf(
            if (initialItem == null) ""
            else if (initialItem.status == StockStatus.UNKNOWN || initialItem.units == null) ""
            else formatEditableNumber(initialItem.units)
        )
    }
    var rateText by remember(initialItem?.id) {
        mutableStateOf(initialItem?.ratePerUnit?.let { formatEditableNumber(it) }.orEmpty())
    }
    var salePriceText by remember(initialItem?.id) {
        mutableStateOf(initialItem?.defaultSalePrice?.takeIf { it > 0.0 }?.let { formatEditableNumber(it) }.orEmpty())
    }
    var selectedCategory by remember(initialItem?.id) {
        mutableStateOf(initialItem?.category ?: StockCategory.CAT_LAINNYA)
    }
    var manualCategoryChosen by remember(initialItem?.id, hasRememberedOverride) {
        mutableStateOf(hasRememberedOverride)
    }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceMid,
        title = {
            Text(
                text = if (isEdit) "Edit Barang Stok" else "Tambah Barang Stok",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { next ->
                        nameText = next
                        if (!manualCategoryChosen && next.isNotBlank()) {
                            selectedCategory = SmartStockCategorizer.categorize(next)
                        }
                    },
                    label = { Text("Nama Barang") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewOnFocus()
                        .testTag("stock_edit_name")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (manualCategoryChosen) {
                            "Kategori (Diingat lintas impor CSV)"
                        } else {
                            "Kategori (Otomatis dari Nama)"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (manualCategoryChosen) palette.emeraldBright else palette.tealBright,
                        modifier = Modifier.weight(1f)
                    )
                    if (manualCategoryChosen) {
                        TextButton(
                            onClick = {
                                manualCategoryChosen = false
                                selectedCategory = SmartStockCategorizer.categorize(nameText)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.testTag("reset_category_override_button")
                        ) {
                            Icon(
                                Icons.Default.RestartAlt,
                                contentDescription = "Reset Kategori Otomatis",
                                tint = palette.amberBright,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Reset Otomatis", style = MaterialTheme.typography.labelSmall, color = palette.amberBright)
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StockCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = {
                                selectedCategory = cat
                                manualCategoryChosen = true
                            },
                            label = { Text(cat.shortLabel, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.emeraldContainer,
                                selectedLabelColor = palette.emeraldBright
                            ),
                            modifier = Modifier.testTag("edit_cat_${cat.id}")
                        )
                    }
                }

                Text(
                    text = "Status Jumlah Stok",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !isUnknownStock,
                        onClick = { isUnknownStock = false },
                        label = { Text("Angka Stok") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = palette.emeraldContainer,
                            selectedLabelColor = palette.emeraldBright
                        )
                    )
                    FilterChip(
                        selected = isUnknownStock,
                        onClick = { isUnknownStock = true },
                        label = { Text("Tanda (?) Cek Fisik") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = palette.amberContainer,
                            selectedLabelColor = palette.amberBright
                        )
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = if (isUnknownStock) "?" else unitsText,
                        onValueChange = { if (!isUnknownStock) unitsText = it },
                        enabled = !isUnknownStock,
                        label = { Text("Jumlah Stok") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .bringIntoViewOnFocus()
                            .testTag("stock_edit_units")
                    )
                    OutlinedTextField(
                        value = uomText,
                        onValueChange = { uomText = it },
                        label = { Text("Satuan (UOM)") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(0.85f)
                            .bringIntoViewOnFocus()
                            .testTag("stock_edit_uom")
                    )
                }

                OutlinedTextField(
                    value = rateText,
                    onValueChange = { rateText = it },
                    label = { Text("Harga Modal / Beli (Khusus Admin)") },
                    prefix = { Text("Rp ") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewOnFocus()
                        .testTag("stock_edit_rate")
                )

                OutlinedTextField(
                    value = salePriceText,
                    onValueChange = { salePriceText = it },
                    label = { Text("Harga Jual (Default Sale Price)") },
                    prefix = { Text("Rp ") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewOnFocus()
                        .testTag("stock_edit_sale_price")
                )

                if (isEdit && onDelete != null) {
                    OutlinedButton(
                        onClick = { showDeleteConfirm = true },
                        border = BorderStroke(1.dp, palette.coral),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("stock_edit_delete_button")
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = palette.coralBright, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Hapus Barang Ini", color = palette.coralBright)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsedUnits = if (isUnknownStock) null else (BookKeeperCsvParser.parseNumber(unitsText) ?: 0.0)
                    val resolvedStatus = when {
                        isUnknownStock -> StockStatus.UNKNOWN
                        (parsedUnits ?: 0.0) < 0.0 -> StockStatus.UNKNOWN
                        (parsedUnits ?: 0.0) == 0.0 -> StockStatus.ZERO
                        else -> StockStatus.POSITIVE
                    }
                    val parsedRate = BookKeeperCsvParser.parseNumber(rateText)
                    val parsedSale = BookKeeperCsvParser.parseNumber(salePriceText) ?: 0.0
                    onSave(
                        initialItem?.id,
                        nameText,
                        selectedCategory,
                        resolvedStatus,
                        if (resolvedStatus == StockStatus.UNKNOWN) null else parsedUnits,
                        uomText,
                        parsedRate,
                        parsedSale,
                        manualCategoryChosen
                    )
                    onDismiss()
                },
                enabled = nameText.isNotBlank() && uomText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = palette.emerald),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("stock_edit_save_button")
            ) {
                Text("Simpan", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )

    if (showDeleteConfirm && initialItem != null && onDelete != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = palette.surfaceMid,
            title = { Text("Hapus Barang?") },
            text = { Text("Barang '${initialItem.name}' akan dihapus permanen dari Buku Stok.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(initialItem.id)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.coral)
                ) {
                    Text("Ya, Hapus")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Batal") }
            }
        )
    }
}

private fun formatEditableNumber(value: Double): String {
    val asLong = value.toLong()
    return if (kotlin.math.abs(value - asLong.toDouble()) < 0.005) {
        asLong.toString()
    } else {
        value.toString()
    }
}
