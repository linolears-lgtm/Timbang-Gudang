package com.example.ui.components

import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.NormalizedRect
import com.example.domain.OcrVisionVerifyState
import com.example.domain.SmartCameraUiState
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography
import java.util.Locale

/**
 * Interactive LCD Area Lock (ROI) & Camera Zoom Calibration Dialog.
 * Lets the operator drag & size an emerald target box precisely around the digital scale's
 * 7-segment LCD screen (e.g. `52.65` / `53.60 kg`) and adjust zoom, completely ignoring
 * distracting cardboard box numbers (`NW = 6.94 KG`, `GW = 8.32 KG`, `230mm`) outside the box.
 */
@Composable
fun LcdCalibrationRoiDialog(
    cameraState: SmartCameraUiState,
    initialRoi: NormalizedRect?,
    initialZoomRatio: Float,
    initialContrastBoost: Boolean,
    visionVerifyState: OcrVisionVerifyState,
    onAttachCalibrationPreview: (PreviewView?) -> Unit,
    onPreviewZoomChange: (Float) -> Unit,
    onRequestGeminiCheck: () -> Unit,
    onSaveCalibration: (roi: NormalizedRect?, zoomRatio: Float, contrastBoost: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    val maxZoom = cameraState.maxZoomRatio.coerceIn(1.5f, 5.0f)

    // Default centered-upper LCD box if user hasn't locked one yet
    val startRoi = initialRoi ?: NormalizedRect(0.24f, 0.22f, 0.76f, 0.44f)
    var roiLeft by remember { mutableFloatStateOf(startRoi.left) }
    var roiTop by remember { mutableFloatStateOf(startRoi.top) }
    var roiWidth by remember { mutableFloatStateOf(startRoi.width.coerceIn(0.14f, 0.88f)) }
    var roiHeight by remember { mutableFloatStateOf(startRoi.height.coerceIn(0.08f, 0.50f)) }
    var zoomRatio by remember { mutableFloatStateOf(initialZoomRatio.coerceIn(1.0f, maxZoom)) }
    var contrastBoost by remember { mutableStateOf(initialContrastBoost) }

    val currentRoi = NormalizedRect(
        left = roiLeft.coerceIn(0.02f, 0.96f - roiWidth),
        top = roiTop.coerceIn(0.02f, 0.96f - roiHeight),
        right = (roiLeft + roiWidth).coerceIn(0.12f, 0.98f),
        bottom = (roiTop + roiHeight).coerceIn(0.10f, 0.98f)
    )

    DisposableEffect(Unit) {
        onDispose {
            onAttachCalibrationPreview(null)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 16.dp),
            shape = RoundedCornerShape(18.dp),
            color = palette.surfaceLow,
            border = BorderStroke(1.5.dp, palette.teal)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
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
                        Icon(Icons.Default.CropFree, contentDescription = null, tint = palette.emeraldBright, modifier = Modifier.size(22.dp))
                        Column {
                            Text(
                                text = "Bidik & Kunci Area LCD",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Geser kotak hijau tepat ke angka timbangan agar angka kardus diabaikan",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("calibration_close_button")) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup Kalibrasi")
                    }
                }

                // Live Camera Viewport with Draggable Emerald ROI Box
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(3f / 4f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.Black)
                        .border(1.5.dp, palette.emerald, RoundedCornerShape(14.dp))
                        .pointerInput(roiWidth, roiHeight) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val dx = dragAmount.x / size.width.toFloat().coerceAtLeast(1f)
                                val dy = dragAmount.y / size.height.toFloat().coerceAtLeast(1f)
                                roiLeft = (roiLeft + dx).coerceIn(0.02f, (0.98f - roiWidth).coerceAtLeast(0.02f))
                                roiTop = (roiTop + dy).coerceIn(0.02f, (0.98f - roiHeight).coerceAtLeast(0.02f))
                            }
                        }
                        .testTag("calibration_preview_viewport")
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PreviewView(ctx).apply {
                                scaleType = PreviewView.ScaleType.FILL_CENTER
                                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                onAttachCalibrationPreview(this)
                            }
                        },
                        update = { view -> onAttachCalibrationPreview(view) },
                        modifier = Modifier.fillMaxSize()
                    )

                    // Scrim outside ROI + sharp emerald viewfinder corners
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val rx = currentRoi.left * size.width
                        val ry = currentRoi.top * size.height
                        val rw = currentRoi.width * size.width
                        val rh = currentRoi.height * size.height
                        val scrim = Color.Black.copy(alpha = 0.54f)

                        // Top / Bottom / Left / Right darkened scrim outside the ROI window
                        drawRect(color = scrim, topLeft = Offset.Zero, size = Size(size.width, ry))
                        drawRect(color = scrim, topLeft = Offset(0f, ry + rh), size = Size(size.width, (size.height - ry - rh).coerceAtLeast(0f)))
                        drawRect(color = scrim, topLeft = Offset(0f, ry), size = Size(rx, rh))
                        drawRect(color = scrim, topLeft = Offset(rx + rw, ry), size = Size((size.width - rx - rw).coerceAtLeast(0f), rh))

                        // Main ROI outline
                        drawRect(
                            color = palette.emeraldBright,
                            topLeft = Offset(rx, ry),
                            size = Size(rw, rh),
                            style = Stroke(width = 4f)
                        )
                    }

                    // Live OCR readout overlay badge
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp),
                        color = Color.Black.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (cameraState.focusLocked) palette.emeraldBright else palette.amber)
                    ) {
                        Text(
                            text = if (cameraState.detectedTextPreview.isNotBlank()) {
                                "Terbaca: ${cameraState.detectedTextPreview} kg • Zoom ${String.format(Locale.US, "%.1f", zoomRatio)}x"
                            } else {
                                "Geser kotak ke layar LCD • Zoom ${String.format(Locale.US, "%.1f", zoomRatio)}x"
                            },
                            style = NumericTypography.badgeValue,
                            color = if (cameraState.focusLocked) palette.emeraldBright else Color.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                // ROI Size Fine-Tuning Controls (easy one-handed thumb adjustment)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SizeAdjustChip(
                        label = "Lebar",
                        onMinus = {
                            roiWidth = (roiWidth - 0.06f).coerceIn(0.14f, 0.88f)
                            roiLeft = roiLeft.coerceIn(0.02f, 0.98f - roiWidth)
                        },
                        onPlus = {
                            roiWidth = (roiWidth + 0.06f).coerceIn(0.14f, 0.88f)
                            roiLeft = roiLeft.coerceIn(0.02f, 0.98f - roiWidth)
                        },
                        modifier = Modifier.weight(1f)
                    )
                    SizeAdjustChip(
                        label = "Tinggi",
                        onMinus = {
                            roiHeight = (roiHeight - 0.04f).coerceIn(0.08f, 0.48f)
                            roiTop = roiTop.coerceIn(0.02f, 0.98f - roiHeight)
                        },
                        onPlus = {
                            roiHeight = (roiHeight + 0.04f).coerceIn(0.08f, 0.48f)
                            roiTop = roiTop.coerceIn(0.02f, 0.98f - roiHeight)
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                // Camera Zoom Slider & Quick Presets
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Zoom Kamera: ${String.format(Locale.US, "%.1f", zoomRatio)}x",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(1.0f, 1.5f, 2.0f, 3.0f).filter { it <= maxZoom + 0.05f }.forEach { preset ->
                                val clamped = preset.coerceAtMost(maxZoom)
                                val selected = kotlin.math.abs(zoomRatio - clamped) < 0.12f
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            zoomRatio = clamped
                                            onPreviewZoomChange(clamped)
                                        },
                                    color = if (selected) palette.tealContainer else palette.surfaceMid,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, if (selected) palette.tealBright else palette.border)
                                ) {
                                    Text(
                                        text = "${String.format(Locale.US, "%.1f", clamped)}x",
                                        style = NumericTypography.badgeValue,
                                        color = if (selected) palette.tealBright else palette.textMuted,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                    Slider(
                        value = zoomRatio,
                        onValueChange = { next ->
                            zoomRatio = next
                            onPreviewZoomChange(next)
                        },
                        valueRange = 1.0f..maxZoom,
                        colors = SliderDefaults.colors(
                            thumbColor = palette.tealBright,
                            activeTrackColor = palette.tealBright
                        ),
                        modifier = Modifier.testTag("calibration_zoom_slider")
                    )
                }

                // 7-Segment LCD Contrast Boost Switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Penguatan Kontras LCD 7-Segmen", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Mempertajam angka abu gelap di layar LCD perak jarak menengah",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = contrastBoost,
                        onCheckedChange = { contrastBoost = it }
                    )
                }

                // Optional quick Gemini Vision test right inside calibration
                OutlinedButton(
                    onClick = onRequestGeminiCheck,
                    enabled = visionVerifyState !is OcrVisionVerifyState.Analyzing,
                    border = BorderStroke(1.dp, palette.teal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("calibration_gemini_test_button")
                ) {
                    if (visionVerifyState is OcrVisionVerifyState.Analyzing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.tealBright)
                        Spacer(Modifier.width(8.dp))
                        Text("Membaca LCD via Gemini Vision...", color = palette.tealBright)
                    } else {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = palette.tealBright, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Tes Baca AI (Gemini Vision)", color = palette.tealBright, fontWeight = FontWeight.Bold)
                    }
                }

                if (visionVerifyState is OcrVisionVerifyState.Success) {
                    Text(
                        text = "Hasil AI: ${String.format(Locale.US, "%.2f", visionVerifyState.weightKg)} ${visionVerifyState.unit} (${visionVerifyState.confidence})",
                        style = NumericTypography.cellValue,
                        color = palette.emeraldBright
                    )
                } else if (visionVerifyState is OcrVisionVerifyState.Error) {
                    Text(
                        text = visionVerifyState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.coralBright
                    )
                }

                // Primary Save / Unlock Action Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onPreviewZoomChange(1.0f)
                            onSaveCalibration(null, 1.0f, contrastBoost)
                            onDismiss()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("calibration_unlock_button"),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Mode Otomatis", maxLines = 1)
                    }

                    Button(
                        onClick = {
                            onSaveCalibration(currentRoi, zoomRatio, contrastBoost)
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.emerald),
                        modifier = Modifier
                            .weight(1.2f)
                            .heightIn(min = 48.dp)
                            .testTag("calibration_lock_roi_button"),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Kunci Area LCD", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun SizeAdjustChip(
    label: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    Surface(
        modifier = modifier,
        color = palette.surfaceMid,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, palette.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onMinus, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Remove, contentDescription = "Perkecil $label", modifier = Modifier.size(18.dp))
            }
            Text(text = label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onPlus, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Add, contentDescription = "Perbesar $label", modifier = Modifier.size(18.dp))
            }
        }
    }
}
