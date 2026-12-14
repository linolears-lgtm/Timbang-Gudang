package com.example.domain

import androidx.compose.runtime.Immutable
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor

object BleScaleUuids {
    val CCCD_DESCRIPTOR_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // Priority known serial / digital weight scale service & characteristic UUIDs
    val SERVICE_FFB0: UUID = UUID.fromString("0000ffb0-0000-1000-8000-00805f9b34fb")
    val CHAR_FFB2: UUID = UUID.fromString("0000ffb2-0000-1000-8000-00805f9b34fb")

    val SERVICE_FFE0: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
    val CHAR_FFE1: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")

    val SERVICE_FFF0: UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
    val CHAR_FFF1: UUID = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb")
    val CHAR_FFF4: UUID = UUID.fromString("0000fff4-0000-1000-8000-00805f9b34fb")

    val SERVICE_WEIGHT_SCALE_181D: UUID = UUID.fromString("0000181d-0000-1000-8000-00805f9b34fb")
    val CHAR_WEIGHT_MEASUREMENT_2A9D: UUID = UUID.fromString("00002a9d-0000-1000-8000-00805f9b34fb")

    // Backward-compatible aliases
    val PRIMARY_SERVICE_UUID: UUID = SERVICE_FFB0
    val NOTIFY_CHARACTERISTIC_UUID: UUID = CHAR_FFB2
    const val PREFERRED_DEVICE_NAME = "BleSeriaPort"

    // Standard non-scale services excluded from fallback auto-probing
    val EXCLUDED_STANDARD_SERVICE_SHORT_IDS: Set<String> = setOf("1800", "1801", "180A")

    val KNOWN_SCALE_SERVICE_SHORT_IDS: Set<String> = setOf("FFB0", "FFE0", "FFF0", "181D")

    val PRIORITY_PROTOCOL_PAIRS: List<Pair<UUID, UUID>> = listOf(
        SERVICE_FFB0 to CHAR_FFB2,
        SERVICE_FFE0 to CHAR_FFE1,
        SERVICE_FFF0 to CHAR_FFF1,
        SERVICE_FFF0 to CHAR_FFF4,
        SERVICE_WEIGHT_SCALE_181D to CHAR_WEIGHT_MEASUREMENT_2A9D
    )

    val LIKELY_SCALE_KEYWORDS: List<String> = listOf(
        "BLESERIAPORT",
        "ALEXA",
        "SCALE",
        "WEIGH",
        "BT-",
        "HC-",
        "JDY",
        "HM-",
        "A12",
        "XK3190"
    )

    fun shortUuidHex(uuid: UUID): String {
        val full = uuid.toString().uppercase(Locale.US)
        return if (full.endsWith("-0000-1000-8000-00805F9B34FB")) {
            full.substring(4, 8)
        } else {
            full.take(8)
        }
    }

    fun isLikelyScaleDevice(name: String?, advertisedServiceUuids: List<String>): Boolean {
        val upperName = name.orEmpty().uppercase(Locale.US)
        if (LIKELY_SCALE_KEYWORDS.any { upperName.contains(it) }) return true
        return advertisedServiceUuids.any { uuidStr ->
            val shortHex = try {
                shortUuidHex(UUID.fromString(uuidStr))
            } catch (_: Exception) {
                uuidStr.uppercase(Locale.US)
            }
            shortHex in KNOWN_SCALE_SERVICE_SHORT_IDS
        }
    }
}

enum class ScaleDivisorMode(
    val id: String,
    val label: String,
    val shortLabel: String,
    val numericDivisor: Double
) {
    AUTO("AUTO", "Auto Desimal", "Auto", 100.0),
    DIV_1("DIV_1", "÷ 1 (Bulat)", "÷1", 1.0),
    DIV_10("DIV_10", "÷ 10 (0.1)", "÷10", 10.0),
    DIV_100("DIV_100", "÷ 100 (0.01)", "÷100", 100.0),
    DIV_1000("DIV_1000", "÷ 1000 (0.001)", "÷1000", 1000.0);

    companion object {
        fun fromId(id: String?, legacyDivisor: Double = 100.0): ScaleDivisorMode {
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }?.let { return it }
            return when (legacyDivisor) {
                1.0 -> DIV_1
                10.0 -> DIV_10
                1000.0 -> DIV_1000
                100.0 -> AUTO
                else -> AUTO
            }
        }
    }
}

