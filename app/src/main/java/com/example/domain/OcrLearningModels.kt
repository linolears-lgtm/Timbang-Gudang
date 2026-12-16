package com.example.domain

import androidx.compose.runtime.Immutable
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * Historical weight distribution prior for a single commodity,
 * learned silently from approved/pending tickets and daily weighing entries.
 */
@Immutable
data class CommodityWeightPrior(
    val minKg: Double,
    val maxKg: Double,
    val medianKg: Double,
    val p10Kg: Double,
    val p90Kg: Double,
    val sampleCount: Int
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("minKg", minKg)
        put("maxKg", maxKg)
        put("medianKg", medianKg)
        put("p10Kg", p10Kg)
        put("p90Kg", p90Kg)
        put("sampleCount", sampleCount)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): CommodityWeightPrior? {
            val minKg = obj.optDouble("minKg", Double.NaN)
            val maxKg = obj.optDouble("maxKg", Double.NaN)
            val medianKg = obj.optDouble("medianKg", Double.NaN)
            val p10Kg = obj.optDouble("p10Kg", minKg)
            val p90Kg = obj.optDouble("p90Kg", maxKg)
            val count = obj.optInt("sampleCount", 0)
            if (!minKg.isFinite() || !maxKg.isFinite() || !medianKg.isFinite() || count <= 0) return null
            return CommodityWeightPrior(
                minKg = minKg.coerceAtLeast(0.0),
                maxKg = maxKg.coerceAtLeast(minKg),
                medianKg = medianKg.coerceAtLeast(0.0),
                p10Kg = p10Kg.coerceAtLeast(0.0),
                p90Kg = p90Kg.coerceAtLeast(p10Kg),
                sampleCount = count
            )
        }
    }
}

/**
 * Verified mapping from a raw noisy 7-segment OCR token (e.g., "526S", "5360")
 * to its confirmed scale weight (e.g., 52.65, 53.60).
 */
@Immutable
data class TokenCorrectionEntry(
    val weightKg: Double,
    val count: Int = 1,
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("weightKg", weightKg)
        put("count", count)
        put("updatedAtMillis", updatedAtMillis)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): TokenCorrectionEntry? {
            val weight = obj.optDouble("weightKg", Double.NaN)
            val count = obj.optInt("count", 1)
            val updatedAt = obj.optLong("updatedAtMillis", 0L)
            if (!weight.isFinite() || weight <= 0.0 || weight > 10000.0) return null
            return TokenCorrectionEntry(
                weightKg = weight,
                count = count.coerceAtLeast(1),
                updatedAtMillis = updatedAt
            )
        }
    }
}

/**
 * Workspace-wide self-learning OCR calibration profile synced across Admin & active Employees
 * via `/workspaces/{adminUid}/ocrProfile/shared` and cached locally for offline operation.
 */
