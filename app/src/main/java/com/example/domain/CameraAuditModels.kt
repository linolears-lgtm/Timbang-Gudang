package com.example.domain

import androidx.compose.runtime.Immutable
import kotlin.math.abs

enum class AuditCaptureSource(val id: String, val label: String) {
    MANUAL("MANUAL", "Input Manual"),
    VOICE("VOICE", "Input Suara"),
    BLE_AUTOFILL("BLE_AUTOFILL", "Bluetooth Auto-Fill"),
    BLE_CYCLE("BLE_CYCLE", "Bluetooth Full-Auto"),
    OCR_MANUAL("OCR_MANUAL", "Kamera OCR (Stabil OK)"),
    OCR_CYCLE("OCR_CYCLE", "Kamera OCR (Auto-Cycle)");

    companion object {
        fun fromRaw(raw: String?): AuditCaptureSource {
            return entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: MANUAL
        }
    }
}

enum class FloatingCameraMode(val label: String) {
    VISIBLE("Aktif"),
    HIDDEN_BACKGROUND("Latar Belakang"),
    OFF("Nonaktif")
}

enum class CameraDockSide {
    LEFT,
    RIGHT
}

enum class OcrWeighMode(val id: String, val label: String) {
    OFF("OFF", "Mati"),
    STABLE_OK("STABLE_OK", "Stabil OK"),
    AUTO_CYCLE("AUTO_CYCLE", "Auto-Cycle");

    companion object {
        fun fromId(raw: String?): OcrWeighMode =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: OFF
    }
}

@Immutable
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val centerX: Float get() = ((left + right) * 0.5f).coerceIn(0f, 1f)
    val centerY: Float get() = ((top + bottom) * 0.5f).coerceIn(0f, 1f)
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val area: Float get() = width * height
}

@Immutable
data class OcrIndicatorDetection(
    val weightKg: Double,
    val rawText: String,
    val normalizedBox: NormalizedRect,
    val timestampMillis: Long = System.currentTimeMillis()
)

@Immutable
data class OcrWeighConfig(
    val mode: OcrWeighMode = OcrWeighMode.OFF,
    val minThresholdWeight: Double = 5.0,
    val stabilityDurationSeconds: Int = 3,
    val stabilityTolerance: Double = 0.2,
    val zeroResetThreshold: Double = 0.5,
    val decimalPrecision: WeightDecimalPrecision = WeightDecimalPrecision.ONE_DECIMAL_DOWN,
    val autoFillOnStableOk: Boolean = false,
    val lockedRoiRect: NormalizedRect? = null,
    val cameraZoomRatio: Float = 1.0f,
    val lcdContrastBoostEnabled: Boolean = true
) {
    fun toAutoWeighConfig(): AutoWeighConfig = AutoWeighConfig(
        autoWeighEnabled = mode == OcrWeighMode.AUTO_CYCLE,
        minThresholdWeight = minThresholdWeight,
        stabilityDurationSeconds = stabilityDurationSeconds,
        stabilityTolerance = stabilityTolerance,
        zeroResetThreshold = zeroResetThreshold
    )
}

@Immutable
data class OcrWeighUiState(
    val config: OcrWeighConfig = OcrWeighConfig(),
    val liveWeightKg: Double? = null,
    val formattedLiveWeight: String = "--",
    val rawText: String = "",
    val isDetected: Boolean = false,
    val isStableOk: Boolean = false,
    val stableOkElapsedMs: Long = 0L,
    val autoCycleRuntime: AutoWeighRuntimeState = AutoWeighRuntimeState()
)

@Immutable
data class SmartCameraUiState(
    val cameraMode: FloatingCameraMode = FloatingCameraMode.VISIBLE,
    val isSleeping: Boolean = false,
    val isBound: Boolean = false,
    val isCapturing: Boolean = false,
    val lastCaptureFlashNonce: Long = 0L,
    val focusLocked: Boolean = false,
    val detectedIndicatorBox: NormalizedRect? = null,
    val detectedTextPreview: String = "",
    val tapFocusPointNormalized: Pair<Float, Float>? = null,
    val tapFocusNonce: Long = 0L,
    val lockedRoiRect: NormalizedRect? = null,
    val currentZoomRatio: Float = 1.0f,
    val maxZoomRatio: Float = 4.0f,
    val cameraError: String? = null
)

