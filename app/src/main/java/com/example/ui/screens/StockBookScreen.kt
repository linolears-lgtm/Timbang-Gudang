package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.StockCategory
import com.example.domain.StockCategoryOverrides
import com.example.domain.StockFilterMode
import com.example.domain.StockFormatter
import com.example.domain.StockItem
import com.example.domain.StockMeta
import com.example.domain.StockStatus
import com.example.ui.components.bringIntoViewOnFocus
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography
import java.util.Locale

/**
 * Responsive Smart Stock Book screen shared by Admin (full control, cost price & category revocation)
 * and Employee (strictly read-only, permitted categories only, sale price only).
 */
@Composable
fun StockBookScreen(
    isAdmin: Boolean,
    items: List<StockItem>,
    stockMeta: StockMeta,
    stockOverrides: StockCategoryOverrides = StockCategoryOverrides(),
    isBusy: Boolean,
    onPickCsvUri: (Uri) -> Unit = {},
    onSaveItem: (
        existingId: String?,
        name: String,
        category: StockCategory,
        status: StockStatus,
        units: Double?,
        uom: String,
        ratePerUnit: Double?,
        defaultSalePrice: Double,
        rememberCategory: Boolean
    ) -> Unit = { _, _, _, _, _, _, _, _, _ -> },
    onDeleteItem: (String) -> Unit = {},
    onToggleCategoryPermission: (StockCategory, Boolean) -> Unit = { _, _ -> }
) {
    val palette = LocalIndustrialPalette.current

    var searchQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf(StockFilterMode.DEFAULT_ACTIVE) }
    var selectedCategory by remember { mutableStateOf<StockCategory?>(null) }
    var showPermissionsDialog by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<StockItem?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    val csvPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            onPickCsvUri(uri)
        }
    }

    val openCsvPicker: () -> Unit = {
        csvPickerLauncher.launch(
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

    // Defense-in-depth: Employee only ever sees allowed categories in items, filters, and search
    val accessibleCategories = remember(isAdmin, stockMeta.allowedCategories) {
        if (isAdmin) StockCategory.entries else StockCategory.entries.filter { it in stockMeta.allowedCategories }
    }

    // If Admin revokes the category currently selected by Employee, immediately reset selection
    LaunchedEffect(isAdmin, stockMeta.allowedCategories, selectedCategory) {
        if (!isAdmin && selectedCategory != null && selectedCategory !in stockMeta.allowedCategories) {
            selectedCategory = null
        }
    }

    val accessibleItems = remember(isAdmin, items, stockMeta.allowedCategories) {
        if (isAdmin) items else items.filter { it.category in stockMeta.allowedCategories }
    }

    val categoryCounts = remember(accessibleItems) {
        StockCategory.entries.associateWith { cat -> accessibleItems.count { it.category == cat } }
    }

    val filteredItems = remember(accessibleItems, filterMode, selectedCategory, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.US)
        accessibleItems.filter { item ->
            val matchesStatus = when (filterMode) {
                StockFilterMode.DEFAULT_ACTIVE -> item.status == StockStatus.POSITIVE || item.status == StockStatus.UNKNOWN
                StockFilterMode.AVAILABLE_ONLY -> item.status == StockStatus.POSITIVE
                StockFilterMode.ZERO_ONLY -> item.status == StockStatus.ZERO
                StockFilterMode.UNKNOWN_ONLY -> item.status == StockStatus.UNKNOWN
            }
            val matchesCategory = selectedCategory == null || item.category == selectedCategory
            val matchesQuery = q.isBlank() ||
                item.name.lowercase(Locale.US).contains(q) ||
                item.uom.lowercase(Locale.US).contains(q) ||
                item.category.displayName.lowercase(Locale.US).contains(q)
            matchesStatus && matchesCategory && matchesQuery
        }.sortedWith(
            // Put '?' items neatly surfaced or alphabetical within status depending on filter
            compareBy<StockItem> {
                if (filterMode == StockFilterMode.DEFAULT_ACTIVE && it.status == StockStatus.UNKNOWN) 0 else 1
            }.thenBy { it.name.lowercase(Locale.US) }
        )
    }

    val positiveCount = remember(accessibleItems) { accessibleItems.count { it.status == StockStatus.POSITIVE } }
    val zeroCount = remember(accessibleItems) { accessibleItems.count { it.status == StockStatus.ZERO } }
    val unknownCount = remember(accessibleItems) { accessibleItems.count { it.status == StockStatus.UNKNOWN } }
    val totalValuation = remember(isAdmin, accessibleItems) {
        if (!isAdmin) 0.0 else accessibleItems.sumOf { it.assetValuation }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(if (isAdmin) "admin_stock_book_list" else "employee_stock_book_list"),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Admin > 24h Stale Data Reminder Banner
        if (isAdmin && stockMeta.isStaleOver24Hours()) {
            item(key = "stale_banner") {
                StockStaleReminderBanner(
                    stockMeta = stockMeta,
                    onImportCsvClick = openCsvPicker
                )
            }
        }

        // 2. Role Summary & Admin Action Bar
        item(key = "header_summary") {
            if (isAdmin) {
                AdminStockSummaryCard(
                    totalItems = accessibleItems.size,
                    unknownCount = unknownCount,
                    totalValuation = totalValuation,
                    lastUpdatedMillis = stockMeta.lastStockUpdatedAtMillis,
                    allowedCatCount = stockMeta.allowedCategories.size,
                    isBusy = isBusy,
                    onImportCsv = openCsvPicker,
                    onOpenPermissions = { showPermissionsDialog = true },
                    onAddItem = { showAddDialog = true }
                )
            } else {
                EmployeeStockInfoBanner(
                    visibleItemCount = accessibleItems.size,
                    allowedCatCount = accessibleCategories.size,
                    lastUpdatedMillis = stockMeta.lastStockUpdatedAtMillis
                )
            }
        }

        // 3. Search Bar
        item(key = "search_bar") {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Cari nama barang atau satuan...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Cari") },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Clear, contentDescription = "Hapus pencarian")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .bringIntoViewOnFocus()
                    .testTag("stock_search_input")
            )
        }

        // 4. Quick Status Filter Chips (>0 & ?, >0, 0, ?)
        item(key = "status_filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatusFilterChip(
                    selected = filterMode == StockFilterMode.DEFAULT_ACTIVE,
                    label = "Tersedia & ? (${positiveCount + unknownCount})",
                    accentColor = palette.emeraldBright,
                    containerColor = palette.emeraldContainer,
                    testTag = "filter_default_active",
                    onClick = { filterMode = StockFilterMode.DEFAULT_ACTIVE }
                )
                StatusFilterChip(
                    selected = filterMode == StockFilterMode.AVAILABLE_ONLY,
                    label = "Semua Tersedia >0 ($positiveCount)",
                    accentColor = palette.tealBright,
                    containerColor = palette.tealContainer,
                    testTag = "filter_available_only",
                    onClick = { filterMode = StockFilterMode.AVAILABLE_ONLY }
                )
                StatusFilterChip(
                    selected = filterMode == StockFilterMode.UNKNOWN_ONLY,
                    label = "Bermasalah ? ($unknownCount)",
                    accentColor = palette.amberBright,
                    containerColor = palette.amberContainer,
                    testTag = "filter_unknown_only",
                    onClick = { filterMode = StockFilterMode.UNKNOWN_ONLY }
                )
                StatusFilterChip(
                    selected = filterMode == StockFilterMode.ZERO_ONLY,
                    label = "Stok Kosong 0 ($zeroCount)",
                    accentColor = MaterialTheme.colorScheme.onSurface,
                    containerColor = palette.surfaceHigh,
                    testTag = "filter_zero_only",
                    onClick = { filterMode = StockFilterMode.ZERO_ONLY }
                )
            }
        }

        // 5. Category Filter Chips (Employee sees ONLY permitted categories)
        if (accessibleCategories.isNotEmpty()) {
            item(key = "category_filters") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text("Semua Kategori") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = palette.tealContainer,
                            selectedLabelColor = palette.tealBright
                        ),
                        modifier = Modifier.testTag("cat_chip_all")
                    )
                    accessibleCategories.forEach { cat ->
                        val isRevokedForEmp = isAdmin && cat !in stockMeta.allowedCategories
                        val count = categoryCounts[cat] ?: 0
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                            leadingIcon = if (isRevokedForEmp) {
                                {
                                    Icon(
                                        Icons.Default.Lock,
                                        contentDescription = "Tersembunyi dari Karyawan",
                                        tint = palette.coralBright,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            } else null,
                            label = { Text("${cat.shortLabel} ($count)") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.emeraldContainer,
                                selectedLabelColor = palette.emeraldBright
                            ),
                            modifier = Modifier.testTag("cat_chip_${cat.id}")
                        )
                    }
                }
            }
        }

        // 6. Empty State or Item Cards
        if (filteredItems.isEmpty()) {
            item(key = "empty_stock") {
                EmptyStockBookCard(
                    isAdmin = isAdmin,
                    hasAnyAccessibleItems = accessibleItems.isNotEmpty(),
                    hasAllowedCategories = accessibleCategories.isNotEmpty(),
                    filterMode = filterMode,
                    onImportCsv = openCsvPicker
                )
            }
        } else {
            item(key = "result_count") {
                Text(
                    text = "MENAMPILKAN ${filteredItems.size} BARANG",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            items(filteredItems, key = { it.id }) { item ->
                StockItemCard(
                    item = item,
                    isAdmin = isAdmin,
                    isCategoryRevoked = isAdmin && item.category !in stockMeta.allowedCategories,
                    isCategoryRemembered = isAdmin && stockOverrides.hasOverride(item.name, item.uom),
                    onClick = if (isAdmin) {
                        { editingItem = item }
                    } else null
                )
            }
        }

        item(key = "bottom_spacer") {
            Spacer(Modifier.height(16.dp))
        }
    }

    if (isAdmin && showPermissionsDialog) {
        AdminCategoryPermissionsDialog(
            allowedCategories = stockMeta.allowedCategories,
            itemCounts = categoryCounts,
            onToggleCategory = onToggleCategoryPermission,
            onDismiss = { showPermissionsDialog = false }
        )
    }

    if (isAdmin && showAddDialog) {
        AdminStockItemEditDialog(
            initialItem = null,
            hasRememberedOverride = false,
            onDismiss = { showAddDialog = false },
            onSave = onSaveItem
        )
    }

    if (isAdmin && editingItem != null) {
        val currentEdit = editingItem!!
        AdminStockItemEditDialog(
            initialItem = currentEdit,
            hasRememberedOverride = stockOverrides.hasOverride(currentEdit.name, currentEdit.uom),
            onDismiss = { editingItem = null },
            onSave = onSaveItem,
            onDelete = onDeleteItem
        )
    }
}