/**
 * Global weighing round-down precision selector on Nota 30 & Nota 300:
 * - TWO_DECIMALS: keeps 2 decimals (round-down, e.g. 73.55 -> "73.55")
 * - ONE_DECIMAL_DOWN: floors to 1 decimal (e.g. 73.55 -> "73.5", 73.59 -> "73.5")
 * - WHOLE_DOWN: floors to whole integer (e.g. 73.55 -> "73")
 */
enum class WeightDecimalPrecision(
    val id: String,
    val label: String,
    val exampleLabel: String,
    val decimals: Int
) {
    ONE_DECIMAL_DOWN("ONE_DECIMAL_DOWN", "1 Desimal ↓", "73.5", 1),
    TWO_DECIMALS("TWO_DECIMALS", "2 Desimal", "73.55", 2),
    WHOLE_DOWN("WHOLE_DOWN", "Bulat ↓", "73", 0);

    fun applyRoundDown(weightKg: Double): Double {
        if (!weightKg.isFinite()) return 0.0
        val sign = if (weightKg < 0.0) -1.0 else 1.0
        val absVal = abs(weightKg)
        val factor = when (decimals) {
            0 -> 1.0
            1 -> 10.0
            else -> 100.0
        }
        // Small epsilon avoids IEEE-754 representation drop like 73.5 * 10 = 734.9999999999999
        val floored = floor(absVal * factor + 1e-9) / factor
        val result = sign * floored
        return if (abs(result) < 1e-9) 0.0 else result
    }

    fun formatWeight(weightKg: Double): String {
        val rounded = applyRoundDown(weightKg)
        return when (decimals) {
            0 -> String.format(Locale.US, "%.0f", rounded)
            1 -> String.format(Locale.US, "%.1f", rounded)
            else -> String.format(Locale.US, "%.2f", rounded)
        }
    }

    companion object {
        fun fromId(raw: String?): WeightDecimalPrecision {
            return entries.firstOrNull { it.id == raw } ?: ONE_DECIMAL_DOWN
        }
    }
}

@Immutable
data class SavedScale(
    val id: String,
    val label: String,
    val macAddress: String,
    val divisorMode: ScaleDivisorMode = ScaleDivisorMode.AUTO,
    val reverseDigits: Boolean = false,
    val serviceUuid: String? = null,
    val notifyCharacteristicUuid: String? = null
) {
    val divisor: Double
        get() = divisorMode.numericDivisor
}

enum class BleConnectionStatus(val label: String) {
    DISCONNECTED("Terputus"),
    CONNECTING("Menghubungkan"),
    PROBING("Deteksi Protokol"),
    CONNECTED("Terhubung"),
    ERROR("Gagal Koneksi")
}

@Immutable
data class BleDiscoveredDevice(
    val name: String,
    val macAddress: String,
    val rssi: Int,
    val isLikelyScale: Boolean,
    val advertisedServiceUuids: List<String> = emptyList()
) {
    val isBleSeriaPort: Boolean
        get() = name.contains(BleScaleUuids.PREFERRED_DEVICE_NAME, ignoreCase = true)
}

