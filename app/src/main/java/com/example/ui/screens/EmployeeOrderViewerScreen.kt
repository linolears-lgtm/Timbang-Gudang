package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.ai.InvoiceChecklistExtractor
import com.example.domain.LanAlert
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Calm, completely SILENT order/picking checklist screen shown AFTER Karyawan taps "SIAP".
 * Displays strictly price-free items with large checkboxes + a "Lihat Gambar Nota" zoomable viewer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmployeeOrderViewerOverlay(
    order: LanAlert,
    onToggleItem: (itemId: String) -> Unit,
    onClose: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    var showZoomImage by remember(order.id) { mutableStateOf(false) }
    val decodedBitmap = remember(order.imageBase64) {
        InvoiceChecklistExtractor.decodeBase64Bitmap(order.imageBase64)
    }

    val checkedCount = order.checklistItems.count { it.checked }
    val totalCount = order.checklistItems.size
    val allDone = totalCount > 0 && checkedCount == totalCount

    BackHandler {
        if (showZoomImage) showZoomImage = false else onClose()
    }

    if (showZoomImage && decodedBitmap != null) {
        ZoomableInvoiceImageViewer(
            title = order.invoiceNumber.ifBlank { order.recipientName.ifBlank { "Gambar Nota" } },
            bitmap = decodedBitmap,
            onClose = { showZoomImage = false }
        )
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = palette.surfaceLow),
                title = {
                    Column {
                        Text(
                            text = order.recipientName.ifBlank { "Daftar Muat Barang" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                if (order.invoiceNumber.isNotBlank()) append("No: ${order.invoiceNumber} • ")
                                append("Dari ${order.senderName} (Mode Tenang)")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.emeraldBright
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("close_quiet_order_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup Daftar Order")
                    }
                }
            )
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Summary & Progress Card
            item {
                Surface(
                    color = if (allDone) palette.emeraldContainer else palette.surfaceLow,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, if (allDone) palette.emerald else palette.borderStrong)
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
                            Text(
                                text = "CHECKLIST BARANG (TANPA HARGA)",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (allDone) palette.emeraldBright else palette.amberBright,
                                fontWeight = FontWeight.Bold
                            )
                            if (totalCount > 0) {
                                Surface(
                                    color = if (allDone) palette.emerald else palette.amberContainer,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "$checkedCount / $totalCount SIAP",
                                        style = NumericTypography.badgeValue,
                                        color = if (allDone) MaterialTheme.colorScheme.onPrimary else palette.amberBright,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        if (order.message.isNotBlank()) {
                            Text(
                                text = order.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        if (decodedBitmap != null) {
                            OutlinedButton(
                                onClick = { showZoomImage = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("open_invoice_image_button"),
                                border = BorderStroke(1.dp, palette.teal)
                            ) {
                                Icon(Icons.Default.Image, contentDescription = "Lihat Gambar Nota", tint = palette.tealBright)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Lihat Gambar Nota Asli (Bisa Zoom)",
                                    color = palette.tealBright,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            if (order.checklistItems.isEmpty()) {
                item {
                    Surface(
                        color = palette.surfaceLow,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, palette.border)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Silakan lihat gambar nota di atas untuk rincian barang.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (decodedBitmap != null) {
                                Image(
                                    bitmap = decodedBitmap.asImageBitmap(),
                                    contentDescription = "Gambar Nota",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 420.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { showZoomImage = true }
                                )
                            }
                        }
                    }
                }
            } else {
                items(order.checklistItems, key = { it.id }) { item ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onToggleItem(item.id) }
                            .testTag("order_checklist_item_${item.id}"),
                        color = if (item.checked) palette.emeraldContainer.copy(alpha = 0.55f) else palette.surfaceLow,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            width = if (item.checked) 1.5.dp else 1.dp,
                            color = if (item.checked) palette.emerald else palette.border
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = if (item.checked) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = if (item.checked) "Sudah Disiapkan" else "Belum Disiapkan",
                                tint = if (item.checked) palette.emeraldBright else palette.textMuted,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (item.checked) palette.textMuted else MaterialTheme.colorScheme.onSurface,
                                textDecoration = if (item.checked) TextDecoration.LineThrough else TextDecoration.None,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                color = if (item.checked) palette.emeraldContainer else palette.amberContainer,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, if (item.checked) palette.emerald else palette.amber)
                            ) {
                                Text(
                                    text = item.quantity,
                                    style = NumericTypography.cellValue,
                                    fontWeight = FontWeight.Bold,
                                    color = if (item.checked) palette.emeraldBright else palette.amberBright,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = onClose,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("finish_quiet_order_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.emerald,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text(
                        text = if (allDone) "Semua Siap • Kembali ke Timbangan" else "Tutup & Kembali ke Timbangan",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun ZoomableInvoiceImageViewer(
    title: String,
    bitmap: android.graphics.Bitmap,
    onClose: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 4.5f)
                        scale = nextScale
                        offset = if (nextScale > 1f) {
                            Offset(offset.x + pan.x, offset.y + pan.y)
                        } else {
                            Offset.Zero
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Gambar Nota Zoomable",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y
                    )
            )
        }

        // Top overlay bar
        Surface(
            color = palette.surfaceLow.copy(alpha = 0.92f),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, palette.borderStrong),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$title • Cubit untuk Zoom",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = {
                        scale = 1f
                        offset = Offset.Zero
                    }) {
                        Icon(Icons.Default.RestartAlt, contentDescription = "Reset Zoom", tint = palette.amberBright)
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup Gambar", tint = palette.coralBright)
                    }
                }
            }
        }
    }
}

/**
 * Quiet picker dialog shown when Karyawan taps the top-bar "Order" button to reopen recent orders.
 */
@Composable
fun EmployeeRecentOrdersDialog(
    orders: List<LanAlert>,
    onSelectOrder: (LanAlert) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    val timeFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.forLanguageTag("id-ID")) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            color = palette.surfaceLow,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, palette.teal)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.ReceiptLong, contentDescription = null, tint = palette.tealBright)
                        Text(
                            text = "Order Masuk dari Admin",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup")
                    }
                }
                HorizontalDivider(color = palette.border)

                LazyColumn(
                    modifier = Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(orders, key = { it.id }) { ord ->
                        val done = ord.checklistItems.count { it.checked }
                        val tot = ord.checklistItems.size
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onDismiss()
                                    onSelectOrder(ord)
                                },
                            color = palette.surfaceMid,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, palette.borderStrong)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = ord.recipientName.ifBlank { ord.invoiceNumber.ifBlank { "Order Barang" } },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${timeFmt.format(Date(ord.sentAtMillis))} • ${if (ord.invoiceNumber.isNotBlank()) ord.invoiceNumber else ord.message}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (tot > 0) {
                                    Surface(
                                        color = if (done == tot) palette.emeraldContainer else palette.amberContainer,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = "$done/$tot",
                                            style = NumericTypography.badgeValue,
                                            color = if (done == tot) palette.emeraldBright else palette.amberBright,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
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
}