@Immutable
data class OcrLearningProfile(
    val dominantDecimalPlaces: Int = 2,
    val dominantStepIncrement: Double = 0.05,
    val totalLearnedSamples: Int = 0,
    val commodityPriors: Map<String, CommodityWeightPrior> = emptyMap(),
    val tokenCorrections: Map<String, TokenCorrectionEntry> = emptyMap(),
    val charConfusions: Map<String, Int> = emptyMap(),
    val decimalVotes: Map<String, Int> = emptyMap(),
    val updatedAtMillis: Long = 0L
) {
    val hasLearnedDecimalVotes: Boolean
        get() = decimalVotes.keys.any { it.startsWith("d") }

    val hasLearnedStepVotes: Boolean
        get() = decimalVotes.keys.any { it.startsWith("s") }

    fun commodityPriorsToJson(): String {
        val root = JSONObject()
        commodityPriors.entries
            .sortedByDescending { it.value.sampleCount }
            .take(MAX_COMMODITY_PRIORS)
            .forEach { (k, v) -> root.put(k, v.toJsonObject()) }
        return root.toString()
    }

    fun tokenCorrectionsToJson(): String {
        val root = JSONObject()
        tokenCorrections.entries
            .sortedWith(compareByDescending<Map.Entry<String, TokenCorrectionEntry>> { it.value.count }
                .thenByDescending { it.value.updatedAtMillis })
            .take(MAX_TOKEN_CORRECTIONS)
            .forEach { (k, v) -> root.put(k, v.toJsonObject()) }
        return root.toString()
    }

    fun charConfusionsToJson(): String {
        val root = JSONObject()
        charConfusions.entries
            .sortedByDescending { it.value }
            .take(MAX_CHAR_CONFUSIONS)
            .forEach { (k, v) -> root.put(k, v) }
        return root.toString()
    }

    fun decimalVotesToJson(): String {
        val root = JSONObject()
        decimalVotes.forEach { (k, v) -> root.put(k, v) }
        return root.toString()
    }

    fun toLocalCacheJson(): String = JSONObject().apply {
        put("dominantDecimalPlaces", dominantDecimalPlaces)
        put("dominantStepIncrement", dominantStepIncrement)
        put("totalLearnedSamples", totalLearnedSamples)
        put("commodityPriorsJson", commodityPriorsToJson())
        put("tokenCorrectionsJson", tokenCorrectionsToJson())
        put("charConfusionsJson", charConfusionsToJson())
        put("decimalVotesJson", decimalVotesToJson())
        put("updatedAtMillis", updatedAtMillis)
    }.toString()

    /**
     * Deterministic merge of two profiles (e.g. local offline updates + remote Firestore profile)
     * so concurrent learning across multiple devices never drops history or corrections.
     */
    fun mergeWith(other: OcrLearningProfile): OcrLearningProfile {
        if (other.totalLearnedSamples == 0 && other.tokenCorrections.isEmpty() && other.commodityPriors.isEmpty()) {
            return this
        }
        if (this.totalLearnedSamples == 0 && this.tokenCorrections.isEmpty() && this.commodityPriors.isEmpty()) {
            return other
        }

        val mergedPriors = LinkedHashMap<String, CommodityWeightPrior>(commodityPriors)
        for ((commId, otherPrior) in other.commodityPriors) {
            val localPrior = mergedPriors[commId]
            if (localPrior == null) {
                mergedPriors[commId] = otherPrior
            } else {
                val totalN = max(localPrior.sampleCount, otherPrior.sampleCount)
                val w1 = localPrior.sampleCount.toDouble()
                val w2 = otherPrior.sampleCount.toDouble()
                val wSum = (w1 + w2).coerceAtLeast(1.0)
                mergedPriors[commId] = CommodityWeightPrior(
                    minKg = min(localPrior.minKg, otherPrior.minKg),
                    maxKg = max(localPrior.maxKg, otherPrior.maxKg),
                    medianKg = (localPrior.medianKg * w1 + otherPrior.medianKg * w2) / wSum,
                    p10Kg = (localPrior.p10Kg * w1 + otherPrior.p10Kg * w2) / wSum,
                    p90Kg = (localPrior.p90Kg * w1 + otherPrior.p90Kg * w2) / wSum,
                    sampleCount = totalN
                )
            }
        }

        val mergedCorrections = LinkedHashMap<String, TokenCorrectionEntry>(tokenCorrections)
        for ((token, otherEntry) in other.tokenCorrections) {
            val localEntry = mergedCorrections[token]
            if (localEntry == null) {
                mergedCorrections[token] = otherEntry
            } else if (otherEntry.updatedAtMillis >= localEntry.updatedAtMillis) {
                val sameWeight = kotlin.math.abs(otherEntry.weightKg - localEntry.weightKg) <= 0.01
                mergedCorrections[token] = otherEntry.copy(
                    count = if (sameWeight) max(localEntry.count, otherEntry.count) else otherEntry.count
                )
            }
        }

        val mergedConfusions = LinkedHashMap<String, Int>(charConfusions)
        for ((key, count) in other.charConfusions) {
            mergedConfusions[key] = max(mergedConfusions[key] ?: 0, count)
        }

        val mergedVotes = LinkedHashMap<String, Int>(decimalVotes)
        for ((key, count) in other.decimalVotes) {
            mergedVotes[key] = max(mergedVotes[key] ?: 0, count)
        }

        val resolvedDecimals = resolveDominantDecimalPlaces(mergedVotes, other.dominantDecimalPlaces)
        val resolvedStep = resolveDominantStep(mergedVotes, other.dominantStepIncrement)

        return OcrLearningProfile(
            dominantDecimalPlaces = resolvedDecimals,
            dominantStepIncrement = resolvedStep,
            totalLearnedSamples = max(this.totalLearnedSamples, other.totalLearnedSamples),
            commodityPriors = mergedPriors.entries
                .sortedByDescending { it.value.sampleCount }
                .take(MAX_COMMODITY_PRIORS)
                .associate { it.key to it.value },
            tokenCorrections = mergedCorrections.entries
                .sortedWith(compareByDescending<Map.Entry<String, TokenCorrectionEntry>> { it.value.count }
                    .thenByDescending { it.value.updatedAtMillis })
                .take(MAX_TOKEN_CORRECTIONS)
                .associate { it.key to it.value },
            charConfusions = mergedConfusions.entries
                .sortedByDescending { it.value }
                .take(MAX_CHAR_CONFUSIONS)
                .associate { it.key to it.value },
            decimalVotes = mergedVotes,
            updatedAtMillis = max(this.updatedAtMillis, other.updatedAtMillis)
        )
    }

    companion object {
        const val MAX_COMMODITY_PRIORS = 60
        const val MAX_TOKEN_CORRECTIONS = 100
        const val MAX_CHAR_CONFUSIONS = 40

        fun resolveDominantDecimalPlaces(votes: Map<String, Int>, fallback: Int = 2): Int {
            val d0 = votes["d0"] ?: 0
            val d1 = votes["d1"] ?: 0
            val d2 = votes["d2"] ?: 0
            if (d0 + d1 + d2 == 0) return fallback.coerceIn(0, 3)
            // If 2-decimal readings appear meaningfully (>= 20% of non-zero readings), prefer 2 decimals
            // because values like 53.60 or 50.00 still come from a 2-decimal indicator (e.g., ZM110).
            val total = d0 + d1 + d2
            if (d2 >= 2 && d2.toDouble() / total >= 0.20) return 2
            return when {
                d2 >= d1 && d2 >= d0 -> 2
                d1 >= d0 -> 1
                else -> 0
            }
        }

        fun resolveDominantStep(votes: Map<String, Int>, fallback: Double = 0.05): Double {
            val candidates = listOf(
                "s0.05" to 0.05,
                "s0.1" to 0.1,
                "s0.5" to 0.5,
                "s1.0" to 1.0
            )
            var bestStep = fallback
            var bestVotes = 0
            for ((key, step) in candidates) {
                val v = votes[key] ?: 0
                if (v > bestVotes) {
                    bestVotes = v
                    bestStep = step
                }
            }
            return bestStep.coerceIn(0.01, 10.0)
        }

        fun parseCommodityPriorsJson(raw: String?): Map<String, CommodityWeightPrior> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val root = JSONObject(raw)
                val out = LinkedHashMap<String, CommodityWeightPrior>()
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val obj = root.optJSONObject(key) ?: continue
                    CommodityWeightPrior.fromJsonObject(obj)?.let { out[key] = it }
                }
                out
            }.getOrDefault(emptyMap())
        }

        fun parseTokenCorrectionsJson(raw: String?): Map<String, TokenCorrectionEntry> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val root = JSONObject(raw)
                val out = LinkedHashMap<String, TokenCorrectionEntry>()
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val obj = root.optJSONObject(key) ?: continue
                    TokenCorrectionEntry.fromJsonObject(obj)?.let { out[key] = it }
                }
                out
            }.getOrDefault(emptyMap())
        }

        fun parseIntMapJson(raw: String?): Map<String, Int> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val root = JSONObject(raw)
                val out = LinkedHashMap<String, Int>()
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val v = root.optInt(key, -1)
                    if (v >= 0) out[key] = v
                }
                out
            }.getOrDefault(emptyMap())
        }

        fun fromLocalCacheJson(raw: String?): OcrLearningProfile {
            if (raw.isNullOrBlank()) return OcrLearningProfile()
            return runCatching {
                val root = JSONObject(raw)
                val votes = parseIntMapJson(root.optString("decimalVotesJson", ""))
                OcrLearningProfile(
                    dominantDecimalPlaces = root.optInt("dominantDecimalPlaces", 2).coerceIn(0, 3),
                    dominantStepIncrement = root.optDouble("dominantStepIncrement", 0.05).coerceIn(0.01, 10.0),
                    totalLearnedSamples = root.optInt("totalLearnedSamples", 0).coerceAtLeast(0),
                    commodityPriors = parseCommodityPriorsJson(root.optString("commodityPriorsJson", "")),
                    tokenCorrections = parseTokenCorrectionsJson(root.optString("tokenCorrectionsJson", "")),
                    charConfusions = parseIntMapJson(root.optString("charConfusionsJson", "")),
                    decimalVotes = votes,
                    updatedAtMillis = root.optLong("updatedAtMillis", 0L)
                )
            }.getOrDefault(OcrLearningProfile())
        }
    }
}

/**
 * UI state for the optional on-demand Gemini Vision LCD verification ("Cek AI").
 */
@Immutable
sealed interface OcrVisionVerifyState {
    data object Idle : OcrVisionVerifyState
    data object Analyzing : OcrVisionVerifyState
    data class Success(
        val weightKg: Double,
        val rawDisplayText: String,
        val confidence: String,
        val unit: String = "kg",
        val verifiedAtMillis: Long = System.currentTimeMillis()
    ) : OcrVisionVerifyState
    data class Error(val message: String) : OcrVisionVerifyState
}