@Immutable
data class BleReading(
    val rawText: String,
    val weightKg: Double,
    val formattedWeight: String,
    val detectedUnit: String = "kg",
    val originalValueInUnit: Double = weightKg,
    val timestampMillis: Long = System.currentTimeMillis()
) {
    val isConvertedFromNonKg: Boolean
        get() = !detectedUnit.equals("kg", ignoreCase = true)

    fun originalUnitBadge(): String? {
        if (!isConvertedFromNonKg) return null
        val valStr = if (detectedUnit.equals("g", ignoreCase = true) && abs(originalValueInUnit % 1.0) < 0.001) {
            String.format(Locale.US, "%.0f", originalValueInUnit)
        } else {
            String.format(Locale.US, "%.2f", originalValueInUnit)
        }
        return "$valStr $detectedUnit"
    }
}

@Immutable
data class AutoWeighConfig(
    val autoWeighEnabled: Boolean = false,
    val minThresholdWeight: Double = 100.0,
    val stabilityDurationSeconds: Int = 5,
    val stabilityTolerance: Double = 0.05,
    val zeroResetThreshold: Double = 0.2
)

enum class AutoWeighPhase {
    WAITING_FOR_LOAD,
    STABILIZING,
    LOCKED_WAITING_ZERO
}

@Immutable
data class AutoWeighRuntimeState(
    val phase: AutoWeighPhase = AutoWeighPhase.WAITING_FOR_LOAD,
    val anchorWeightKg: Double = 0.0,
    val stabilizingElapsedMs: Long = 0L,
    val zeroHoldElapsedMs: Long = 0L,
    val lastCapturedWeightFormatted: String? = null,
    val captureNonce: Long = 0L
)

@Immutable
data class BleScaleUiState(
    val savedScales: List<SavedScale> = emptyList(),
    val activeScaleId: String? = null,
    val connectionStatus: BleConnectionStatus = BleConnectionStatus.DISCONNECTED,
    val liveReading: BleReading? = null,
    val lastRawText: String = "",
    val activeServiceUuid: String? = null,
    val activeCharacteristicUuid: String? = null,
    val probingStatusText: String? = null,
    val autoFillEnabled: Boolean = true,
    val decimalPrecision: WeightDecimalPrecision = WeightDecimalPrecision.ONE_DECIMAL_DOWN,
    val autoWeighConfig: AutoWeighConfig = AutoWeighConfig(),
    val autoWeighRuntime: AutoWeighRuntimeState = AutoWeighRuntimeState(),
    val isScanning: Boolean = false,
    val discoveredDevices: List<BleDiscoveredDevice> = emptyList(),
    val errorMessage: String? = null
) {
    val activeScale: SavedScale?
        get() = savedScales.firstOrNull { it.id == activeScaleId } ?: savedScales.firstOrNull()

    fun formattedLiveWeightForPrecision(): String {
        val kg = liveReading?.weightKg ?: 0.0
        return decimalPrecision.formatWeight(kg)
    }

    fun roundedLiveWeightKgForPrecision(): Double {
        val kg = liveReading?.weightKg ?: 0.0
        return decimalPrecision.applyRoundDown(kg)
    }
}

object MacAddressUtils {
    private val macRegex = Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")

    fun formatMacInput(raw: String): String {
        val hexOnly = raw.uppercase(Locale.US).filter { it in '0'..'9' || it in 'A'..'F' }.take(12)
        if (hexOnly.isEmpty()) return ""
        val sb = StringBuilder()
        hexOnly.forEachIndexed { index, ch ->
            if (index > 0 && index % 2 == 0) sb.append(':')
            sb.append(ch)
        }
        return sb.toString()
    }

    fun isValidMac(mac: String): Boolean {
        return macRegex.matches(mac.trim().uppercase(Locale.US))
    }
}

/**
 * Universal Smart Weight Parser supporting:
 * 1. Explicit decimal ASCII (e.g. "ST,GS,+  15.50kg", "US,NT,-004.25kg", "=012.50")
 * 2. Integer ASCII without decimal point (e.g. Alexa TM2 "  7635\n") with divisor (Auto/1/10/100/1000)
 * 3. Reversed ASCII strings (e.g. A12E/XK3190 "05.51=" -> "15.50")
 * 4. Automatic unit conversion: "g" -> kg (÷1000) and "lb"/"lbs" -> kg (×0.45359237) while keeping original unit
 * 5. Standard Bluetooth Weight Scale binary packet (0x181D / 0x2A9D)
 */