@Composable
private fun AdminStockSummaryCard(
    totalItems: Int,
    unknownCount: Int,
    totalValuation: Double,
    lastUpdatedMillis: Long?,
    allowedCatCount: Int,
    isBusy: Boolean,
    onImportCsv: () -> Unit,
    onOpenPermissions: () -> Unit,
    onAddItem: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    Surface(
        color = palette.surfaceLow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier.fillMaxWidth()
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
                        text = "Buku Stok Pintar",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Update terakhir: ${StockFormatter.formatRelativeUpdateAge(lastUpdatedMillis)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (unknownCount > 0) {
                    Surface(
                        color = palette.amberContainer,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, palette.amber)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.WarningAmber, contentDescription = null, tint = palette.amberBright, modifier = Modifier.size(14.dp))
                            Text("$unknownCount Cek ?", style = NumericTypography.badgeValue, color = palette.amberBright)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("TOTAL BARANG", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("$totalItems SKU", style = NumericTypography.totalWeight, color = palette.emeraldBright)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("VALUASI MODAL (ADMIN)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = StockFormatter.formatRupiah(totalValuation),
                        style = NumericTypography.totalWeight,
                        color = palette.tealBright
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onImportCsv,
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.emerald),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1.1f)
                        .heightIn(min = 48.dp)
                        .testTag("admin_import_csv_button")
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Impor CSV", fontWeight = FontWeight.Bold, maxLines = 1)
                }

                OutlinedButton(
                    onClick = onOpenPermissions,
                    border = BorderStroke(1.dp, palette.amber),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("admin_category_permissions_button")
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = palette.amberBright, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Izin ($allowedCatCount/8)", color = palette.amberBright, maxLines = 1)
                }

                OutlinedButton(
                    onClick = onAddItem,
                    border = BorderStroke(1.dp, palette.teal),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("admin_add_stock_item_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Tambah Barang", tint = palette.tealBright, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun EmployeeStockInfoBanner(
    visibleItemCount: Int,
    allowedCatCount: Int,
    lastUpdatedMillis: Long?
) {
    val palette = LocalIndustrialPalette.current
    Surface(
        color = palette.tealContainer.copy(alpha = 0.4f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, palette.teal.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Default.MenuBook, contentDescription = null, tint = palette.tealBright, modifier = Modifier.size(24.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Buku Stok • Lihat Saja ($visibleItemCount barang)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = palette.tealBright
                )
                Text(
                    text = "$allowedCatCount kategori diizinkan Admin • Update: ${StockFormatter.formatRelativeUpdateAge(lastUpdatedMillis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun StatusFilterChip(
    selected: Boolean,
    label: String,
    accentColor: androidx.compose.ui.graphics.Color,
    containerColor: androidx.compose.ui.graphics.Color,
    testTag: String,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = containerColor,
            selectedLabelColor = accentColor
        ),
        modifier = Modifier.testTag(testTag)
    )
}

@Composable
private fun StockItemCard(
    item: StockItem,
    isAdmin: Boolean,
    isCategoryRevoked: Boolean,
    isCategoryRemembered: Boolean = false,
    onClick: (() -> Unit)?
) {
    val palette = LocalIndustrialPalette.current
    val isUnknown = item.status == StockStatus.UNKNOWN
    val isZero = item.status == StockStatus.ZERO

    val borderColor = when {
        isUnknown -> palette.amber.copy(alpha = 0.85f)
        isZero -> palette.border
        else -> palette.borderStrong
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .let { mod -> if (onClick != null) mod.clickable(onClick = onClick) else mod }
            .testTag("stock_item_${item.id}"),
        color = palette.surfaceLow,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, borderColor)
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
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = palette.surfaceHigh,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = item.category.shortLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.tealBright,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        if (isCategoryRemembered) {
                            Surface(
                                color = palette.emeraldContainer.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "Diingat",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.emeraldBright,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (isCategoryRevoked) {
                            Surface(
                                color = palette.coralContainer,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(Icons.Default.Lock, contentDescription = "Tersembunyi", tint = palette.coralBright, modifier = Modifier.size(11.dp))
                                    Text("Disembunyikan", style = MaterialTheme.typography.labelSmall, color = palette.coralBright)
                                }
                            }
                        }
                    }
                }

                // Stock Quantity / '?' Warning Badge
                Surface(
                    color = when {
                        isUnknown -> palette.amberContainer
                        isZero -> palette.surfaceHigh
                        else -> palette.emeraldContainer
                    },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.dp,
                        when {
                            isUnknown -> palette.amber
                            isZero -> palette.borderStrong
                            else -> palette.emerald
                        }
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (isUnknown) {
                                Icon(
                                    Icons.Default.WarningAmber,
                                    contentDescription = "Perlu Cek Fisik",
                                    tint = palette.amberBright,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = StockFormatter.formatUnits(item.units, item.status),
                                style = NumericTypography.cellValue,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    isUnknown -> palette.amberBright
                                    isZero -> palette.textMuted
                                    else -> palette.emeraldBright
                                }
                            )
                            Text(
                                text = item.uom,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isUnknown) {
                            Text(
                                text = "Perlu Cek Fisik",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.amberBright
                            )
                        }
                    }
                }
            }

            // Pricing Row: Employee sees ONLY Harga Jual; Admin sees Harga Jual + Harga Modal (RATE/UNIT)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "HARGA JUAL",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (item.defaultSalePrice > 0.0) StockFormatter.formatRupiah(item.defaultSalePrice) else "-",
                        style = NumericTypography.cellValue,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (isAdmin) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "HARGA MODAL",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.amberBright
                            )
                            Text(
                                text = StockFormatter.formatRupiah(item.ratePerUnit),
                                style = NumericTypography.cellValue,
                                color = palette.amberBright
                            )
                        }
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "Edit Barang",
                            tint = palette.tealBright,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyStockBookCard(
    isAdmin: Boolean,
    hasAnyAccessibleItems: Boolean,
    hasAllowedCategories: Boolean,
    filterMode: StockFilterMode,
    onImportCsv: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    Surface(
        color = palette.surfaceLow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.MenuBook,
                contentDescription = null,
                tint = palette.emeraldBright,
                modifier = Modifier.size(44.dp)
            )
            val title = when {
                !isAdmin && !hasAllowedCategories -> "Semua Kategori Sedang Dibatasi Admin"
                !hasAnyAccessibleItems -> "Buku Stok Belum Terisi"
                else -> "Tidak Ada Barang Cocok"
            }
            val desc = when {
                !isAdmin && !hasAllowedCategories ->
                    "Admin belum mengaktifkan izin kategori untuk perangkat Karyawan."
                !hasAnyAccessibleItems && isAdmin ->
                    "Impor file CSV 'Inventory Summary' dari Book Keeper (atau bagikan langsung lewat menu Share) untuk mengisi Buku Stok otomatis."
                !hasAnyAccessibleItems ->
                    "Admin belum mengimpor data Buku Stok terbaru."
                filterMode == StockFilterMode.ZERO_ONLY ->
                    "Tidak ada barang dengan stok 0 pada filter saat ini."
                filterMode == StockFilterMode.UNKNOWN_ONLY ->
                    "Bagus! Tidak ada barang dengan stok bermasalah (?) pada filter saat ini."
                else ->
                    "Coba ubah kata kunci pencarian, kategori, atau filter status stok."
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (isAdmin && !hasAnyAccessibleItems) {
                Button(
                    onClick = onImportCsv,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.emerald),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Impor CSV Book Keeper", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
