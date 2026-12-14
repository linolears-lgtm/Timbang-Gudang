package com.example.domain

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.max
import kotlin.math.roundToLong

data class WeightSummary(
    val totalBrutoKg: Double,
    val totalSacks: Int,
    val filledCount: Int
)

object WeighingCalculator {

    /** Rounds to 1 decimal place (e.g., 52.5 kg). */
    fun round1(value: Double): Double {
        if (!value.isFinite()) return 0.0
        return (value * 10.0).roundToLong() / 10.0
    }

    /** Formats weight consistently to 1 decimal place using dot notation (e.g., "52.5"). */
    fun formatKg(value: Double): String {
        return String.format(Locale.US, "%.1f", round1(value))
    }

    /** Formats cell value: empty when 0, clean 1-decimal or integer when whole. */
    fun formatCellDisplay(value: Double): String {
        val r = round1(value)
        if (r <= 0.0) return ""
        return if (r % 1.0 == 0.0) r.toInt().toString() else String.format(Locale.US, "%.1f", r)
    }

    /** Parses user input string (accepts ',' or '.') into non-negative 1-decimal Double. */
    fun parseWeightInput(raw: String): Double {
        val cleaned = raw.trim().replace(',', '.')
        if (cleaned.isEmpty()) return 0.0
        val parsed = cleaned.toDoubleOrNull() ?: return 0.0
        return if (parsed <= 0.0 || !parsed.isFinite()) 0.0 else round1(parsed.coerceAtMost(9999.9))
    }

    /** Automatic sack counting rule: weight > 0 counts 1 sack; weight > sackThresholdKg counts 2 sacks. */
    fun sacksForCell(weightKg: Double, sackThresholdKg: Double): Int {
        val w = round1(weightKg)
        if (w <= 0.0) return 0
        val threshold = if (sackThresholdKg > 0.0) sackThresholdKg else 80.0
        return if (w > threshold) 2 else 1
    }

    fun summarizeWeights(weights: List<Double>, sackThresholdKg: Double): WeightSummary {
        var total = 0.0
        var sacks = 0
        var filled = 0
        for (raw in weights) {
            val w = round1(raw)
            if (w > 0.0) {
                total += w
                sacks += sacksForCell(w, sackThresholdKg)
                filled++
            }
        }
        return WeightSummary(
            totalBrutoKg = round1(total),
            totalSacks = sacks,
            filledCount = filled
        )
    }

    /** Default automatic sack tare = totalSacks * autoSackTareKg, rounded to 1 decimal. */
    fun defaultSackTare(totalSacks: Int, autoSackTareKg: Double): Double {
        return round1(max(0, totalSacks) * max(0.0, autoSackTareKg))
    }

    /**
     * Final Netto weight calculation (1 decimal, no prices, no percentages):
     * Netto = max(0, Bruto - SackTare - MoistureKg - ImpurityKg)
     */
    fun calculateNetto(
        totalBrutoKg: Double,
        sackTareKg: Double,
        moistureDeductionKg: Double,
        impurityDeductionKg: Double
    ): Double {
        val netto = round1(totalBrutoKg) -
            round1(max(0.0, sackTareKg)) -
            round1(max(0.0, moistureDeductionKg)) -
            round1(max(0.0, impurityDeductionKg))
        return max(0.0, round1(netto))
    }

    /** Sanitizes a numeric text input to allow at most one decimal separator and up to 2 decimal digits. */
    fun sanitizeDecimalText(input: String): String {
        val normalized = input.replace(',', '.')
        val sb = StringBuilder()
        var hasDot = false
        var decimals = 0
        for (ch in normalized) {
            when {
                ch.isDigit() -> {
                    if (!hasDot) {
                        if (sb.length < 4) sb.append(ch)
                    } else if (decimals < 2) {
                        sb.append(ch)
                        decimals++
                    }
                }
                ch == '.' && !hasDot -> {
                    if (sb.isEmpty()) sb.append('0')
                    sb.append('.')
                    hasDot = true
                }
            }
        }
        return sb.toString()
    }
}

object SecurityCrypto {
    private val random = SecureRandom()

    fun generateHex(numBytes: Int = 16): String {
        val bytes = ByteArray(numBytes)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun hashPinWithSalt(pin: String, salt: String): String {
        return sha256Hex("${salt.trim()}:${pin.trim()}")
    }

    /** Deterministic non-enumerable document ID for /pairingCodes/{pairingKey}. */
    fun computePairingKey(adminEmail: String, pin: String): String {
        val normalizedEmail = adminEmail.trim().lowercase(Locale.US)
        val normalizedPin = pin.trim()
        return sha256Hex("$normalizedEmail::$normalizedPin")
    }

    fun workspaceShortHash(adminUid: String): String {
        return sha256Hex(adminUid).take(12)
    }

    fun hmacSha256Hex(secret: String, payload: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(payload.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }
}