object UniversalWeightParser {
    private const val LB_TO_KG = 0.45359237
    private val signedNumberRegex = Regex("""([+-]?)\s*(\d+(?:\.\d+)?)""")
    private val lbRegex = Regex("""(?i)\blbs?\b|(?i)(?<=\d)lbs?\b""")
    private val kgRegex = Regex("""(?i)\bkg\b|(?i)(?<=\d)kg\b""")
    private val gramRegex = Regex("""(?i)(?<![a-z])g\b|(?i)(?<=\d)g\b""")

    fun formatTwoDecimals(weightKg: Double): String {
        val safe = if (weightKg.isFinite()) weightKg else 0.0
        val normalized = if (abs(safe) < 0.0005) 0.0 else safe
        return String.format(Locale.US, "%.2f", normalized)
    }

    fun parseAsciiLine(
        rawLine: String,
        divisorMode: ScaleDivisorMode = ScaleDivisorMode.AUTO,
        reverseDigits: Boolean = false,
        timestampMillis: Long = System.currentTimeMillis()
    ): BleReading? {
        val cleanedOriginal = rawLine.trim()
        if (cleanedOriginal.isEmpty()) return null

        val working = if (reverseDigits) cleanedOriginal.reversed().trim() else cleanedOriginal
        val normalized = working.replace(',', '.')

        val unit = detectUnit(normalized)
        val match = signedNumberRegex.find(normalized) ?: return null
        val sign = match.groupValues[1]
        val numStr = match.groupValues[2]
        val hasExplicitDecimal = numStr.contains('.')

        val parsedRaw = numStr.toDoubleOrNull() ?: return null
        val signedRaw = if (sign == "-") -parsedRaw else parsedRaw

        val valueInUnit = when (divisorMode) {
            ScaleDivisorMode.AUTO -> {
                if (hasExplicitDecimal || unit != "kg") {
                    signedRaw
                } else {
                    // Integer-only ASCII without unit (e.g. Alexa TM2 "  7635") -> ÷ 100.0
                    signedRaw / 100.0
                }
            }
            ScaleDivisorMode.DIV_1 -> signedRaw
            ScaleDivisorMode.DIV_10 -> if (hasExplicitDecimal) signedRaw else signedRaw / 10.0
            ScaleDivisorMode.DIV_100 -> if (hasExplicitDecimal) signedRaw else signedRaw / 100.0
            ScaleDivisorMode.DIV_1000 -> if (hasExplicitDecimal) signedRaw else signedRaw / 1000.0
        }

        val weightKg = when (unit) {
            "g" -> valueInUnit / 1000.0
            "lb" -> valueInUnit * LB_TO_KG
            else -> valueInUnit
        }

        return BleReading(
            rawText = cleanedOriginal,
            weightKg = weightKg,
            formattedWeight = formatTwoDecimals(weightKg),
            detectedUnit = unit,
            originalValueInUnit = valueInUnit,
            timestampMillis = timestampMillis
        )
    }