@Immutable
data class AuditPhotoRecord(
    val photoId: String,
    val ticketScopeId: String,
    val rowIndex: Int,
    val rowId: String,
    val weightKg: Double,
    val captureSource: AuditCaptureSource,
    val localFilePath: String,
    val webpBase64: String = "",
    val fileSizeBytes: Int = 0,
    val capturedAtMillis: Long = System.currentTimeMillis(),
    val cloudSynced: Boolean = false,
    val driveBackedUp: Boolean = false
) {
    val fileSizeKbFormatted: String
        get() = if (fileSizeBytes <= 0) "0 KB" else "${(fileSizeBytes / 1024.0).let { String.format(java.util.Locale.US, "%.1f", it) }} KB"
}

/**
 * Extracts valid numeric scale indicator readings matching `[0-9.,]+` from ML Kit OCR blocks.
 * Prioritizes the largest clear numeric candidate in plausible scale range (0.0 .. 10000.0 kg).
 */
object ScaleIndicatorNumberParser {
    private val numericTokenRegex = Regex("""[0-9.,]+""")

    data class RawTextCandidate(
        val text: String,
        val normalizedBox: NormalizedRect
    )

    fun parseSingleWeight(rawText: String): Double? {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return null
        val match = numericTokenRegex.find(cleaned) ?: return null
        var token = match.value.trim('.', ',')
        if (token.isEmpty()) return null

        // Reject obvious multi-separator non-weight strings like dates (12.04.26) or version numbers
        val dotCount = token.count { it == '.' }
        val commaCount = token.count { it == ',' }
        if (dotCount + commaCount > 1) {
            // Allow thousands + decimal only if pattern like 1,234.5 or 1.234,5
            token = when {
                dotCount == 1 && commaCount == 1 && token.indexOf(',') < token.indexOf('.') ->
                    token.replace(",", "")
                dotCount == 1 && commaCount == 1 && token.indexOf('.') < token.indexOf(',') ->
                    token.replace(".", "").replace(",", ".")
                else -> return null
            }
        } else if (commaCount == 1) {
            token = token.replace(',', '.')
        }

        val value = token.toDoubleOrNull() ?: return null
        if (!value.isFinite() || value < 0.0 || value > 10000.0) return null
        return value
    }

    fun selectBestIndicator(candidates: List<RawTextCandidate>): OcrIndicatorDetection? {
        var best: OcrIndicatorDetection? = null
        var bestScore = -1f

        for (candidate in candidates) {
            val weight = parseSingleWeight(candidate.text) ?: continue
            val box = candidate.normalizedBox
            if (box.width < 0.02f || box.height < 0.01f) continue

            // Prefer larger digits (typical bright 7-segment LED display) positioned near upper/middle frame
            val areaScore = box.area * 100f
            val horizontalCenterBias = 1f - abs(box.centerX - 0.5f) * 0.4f
            val upperBias = if (box.centerY <= 0.65f) 1.2f else 0.85f
            val decimalBonus = if (candidate.text.contains('.') || candidate.text.contains(',')) 1.15f else 1.0f
            val score = areaScore * horizontalCenterBias * upperBias * decimalBonus

            if (score > bestScore) {
                bestScore = score
                best = OcrIndicatorDetection(
                    weightKg = weight,
                    rawText = candidate.text.trim(),
                    normalizedBox = box
                )
            }
        }
        return best
    }
}

/**
 * Rolling median filter for live OCR scale readings.
 * Eliminates single-frame LED 7-segment flicker and partial-digit glitches
 * before feeding values into the Auto-Weigh state machine.
 */
class OcrWeightSmoother(private val windowSize: Int = 4) {
    private val samples = ArrayDeque<Double>(windowSize + 1)

    @Synchronized
    fun reset() {
        samples.clear()
    }

    @Synchronized
    fun push(weightKg: Double): Double {
        if (!weightKg.isFinite() || weightKg < 0.0) return samples.lastOrNull() ?: 0.0
        samples.addLast(weightKg)
        while (samples.size > windowSize) {
            samples.removeFirst()
        }
        val sorted = samples.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) * 0.5
        }
    }
}
