package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.AuditPhotoRecord
import com.example.domain.AutoWeighPhase
import com.example.domain.GlobalOcrStats
import com.example.domain.OcrLearningProfile
import com.example.domain.OcrVisionVerifyState
import com.example.domain.OcrWeighConfig
import com.example.domain.OcrWeighMode
import com.example.domain.OcrWeighUiState
import com.example.domain.WeighingCalculator
import com.example.domain.WeightDecimalPrecision
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Optional Camera OCR Weighing Control Card (mirrors Bluetooth Scale UX):
 * - Mode switcher: Mati | Stabil OK | Auto-Cycle
 * - Live OCR numeric readout with stability countdown progress
 * - In STABLE_OK: one-tap "Ambil Berat (OK)" + optional auto-fill on stable
 * - In AUTO_CYCLE: full hands-free continuous cycle (Berat > min -> Stabil N dtk -> Reset 0)
 * - Quick access to parameter tuning dialog (min weight, duration sec, tolerance, zero-reset, precision).
 */
@Composable
fun OcrWeighControlCard(
    ocrState: OcrWeighUiState,
    targetCellNumber: Int,
    cameraActive: Boolean,
    onSetMode: (OcrWeighMode) -> Unit,
    onConfirmStableOk: (Double) -> Unit,
    onResetCycle: () -> Unit,
    onOpenSettings: () -> Unit,
    learningProfile: OcrLearningProfile = OcrLearningProfile(),
    globalOcrStats: GlobalOcrStats = GlobalOcrStats(),
    allowCalibration: Boolean = true,
    visionVerifyState: OcrVisionVerifyState = OcrVisionVerifyState.Idle,
    onOpenCalibration: () -> Unit = {},
    onRequestGeminiCheck: () -> Unit = {},
    onClearVisionVerify: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    val config = ocrState.config
    val isEnabled = config.mode != OcrWeighMode.OFF

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("ocr_weigh_control_card"),
        color = palette.surfaceLow,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (isEnabled) 1.5.dp else 1.dp,
            color = when {
                !isEnabled -> palette.border
                config.mode == OcrWeighMode.AUTO_CYCLE && ocrState.autoCycleRuntime.phase == AutoWeighPhase.LOCKED_WAITING_ZERO -> palette.amberBright
                ocrState.isStableOk || ocrState.autoCycleRuntime.phase == AutoWeighPhase.STABILIZING -> palette.emeraldBright
                else -> palette.teal
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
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
                    Icon(
                        Icons.Default.DocumentScanner,
                        contentDescription = "Timbang Kamera OCR",
                        tint = if (isEnabled) palette.emeraldBright else palette.tealBright,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Timbang via Kamera (OCR)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Default.Psychology,
                                contentDescription = null,
                                tint = palette.tealBright,
                                modifier = Modifier.size(12.dp)
                            )
                            val totalSamples = globalOcrStats.totalGlobalSamples.coerceAtLeast(learningProfile.totalLearnedSamples)
                            val cloudBadgeText = when {
                                totalSamples > 0 && globalOcrStats.exemplarCount > 0 ->
                                    "Cloud Global • $totalSamples sampel • ${globalOcrStats.exemplarCount} foto contoh"
                                totalSamples > 0 ->
                                    "Cloud Global • $totalSamples sampel • ${learningProfile.dominantDecimalPlaces} desimal"
                                globalOcrStats.exemplarCount > 0 ->
                                    "Cloud Global • ${globalOcrStats.exemplarCount} foto contoh LCD"
                                else ->
                                    "Cloud Global Aktif • Belajar Otomatis"
                            }
                            Text(
                                text = cloudBadgeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.tealBright,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("ocr_weigh_settings_button")
                ) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = "Pengaturan Kamera OCR",
                        tint = palette.amberBright,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Mode selector strip: Mati | Stabil OK | Auto-Cycle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OcrWeighMode.entries.forEach { modeOption ->
                    val selected = config.mode == modeOption
                    val chipBg = when {
                        selected && modeOption == OcrWeighMode.OFF -> palette.surfaceHigh
                        selected && modeOption == OcrWeighMode.STABLE_OK -> palette.tealContainer
                        selected && modeOption == OcrWeighMode.AUTO_CYCLE -> palette.emeraldContainer
                        else -> palette.surfaceMid
                    }
                    val chipFg = when {
                        selected && modeOption == OcrWeighMode.OFF -> MaterialTheme.colorScheme.onSurface
                        selected && modeOption == OcrWeighMode.STABLE_OK -> palette.tealBright
                        selected && modeOption == OcrWeighMode.AUTO_CYCLE -> palette.emeraldBright
                        else -> palette.textMuted
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSetMode(modeOption) }
                            .testTag("ocr_mode_${modeOption.id.lowercase()}"),
                        color = chipBg,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (selected) chipFg else palette.border)
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
                            Text(
                                text = modeOption.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = chipFg,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = isEnabled) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!cameraActive) {
                        Text(
                            text = "Aktifkan kamera audit (boleh mode Hide) agar angka indikator terbaca otomatis.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.amberBright
                        )
                    } else {
                        // Live OCR Readout + Target Cell
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "PEMBACAAN OCR • TARGET #$targetCellNumber",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (ocrState.isDetected) "${ocrState.formattedLiveWeight} kg" else "-- kg",
                                    style = NumericTypography.totalWeight,
                                    color = when {
                                        ocrState.isStableOk -> palette.emeraldBright
                                        ocrState.isDetected -> palette.amberBright
                                        else -> palette.textMuted
                                    }
                                )
                            }

                            if (config.mode == OcrWeighMode.STABLE_OK) {
                                val canCapture = ocrState.isDetected && (ocrState.liveWeightKg ?: 0.0) >= config.minThresholdWeight
                                Button(
                                    onClick = {
                                        val w = ocrState.liveWeightKg ?: return@Button
                                        onConfirmStableOk(w)
                                    },
                                    enabled = canCapture,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (ocrState.isStableOk) palette.emerald else palette.teal,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("ocr_stable_ok_button")
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (ocrState.isStableOk) "STABIL OK" else "Ambil Berat",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            } else {
                                // AUTO_CYCLE phase badge + quick reset
                                val phase = ocrState.autoCycleRuntime.phase
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Surface(
                                        color = when (phase) {
                                            AutoWeighPhase.WAITING_FOR_LOAD -> palette.surfaceMid
                                            AutoWeighPhase.STABILIZING -> palette.emeraldContainer
                                            AutoWeighPhase.LOCKED_WAITING_ZERO -> palette.amberContainer
                                        },
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = when (phase) {
                                                AutoWeighPhase.WAITING_FOR_LOAD -> "Tunggu ≥${WeighingCalculator.formatKg(config.minThresholdWeight)}"
                                                AutoWeighPhase.STABILIZING -> "Stabilisasi..."
                                                AutoWeighPhase.LOCKED_WAITING_ZERO -> "Tunggu Nol (0)"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = when (phase) {
                                                AutoWeighPhase.WAITING_FOR_LOAD -> palette.textMuted
                                                AutoWeighPhase.STABILIZING -> palette.emeraldBright
                                                AutoWeighPhase.LOCKED_WAITING_ZERO -> palette.amberBright
                                            },
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                        )
                                    }
                                    if (phase == AutoWeighPhase.LOCKED_WAITING_ZERO) {
                                        IconButton(
                                            onClick = onResetCycle,
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = "Reset Siklus OCR", tint = palette.amberBright)
                                        }
                                    }
                                }
                            }
                        }

                        // Stability progress bar
                        val requiredMs = (config.stabilityDurationSeconds.coerceIn(1, 30) * 1000L).toFloat()
                        val elapsedMs = if (config.mode == OcrWeighMode.AUTO_CYCLE) {
                            ocrState.autoCycleRuntime.stabilizingElapsedMs.toFloat()
                        } else {
                            ocrState.stableOkElapsedMs.toFloat()
                        }
                        val progress = (elapsedMs / requiredMs).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = if (progress >= 1f) palette.emeraldBright else palette.amberBright,
                            trackColor = palette.surfaceHigh
                        )

                        // Quick LCD ROI Lock (hidden when Employee camera is Admin-locked) + On-Demand Gemini Vision Verify Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (allowCalibration) {
                                val isLocked = config.lockedRoiRect != null
                                val zoomLabel = if (config.cameraZoomRatio > 1.05f) {
                                    " (${String.format(Locale.US, "%.1fx", config.cameraZoomRatio)})"
                                } else ""
                                OutlinedButton(
                                    onClick = onOpenCalibration,
                                    border = BorderStroke(1.dp, if (isLocked) palette.amberBright else palette.teal),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("ocr_open_calibration_button")
                                ) {
                                    Icon(
                                        Icons.Default.CropFree,
                                        contentDescription = "Bidik Area LCD",
                                        tint = if (isLocked) palette.amberBright else palette.tealBright,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = (if (isLocked) "ROI Terkunci" else "Bidik LCD") + zoomLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isLocked) palette.amberBright else palette.tealBright,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            val isAnalyzingAi = visionVerifyState is OcrVisionVerifyState.Analyzing
                            OutlinedButton(
                                onClick = onRequestGeminiCheck,
                                enabled = !isAnalyzingAi,
                                border = BorderStroke(1.dp, palette.emerald),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .then(if (!allowCalibration) Modifier.weight(1f) else Modifier)
                                    .heightIn(min = 48.dp)
                                    .testTag("ocr_gemini_check_button")
                            ) {
                                if (isAnalyzingAi) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(15.dp),
                                        strokeWidth = 2.dp,
                                        color = palette.emeraldBright
                                    )
                                } else {
                                    Icon(
                                        Icons.Default.AutoAwesome,
                                        contentDescription = "Cek AI Gemini Vision",
                                        tint = palette.emeraldBright,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (isAnalyzingAi) "Mengecek..." else "Cek AI",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.emeraldBright,
                                    maxLines = 1
                                )
                            }
                        }

                        // Transparent Gemini Vision Verification Feedback Strip
                        AnimatedVisibility(visible = visionVerifyState is OcrVisionVerifyState.Success || visionVerifyState is OcrVisionVerifyState.Error) {
                            when (visionVerifyState) {
                                is OcrVisionVerifyState.Success -> {
                                    Surface(
                                        color = palette.emeraldContainer.copy(alpha = 0.72f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, palette.emeraldBright),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "AI terbaca: ${WeighingCalculator.formatKg(visionVerifyState.weightKg)} ${visionVerifyState.unit} (${visionVerifyState.confidence}) • Pola disimpan",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = palette.emeraldBright,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = onClearVisionVerify,
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.Close,
                                                    contentDescription = "Tutup info AI",
                                                    tint = palette.emeraldBright,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                is OcrVisionVerifyState.Error -> {
                                    Surface(
                                        color = palette.coralContainer.copy(alpha = 0.65f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, palette.coral),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = visionVerifyState.message,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.coralBright,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = onClearVisionVerify,
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.Close,
                                                    contentDescription = "Tutup pesan error AI",
                                                    tint = palette.coralBright,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                else -> Unit
                            }
                        }

                        Text(
                            text = "Min ≥ ${WeighingCalculator.formatKg(config.minThresholdWeight)} kg • Stabil ${config.stabilityDurationSeconds} dtk • Tol ±${WeighingCalculator.formatKg(config.stabilityTolerance)} kg • Reset ≤ ${WeighingCalculator.formatKg(config.zeroResetThreshold)} kg • ${config.decimalPrecision.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun OcrWeighSettingsDialog(
    config: OcrWeighConfig,
    onSave: (OcrWeighConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    var minThresholdText by remember(config) { mutableStateOf(WeighingCalculator.formatKg(config.minThresholdWeight)) }
    var durationSecText by remember(config) { mutableStateOf(config.stabilityDurationSeconds.toString()) }
    var toleranceText by remember(config) { mutableStateOf(config.stabilityTolerance.toString()) }
    var zeroResetText by remember(config) { mutableStateOf(config.zeroResetThreshold.toString()) }
    var precision by remember(config) { mutableStateOf(config.decimalPrecision) }
    var autoFillOnStableOk by remember(config) { mutableStateOf(config.autoFillOnStableOk) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceLow,
        title = {
            Text(
                text = "Setelan Timbang Kamera OCR",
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
                Text(
                    text = "Atur ambang berat minimum, durasi stabil, dan reset nol agar kamera bisa mengisi otomatis seperti timbangan Bluetooth.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = minThresholdText,
                    onValueChange = { minThresholdText = WeighingCalculator.sanitizeDecimalText(it) },
                    label = { Text("Berat Minimum Mulai Stabil (kg)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = durationSecText,
                    onValueChange = { durationSecText = it.filter { ch -> ch.isDigit() }.take(2) },
                    label = { Text("Durasi Stabil (detik, 1–30)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = toleranceText,
                        onValueChange = { toleranceText = WeighingCalculator.sanitizeDecimalText(it) },
                        label = { Text("Toleransi (±kg)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = zeroResetText,
                        onValueChange = { zeroResetText = WeighingCalculator.sanitizeDecimalText(it) },
                        label = { Text("Reset Nol (≤kg)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(
                    text = "Presisi Desimal",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    WeightDecimalPrecision.entries.forEach { p ->
                        val selected = precision == p
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { precision = p },
                            color = if (selected) palette.emeraldContainer else palette.surfaceMid,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, if (selected) palette.emeraldBright else palette.border)
                        ) {
                            Text(
                                text = p.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) palette.emeraldBright else palette.textMuted,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                                maxLines = 1
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Isi di Mode Stabil OK", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Otomatis isi sel begitu stabil tercapai (tanpa klik tombol OK)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = autoFillOnStableOk, onCheckedChange = { autoFillOnStableOk = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val updated = config.copy(
                        minThresholdWeight = WeighingCalculator.parseWeightInput(minThresholdText).coerceIn(0.1, 10_000.0),
                        stabilityDurationSeconds = (durationSecText.toIntOrNull() ?: 3).coerceIn(1, 30),
                        stabilityTolerance = WeighingCalculator.parseWeightInput(toleranceText).coerceIn(0.0, 10.0),
                        zeroResetThreshold = WeighingCalculator.parseWeightInput(zeroResetText).coerceIn(0.0, 50.0),
                        decimalPrecision = precision,
                        autoFillOnStableOk = autoFillOnStableOk
                    )
                    onSave(updated)
                },
                colors = ButtonDefaults.buttonColors(containerColor = palette.emerald)
            ) {
                Text("Simpan", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal")
            }
        }
    )
}

/**
 * Full-screen Audit Photo Lightbox Dialog for inspecting one or more captured wide-audit WebP photos.
 */
@Composable
fun AuditPhotoLightboxDialog(
    photos: List<AuditPhotoRecord>,
    initialIndex: Int = 0,
    onDismiss: () -> Unit
) {
    if (photos.isEmpty()) {
        onDismiss()
        return
    }
    val palette = LocalIndustrialPalette.current
    var currentIndex by remember(photos, initialIndex) {
        mutableIntStateOf(initialIndex.coerceIn(0, photos.lastIndex))
    }
    val current = photos[currentIndex]

    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = current.photoId, key2 = current.localFilePath) {
        value = withContext(Dispatchers.IO) {
            decodeAuditPhotoBitmap(current)
        }
    }
    val timeFormatter = remember { SimpleDateFormat("dd MMM yyyy, HH:mm:ss", Locale("in", "ID")) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f)),
            color = Color.Black.copy(alpha = 0.94f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Foto Audit Karung #${current.rowIndex + 1} • ${WeighingCalculator.formatKg(current.weightKg)} kg",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "${current.captureSource.label} • ${timeFormatter.format(Date(current.capturedAtMillis))}",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.amberBright
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("lightbox_close_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup Foto", tint = Color.White)
                    }
                }

                // Image viewport
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = 12.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.surfaceLow),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = bitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Foto bukti timbangan karung #${current.rowIndex + 1}",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        CircularProgressIndicator(color = palette.emeraldBright)
                    }

                    if (photos.size > 1) {
                        if (currentIndex > 0) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .padding(8.dp)
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable { currentIndex-- },
                                color = Color.Black.copy(alpha = 0.6f),
                                shape = CircleShape
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Foto sebelumnya", tint = Color.White)
                                }
                            }
                        }
                        if (currentIndex < photos.lastIndex) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(8.dp)
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable { currentIndex++ },
                                color = Color.Black.copy(alpha = 0.6f),
                                shape = CircleShape
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Foto berikutnya", tint = Color.White)
                                }
                            }
                        }
                    }
                }

                // Footer metadata bar
                Surface(
                    color = palette.surfaceLow,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.border)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "WebP ${current.fileSizeKbFormatted} • ${currentIndex + 1}/${photos.size}",
                            style = NumericTypography.badgeValue,
                            color = palette.tealBright
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (current.cloudSynced) Icons.Default.CloudDone else Icons.Default.CloudUpload,
                                contentDescription = "Status Cloud",
                                tint = if (current.cloudSynced) palette.emeraldBright else palette.amberBright,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (current.driveBackedUp) "Cloud + Drive" else if (current.cloudSynced) "Tersinkron Cloud" else "Lokal (Antre Sync)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (current.cloudSynced) palette.emeraldBright else palette.amberBright
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reusable Audit Photo Gallery Strip for Admin Approval Screen & Admin Approved History Detail.
 */
@Composable
fun TicketAuditPhotoGalleryCard(
    photos: List<AuditPhotoRecord>,
    isLoading: Boolean,
    isBackingUpDrive: Boolean = false,
    onBackupToDrive: (() -> Unit)? = null,
    onOpenLightbox: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("ticket_audit_photo_gallery"),
        color = palette.surfaceLow,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (photos.isNotEmpty()) palette.teal else palette.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, tint = palette.tealBright, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Bukti Foto Audit (${photos.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (onBackupToDrive != null && photos.isNotEmpty()) {
                    val allBackedUp = photos.all { it.driveBackedUp }
                    OutlinedButton(
                        onClick = onBackupToDrive,
                        enabled = !isBackingUpDrive && !allBackedUp,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        border = BorderStroke(1.dp, if (allBackedUp) palette.emerald else palette.teal),
                        modifier = Modifier.testTag("backup_audit_photos_drive_button")
                    ) {
                        Icon(
                            imageVector = if (allBackedUp) Icons.Default.CloudDone else Icons.Default.CloudUpload,
                            contentDescription = "Backup Drive",
                            tint = if (allBackedUp) palette.emeraldBright else palette.tealBright,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = when {
                                isBackingUpDrive -> "Upload..."
                                allBackedUp -> "Di Drive"
                                else -> "Backup Drive"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (allBackedUp) palette.emeraldBright else palette.tealBright
                        )
                    }
                }
            }

            when {
                isLoading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = palette.tealBright)
                        Text("Memuat foto bukti audit...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                photos.isEmpty() -> {
                    Text(
                        text = "Belum ada foto audit kamera untuk nota ini.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        photos.forEachIndexed { idx, photo ->
                            AuditPhotoThumbTile(
                                photo = photo,
                                onClick = { onOpenLightbox(idx) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditPhotoThumbTile(
    photo: AuditPhotoRecord,
    onClick: () -> Unit
) {
    val palette = LocalIndustrialPalette.current
    val thumb by produceState<Bitmap?>(initialValue = null, key1 = photo.photoId, key2 = photo.localFilePath) {
        value = withContext(Dispatchers.IO) {
            decodeAuditPhotoBitmap(photo, maxThumbSample = 2)
        }
    }
    Surface(
        modifier = Modifier
            .width(84.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag("audit_photo_thumb_${photo.rowIndex}"),
        color = palette.surfaceMid,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, palette.teal.copy(alpha = 0.7f))
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .background(palette.surfaceHigh),
                contentAlignment = Alignment.Center
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb!!.asImageBitmap(),
                        contentDescription = "Thumbnail Karung #${photo.rowIndex + 1}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(22.dp))
                }
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp),
                    color = Color.Black.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = "#${photo.rowIndex + 1}",
                        style = NumericTypography.badgeValue,
                        color = palette.emeraldBright,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
            Column(modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
                Text(
                    text = "${WeighingCalculator.formatKg(photo.weightKg)} kg",
                    style = NumericTypography.badgeValue,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
                Text(
                    text = photo.captureSource.id,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun decodeAuditPhotoBitmap(photo: AuditPhotoRecord, maxThumbSample: Int = 1): Bitmap? {
    val opts = BitmapFactory.Options().apply {
        inSampleSize = maxThumbSample.coerceAtLeast(1)
    }
    if (photo.localFilePath.isNotBlank()) {
        val f = File(photo.localFilePath)
        if (f.exists()) {
            return runCatching { BitmapFactory.decodeFile(f.absolutePath, opts) }.getOrNull()
        }
    }
    if (photo.webpBase64.isNotBlank()) {
        val bytes = runCatching { Base64.decode(photo.webpBase64, Base64.DEFAULT) }.getOrNull()
        if (bytes != null && bytes.isNotEmpty()) {
            return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
        }
    }
    return null
}