    /**
     * Decodes standard Bluetooth SIG Weight Measurement (UUID 0x2A9D) binary payload:
     * - Byte 0: Flags (bit 0: 0 = SI kg with 0.005 kg resolution; 1 = Imperial lb with 0.01 lb resolution)
     * - Bytes 1..2: UINT16 little-endian weight
     */
    fun parseStandardWeightMeasurement2A9D(
        bytes: ByteArray,
        timestampMillis: Long = System.currentTimeMillis()
    ): BleReading? {
        if (bytes.size < 3) return null
        val flags = bytes[0].toInt() and 0xFF
        val isImperial = (flags and 0x01) != 0
        val rawUint16 = (bytes[1].toInt() and 0xFF) or ((bytes[2].toInt() and 0xFF) shl 8)
        if (rawUint16 == 0xFFFF) return null // Invalid measurement per SIG spec

        val hexSummary = bytes.joinToString(" ") { String.format(Locale.US, "%02X", it) }
        return if (isImperial) {
            val lb = rawUint16 * 0.01
            val kg = lb * LB_TO_KG
            BleReading(
                rawText = "0x2A9D [$hexSummary]",
                weightKg = kg,
                formattedWeight = formatTwoDecimals(kg),
                detectedUnit = "lb",
                originalValueInUnit = lb,
                timestampMillis = timestampMillis
            )
        } else {
            val kg = rawUint16 * 0.005
            BleReading(
                rawText = "0x2A9D [$hexSummary]",
                weightKg = kg,
                formattedWeight = formatTwoDecimals(kg),
                detectedUnit = "kg",
                originalValueInUnit = kg,
                timestampMillis = timestampMillis
            )
        }
    }

    private fun detectUnit(text: String): String {
        return when {
            kgRegex.containsMatchIn(text) -> "kg"
            lbRegex.containsMatchIn(text) -> "lb"
            gramRegex.containsMatchIn(text) -> "g"
            else -> "kg"
        }
    }
}

/**
 * Stateful universal ASCII stream buffer:
 * - Strips non-printable control bytes (< 0x20 except '\n' and '\r') and bytes > 0x7E
 * - Splits complete frames on '\n' or '\r'
 * - Exposes flushPending() for 100ms timeout flushing when scales emit packets without CR/LF
 */
class UniversalScaleStreamBuffer {
    private val buffer = StringBuilder()

    @Synchronized
    fun clear() {
        buffer.setLength(0)
    }

    @Synchronized
    fun hasPendingData(): Boolean = buffer.isNotEmpty()

    @Synchronized
    fun appendBytes(
        bytes: ByteArray,
        divisorMode: ScaleDivisorMode = ScaleDivisorMode.AUTO,
        reverseDigits: Boolean = false,
        timestampMillis: Long = System.currentTimeMillis()
    ): Pair<String?, List<BleReading>> {
        if (bytes.isEmpty()) return null to emptyList()
        for (b in bytes) {
            val code = b.toInt() and 0xFF
            when {
                code == 0x0A || code == 0x0D -> buffer.append('\n')
                code in 0x20..0x7E -> buffer.append(code.toChar())
                // Strip all other control bytes (< 0x20 including 0x00, 0x02 STX, 0x03 ETX)
            }
        }

        val readings = mutableListOf<BleReading>()
        var lastRaw: String? = null
        while (true) {
            val nlIndex = buffer.indexOf("\n")
            if (nlIndex < 0) break
            val frame = buffer.substring(0, nlIndex).trim()
            buffer.delete(0, nlIndex + 1)
            if (frame.isNotEmpty()) {
                lastRaw = frame
                UniversalWeightParser.parseAsciiLine(
                    rawLine = frame,
                    divisorMode = divisorMode,
                    reverseDigits = reverseDigits,
                    timestampMillis = timestampMillis
                )?.let { readings.add(it) }
            }
        }

        if (buffer.length > 256) {
            buffer.delete(0, buffer.length - 64)
        }
        return lastRaw to readings
    }

    @Synchronized
    fun flushPending(
        divisorMode: ScaleDivisorMode = ScaleDivisorMode.AUTO,
        reverseDigits: Boolean = false,
        timestampMillis: Long = System.currentTimeMillis()
    ): Pair<String?, BleReading?> {
        val frame = buffer.toString().trim()
        buffer.setLength(0)
        if (frame.isEmpty()) return null to null
        val reading = UniversalWeightParser.parseAsciiLine(
            rawLine = frame,
            divisorMode = divisorMode,
            reverseDigits = reverseDigits,
            timestampMillis = timestampMillis
        )
        return frame to reading
    }
}
