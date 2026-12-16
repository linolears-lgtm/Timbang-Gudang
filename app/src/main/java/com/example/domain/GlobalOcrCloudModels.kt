package com.example.domain

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Admin-controlled camera & global OCR participation policy for a workspace
 * (`/workspaces/{adminUid}/config/cameraPolicy`).
 *
 * - Default for Employee mode: `allowEmployeeCameraControl = false` -> camera is forced ON
 *   in `HIDDEN_BACKGROUND` mode; employee cannot view preview, edit Bidik LCD / ROI, or turn off.
 * - When Admin toggles `allowEmployeeCameraControl = true`: employee may view/hide preview and
 *   calibrate Bidik LCD / ROI, while still prevented from turning the audit camera OFF.
 * - `globalOcrContributeEnabled = true` by default (Admin opt-out toggle in settings).
 */
@Immutable
data class WorkspaceCameraPolicy(
    val allowEmployeeCameraControl: Boolean = false,
    val globalOcrContributeEnabled: Boolean = true,
    val updatedAtMillis: Long = 0L
) {
    fun toCacheJson(): String = JSONObject().apply {
        put("allowEmployeeCameraControl", allowEmployeeCameraControl)
        put("globalOcrContributeEnabled", globalOcrContributeEnabled)
        put("updatedAtMillis", updatedAtMillis)
    }.toString()

    companion object {
        fun fromCacheJson(raw: String?): WorkspaceCameraPolicy {
            if (raw.isNullOrBlank()) return WorkspaceCameraPolicy()
            return runCatching {
                val obj = JSONObject(raw)
                WorkspaceCameraPolicy(
                    allowEmployeeCameraControl = obj.optBoolean("allowEmployeeCameraControl", false),
                    globalOcrContributeEnabled = obj.optBoolean("globalOcrContributeEnabled", true),
                    updatedAtMillis = obj.optLong("updatedAtMillis", 0L)
                )
            }.getOrDefault(WorkspaceCameraPolicy())
        }
    }
}

/**
 * Supervised visual LCD display exemplar stored globally in `/globalOcrExemplars/{exemplarId}`:
 * pairs a compact LCD-only WebP crop + 128-bit perceptual visual hash + raw ML Kit text
 * with the operator-confirmed ground-truth weight (zero ticket/depositor/price PII).
 */
@Immutable
data class GlobalOcrExemplar(
    val exemplarId: String,
    val contributorUid: String,
    val weightKg: Double,
    val formattedWeight: String,
    val rawOcrText: String,
    val commodityName: String,
    val visualHashHex: String,
    val lcdCropWebpBase64: String,
    val captureSource: String,
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("exemplarId", exemplarId)
        put("contributorUid", contributorUid)
        put("weightKg", weightKg)
        put("formattedWeight", formattedWeight)
        put("rawOcrText", rawOcrText)
        put("commodityName", commodityName)
        put("visualHashHex", visualHashHex)
        put("lcdCropWebpBase64", lcdCropWebpBase64)
        put("captureSource", captureSource)
        put("createdAtMillis", createdAtMillis)
        put("updatedAtMillis", updatedAtMillis)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): GlobalOcrExemplar? {
            val id = obj.optString("exemplarId", "").trim()
            val uid = obj.optString("contributorUid", "").trim()
            val weight = obj.optDouble("weightKg", Double.NaN)
            val formatted = obj.optString("formattedWeight", "").trim()
            val hash = obj.optString("visualHashHex", "").trim()
            val crop = obj.optString("lcdCropWebpBase64", "").trim()
            if (id.isBlank() || uid.isBlank() || !weight.isFinite() || weight <= 0.0 || hash.length != 32 || crop.length < 10) {
                return null
            }
            return GlobalOcrExemplar(
                exemplarId = id,
                contributorUid = uid,
                weightKg = weight,
                formattedWeight = formatted.ifBlank { WeighingCalculator.formatKg(weight) },
                rawOcrText = obj.optString("rawOcrText", "").take(40),
                commodityName = obj.optString("commodityName", "").take(60),
                visualHashHex = hash,
                lcdCropWebpBase64 = crop,
                captureSource = obj.optString("captureSource", "MANUAL"),
                createdAtMillis = obj.optLong("createdAtMillis", 0L),
                updatedAtMillis = obj.optLong("updatedAtMillis", 0L)
            )
        }

        fun listToCacheJson(items: List<GlobalOcrExemplar>): String {
            val arr = JSONArray()
            items.take(40).forEach { arr.put(it.toJsonObject()) }
            return arr.toString()
        }

        fun listFromCacheJson(raw: String?): List<GlobalOcrExemplar> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                val out = ArrayList<GlobalOcrExemplar>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    fromJsonObject(obj)?.let { out.add(it) }
                }
                out
            }.getOrDefault(emptyList())
        }
    }
}

/**
 * Live community metrics for the Global Cloud OCR Learning Model shown in Settings & OCR badge.
 */
@Immutable
data class GlobalOcrStats(
    val contributorCount: Int = 0,
    val totalGlobalSamples: Int = 0,
    val exemplarCount: Int = 0,
    val isSynced: Boolean = false,
    val lastSyncedMillis: Long = 0L
)

/**
 * Result of matching a live camera LCD crop visually against Global Cloud Exemplars.
 */
@Immutable
data class VisualExemplarMatch(
    val exemplar: GlobalOcrExemplar,
    val hammingDistance: Int,
    val similarity: Float
)

/**
 * Pure Kotlin Global Cloud OCR Consensus Merger + On-Device Visual Exemplar Matcher.
 *
 * 1. `mergeGlobalShards`: deterministically combines per-contributor Firestore shards into one
 *    global model using per-contributor vote caps (anti-poisoning) and weighted token consensus.
 * 2. `findClosestVisualMatch`: compares a 128-bit 8x16 perceptual hash of the live LCD crop
 *    against synced Global Cloud visual exemplars ("if display looks like this, it reads as X").
 * 3. `selectFewShotExemplars`: picks up to 3 relevant visual LCD examples to inject into
 *    Gemini Vision ("Cek AI") prompts for multimodal in-context learning.
 */
object OcrVisualExemplarMatcher {

    /**
     * Normalizes a commodity name/id into a clean lowercase lookup key so warehouses using
     * "Padi", "padi ", or "PADI KERING" share weight-range intelligence cleanly.
     */
    fun normalizeCommodityKey(nameOrId: String?): String {
        if (nameOrId.isNullOrBlank()) return ""
        return nameOrId.trim()
            .lowercase()
            .replace(Regex("""[^a-z0-9]+"""), "_")
            .trim('_')
            .take(40)
    }

    /**
     * Computes exact Hamming distance (0..128) between two 32-char hex strings representing
     * 128-bit (16x8) perceptual luminance hashes of an LCD display crop.
     */
    fun hammingDistanceHex(hexA: String, hexB: String): Int {
        if (hexA.length != 32 || hexB.length != 32) return 128
        var dist = 0
        for (i in 0 until 32) {
            val a = hexA[i].digitToIntOrNull(16) ?: return 128
            val b = hexB[i].digitToIntOrNull(16) ?: return 128
            dist += Integer.bitCount(a xor b)
        }
        return dist
    }

    /**
     * Finds the strongest visual exemplar match for a live LCD perceptual hash (+ optional raw OCR text).
     * Requires high visual similarity (>= 80% bits matching, or >= 74% when raw digits also agree)
     * so false matches never override clear live readings.
     */
    fun findClosestVisualMatch(
        liveHashHex: String?,
        liveRawOcrText: String?,
        exemplars: List<GlobalOcrExemplar>
    ): VisualExemplarMatch? {
        if (liveHashHex.isNullOrBlank() || liveHashHex.length != 32 || exemplars.isEmpty()) return null
        val liveDigits = liveRawOcrText.orEmpty().filter { it.isDigit() }

        var bestMatch: VisualExemplarMatch? = null
        var bestEffectiveScore = Float.NEGATIVE_INFINITY

        for (ex in exemplars) {
            val dist = hammingDistanceHex(liveHashHex, ex.visualHashHex)
            val similarity = (128 - dist) / 128f
            val exDigits = ex.rawOcrText.filter { it.isDigit() }
            val digitOverlap = if (liveDigits.isNotEmpty() && exDigits.isNotEmpty()) {
                val minLen = min(liveDigits.length, exDigits.length)
                var same = 0
                for (i in 0 until minLen) {
                    if (liveDigits[i] == exDigits[i]) same++
                }
                same.toFloat() / max(liveDigits.length, exDigits.length).toFloat()
            } else 0f

            val passesThreshold = (dist <= 24) || (dist <= 32 && digitOverlap >= 0.60f)
            if (!passesThreshold) continue

            val score = similarity + digitOverlap * 0.25f
            if (score > bestEffectiveScore) {
                bestEffectiveScore = score
                bestMatch = VisualExemplarMatch(
                    exemplar = ex,
                    hammingDistance = dist,
                    similarity = similarity
                )
            }
        }
        return bestMatch
    }

    /**
     * Selects up to `maxCount` (default 3) diverse, high-relevance Global Cloud visual exemplars
     * to send alongside the live camera image to Gemini Vision ("Cek AI") as in-context few-shot examples.
     */
    fun selectFewShotExemplars(
        exemplars: List<GlobalOcrExemplar>,
        commodityName: String? = null,
        liveRawOcrText: String? = null,
        liveHashHex: String? = null,
        maxCount: Int = 3
    ): List<GlobalOcrExemplar> {
        if (exemplars.isEmpty() || maxCount <= 0) return emptyList()
        val normComm = normalizeCommodityKey(commodityName)
        val liveDigits = liveRawOcrText.orEmpty().filter { it.isDigit() }

        val scored = exemplars.map { ex ->
            var score = 0f
            if (normComm.isNotBlank() && normalizeCommodityKey(ex.commodityName) == normComm) {
                score += 2.0f
            }
            if (!liveHashHex.isNullOrBlank() && liveHashHex.length == 32) {
                val dist = hammingDistanceHex(liveHashHex, ex.visualHashHex)
                score += ((128 - dist) / 128f) * 3.0f
            }
            val exDigits = OcrHistoricalLearningEngine.repairSevenSegmentNumericToken(
                ex.rawOcrText.ifBlank { ex.formattedWeight },
                insideLockedRoi = true
            ).orEmpty().filter { it.isDigit() }
            if (liveDigits.isNotEmpty() && exDigits.length == liveDigits.length) {
                score += 0.8f
            }
            if (ex.captureSource == "GEMINI_VISION" || ex.captureSource == "BLE_AUTOFILL" || ex.captureSource == "BLE_CYCLE") {
                score += 0.5f
            }
            // Slight recency boost
            score += (ex.updatedAtMillis.coerceAtLeast(0L) / 1e14).toFloat()
            ex to score
        }.sortedByDescending { it.second }

        val chosen = mutableListOf<GlobalOcrExemplar>()
        val usedWeights = mutableSetOf<String>()
        for ((ex, _) in scored) {
            if (chosen.size >= maxCount) break
            // Encourage diverse ground-truth numbers so Gemini sees varied digits (e.g. 52.65, 53.60, 48.10)
            if (usedWeights.add(ex.formattedWeight) || chosen.size < maxCount) {
                chosen.add(ex)
            }
        }
        return chosen
    }

    /**
     * Merges multiple contributor shards from `/globalOcrShards` + optional local shard into a
     * single consensus-safe Global Cloud `OcrLearningProfile` used fully by all app users.
     *
     * Anti-poisoning safeguards:
     * - Caps per-contributor vote contribution so one abnormal device cannot overpower community consensus.
     * - Resolves conflicting token corrections by summing total weighted support across shards.
     */
    fun mergeGlobalShards(
        remoteShards: List<OcrLearningProfile>,
        localShard: OcrLearningProfile? = null
    ): OcrLearningProfile {
        val allShards = buildList {
            addAll(remoteShards)
            if (localShard != null && (localShard.totalLearnedSamples > 0 || localShard.tokenCorrections.isNotEmpty() || localShard.commodityPriors.isNotEmpty())) {
                add(localShard)
            }
        }
        if (allShards.isEmpty()) return OcrLearningProfile()

        // 1. Consensus decimal & step votes (capped at 40 votes per shard per key)
        val combinedVotes = LinkedHashMap<String, Int>()
        val combinedConfusions = LinkedHashMap<String, Int>()
        var totalSamples = 0
        var latestUpdate = 0L

        // 2. Commodity priors merged across all contributors
        val priorAccum = LinkedHashMap<String, MutableList<CommodityWeightPrior>>()

        // 3. Token corrections grouped by raw lookup key -> weight bucket -> (totalSupportCount, latestTs)
        data class TokenBucket(var weightSum: Double, var totalCount: Int, var latestTs: Long)
        val tokenVotes = LinkedHashMap<String, MutableMap<Int, TokenBucket>>()

        for (shard in allShards) {
            totalSamples += shard.totalLearnedSamples.coerceIn(0, 100_000)
            latestUpdate = max(latestUpdate, shard.updatedAtMillis)

            for ((k, v) in shard.decimalVotes) {
                combinedVotes[k] = (combinedVotes[k] ?: 0) + v.coerceIn(0, 40)
            }
            for ((k, v) in shard.charConfusions) {
                combinedConfusions[k] = (combinedConfusions[k] ?: 0) + v.coerceIn(0, 25)
            }
            for ((commKey, prior) in shard.commodityPriors) {
                priorAccum.getOrPut(commKey) { mutableListOf() }.add(prior)
            }
            for ((rawToken, entry) in shard.tokenCorrections) {
                // Quantize weight to 0.01 kg bucket so minor float noise groups together
                val bucketKey = (entry.weightKg * 100.0).toInt()
                val cappedCount = entry.count.coerceIn(1, 15)
                val map = tokenVotes.getOrPut(rawToken) { LinkedHashMap() }
                val bucket = map[bucketKey]
                if (bucket == null) {
                    map[bucketKey] = TokenBucket(
                        weightSum = entry.weightKg * cappedCount,
                        totalCount = cappedCount,
                        latestTs = entry.updatedAtMillis
                    )
                } else {
                    bucket.weightSum += entry.weightKg * cappedCount
                    bucket.totalCount += cappedCount
                    bucket.latestTs = max(bucket.latestTs, entry.updatedAtMillis)
                }
            }
        }

        val mergedPriors = LinkedHashMap<String, CommodityWeightPrior>()
        for ((commKey, list) in priorAccum) {
            var totalN = 0
            var minKg = Double.MAX_VALUE
            var maxKg = 0.0
            var medWeighted = 0.0
            var p10Weighted = 0.0
            var p90Weighted = 0.0
            var weightDenom = 0.0
            for (p in list) {
                val w = p.sampleCount.coerceIn(1, 80).toDouble()
                totalN += p.sampleCount
                minKg = min(minKg, p.minKg)
                maxKg = max(maxKg, p.maxKg)
                medWeighted += p.medianKg * w
                p10Weighted += p.p10Kg * w
                p90Weighted += p.p90Kg * w
                weightDenom += w
            }
            if (weightDenom > 0.0) {
                mergedPriors[commKey] = CommodityWeightPrior(
                    minKg = minKg,
                    maxKg = maxKg,
                    medianKg = medWeighted / weightDenom,
                    p10Kg = p10Weighted / weightDenom,
                    p90Kg = p90Weighted / weightDenom,
                    sampleCount = totalN
                )
            }
        }

        val mergedCorrections = LinkedHashMap<String, TokenCorrectionEntry>()
        for ((rawToken, buckets) in tokenVotes) {
            val winner = buckets.values.maxWithOrNull(
                compareBy<TokenBucket> { it.totalCount }.thenBy { it.latestTs }
            ) ?: continue
            val resolvedWeight = (winner.weightSum / winner.totalCount.coerceAtLeast(1))
            if (resolvedWeight in 0.01..10_000.0) {
                mergedCorrections[rawToken] = TokenCorrectionEntry(
                    weightKg = resolvedWeight,
                    count = winner.totalCount,
                    updatedAtMillis = winner.latestTs
                )
            }
        }

        val dominantDec = OcrLearningProfile.resolveDominantDecimalPlaces(combinedVotes, fallback = 2)
        val dominantStep = OcrLearningProfile.resolveDominantStep(combinedVotes, fallback = 0.05)

        return OcrLearningProfile(
            dominantDecimalPlaces = dominantDec,
            dominantStepIncrement = dominantStep,
            totalLearnedSamples = totalSamples,
            commodityPriors = mergedPriors.entries
                .sortedByDescending { it.value.sampleCount }
                .take(OcrLearningProfile.MAX_COMMODITY_PRIORS)
                .associate { it.key to it.value },
            tokenCorrections = mergedCorrections.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, TokenCorrectionEntry>> { it.value.count }
                        .thenByDescending { it.value.updatedAtMillis }
                )
                .take(OcrLearningProfile.MAX_TOKEN_CORRECTIONS)
                .associate { it.key to it.value },
            charConfusions = combinedConfusions.entries
                .sortedByDescending { it.value }
                .take(OcrLearningProfile.MAX_CHAR_CONFUSIONS)
                .associate { it.key to it.value },
            decimalVotes = combinedVotes,
            updatedAtMillis = latestUpdate
        )
    }
}

/**
 * Autonomous Background Auto-ROI Learner for Employee phones (when camera preview & manual
 * Bidik LCD are locked/hidden by Admin).
 *
 * Every time an Employee captures a weighing photo where a scale indicator box is detected,
 * this stabilizer clusters consistent bounding boxes. After `MIN_CONSISTENT_HITS` (3)
 * consistent detections in the same region, it automatically produces a padded LCD ROI box
 * so the Employee phone locks focus & contrast-boosted OCR onto the indicator without any
 * manual calibration UI. If the phone is moved to a different angle, 3 outlier observations
 * smoothly reset and re-lock onto the new LCD region.
 */
class EmployeeAutoRoiLearner(
    initialLockedRoi: NormalizedRect? = null
) {
    private var avgLeft: Float = initialLockedRoi?.left ?: 0f
    private var avgTop: Float = initialLockedRoi?.top ?: 0f
    private var avgRight: Float = initialLockedRoi?.right ?: 0f
    private var avgBottom: Float = initialLockedRoi?.bottom ?: 0f
    private var consistentHits: Int = if (initialLockedRoi != null) MIN_CONSISTENT_HITS else 0
    private var outlierStreak: Int = 0
    private var currentAutoRoi: NormalizedRect? = initialLockedRoi

    @Synchronized
    fun getAutoLockedRoi(): NormalizedRect? = currentAutoRoi

    /**
     * Observes a detected indicator bounding box paired with a confirmed weighing capture.
     * Returns the newly locked/refined `NormalizedRect` if auto-lock is established or updated.
     */
    @Synchronized
    fun observeCaptureIndicatorBox(
        detectedBox: NormalizedRect,
        confirmedWeightKg: Double,
        detectedWeightKg: Double?
    ): NormalizedRect? {
        if (confirmedWeightKg <= 0.0 || detectedBox.width < 0.02f || detectedBox.height < 0.01f) {
            return currentAutoRoi
        }
        // If we have a live OCR reading from the box, verify it is reasonably related to the
        // confirmed weight (exact match, dropped decimal like 5265 vs 52.65, or within 15%)
        if (detectedWeightKg != null && detectedWeightKg > 0.0) {
            val directClose = abs(detectedWeightKg - confirmedWeightKg) <= max(1.5, confirmedWeightKg * 0.15)
            val div100Close = abs(detectedWeightKg / 100.0 - confirmedWeightKg) <= max(1.5, confirmedWeightKg * 0.15)
            val mul100Close = abs(detectedWeightKg * 100.0 - confirmedWeightKg) <= max(1.5, confirmedWeightKg * 0.15)
            val div10Close = abs(detectedWeightKg / 10.0 - confirmedWeightKg) <= max(1.5, confirmedWeightKg * 0.15)
            if (!directClose && !div100Close && !mul100Close && !div10Close) {
                return currentAutoRoi
            }
        }

        val padded = padIndicatorBoxToLcdRoi(detectedBox)
        if (consistentHits == 0) {
            avgLeft = padded.left
            avgTop = padded.top
            avgRight = padded.right
            avgBottom = padded.bottom
            consistentHits = 1
            outlierStreak = 0
            return currentAutoRoi
        }

        val clusterCenterX = (avgLeft + avgRight) * 0.5f
        val clusterCenterY = (avgTop + avgBottom) * 0.5f
        val dx = abs(padded.centerX - clusterCenterX)
        val dy = abs(padded.centerY - clusterCenterY)

        if (dx <= MAX_CENTER_DRIFT && dy <= MAX_CENTER_DRIFT) {
            val alpha = 0.30f
            avgLeft = avgLeft + alpha * (padded.left - avgLeft)
            avgTop = avgTop + alpha * (padded.top - avgTop)
            avgRight = avgRight + alpha * (padded.right - avgRight)
            avgBottom = avgBottom + alpha * (padded.bottom - avgBottom)
            consistentHits++
            outlierStreak = 0
            if (consistentHits >= MIN_CONSISTENT_HITS) {
                currentAutoRoi = NormalizedRect(
                    left = avgLeft.coerceIn(0f, 0.85f),
                    top = avgTop.coerceIn(0f, 0.85f),
                    right = avgRight.coerceIn((avgLeft + 0.12f).coerceAtMost(1f), 1f),
                    bottom = avgBottom.coerceIn((avgTop + 0.06f).coerceAtMost(1f), 1f)
                )
            }
        } else {
            outlierStreak++
            if (outlierStreak >= OUTLIER_RESET_THRESHOLD) {
                // Camera mount/angle changed: start converging on the new LCD position
                avgLeft = padded.left
                avgTop = padded.top
                avgRight = padded.right
                avgBottom = padded.bottom
                consistentHits = 1
                outlierStreak = 0
            }
        }
        return currentAutoRoi
    }

    private fun padIndicatorBoxToLcdRoi(box: NormalizedRect): NormalizedRect {
        val padX = max(box.width * 0.45f, 0.06f)
        val padY = max(box.height * 0.65f, 0.04f)
        val l = (box.left - padX).coerceIn(0f, 0.84f)
        val t = (box.top - padY).coerceIn(0f, 0.84f)
        val r = (box.right + padX).coerceIn(l + 0.14f, 1f)
        val b = (box.bottom + padY).coerceIn(t + 0.08f, 1f)
        return NormalizedRect(l, t, r, b)
    }

    companion object {
        const val MIN_CONSISTENT_HITS = 3
        private const val MAX_CENTER_DRIFT = 0.15f
        private const val OUTLIER_RESET_THRESHOLD = 3
    }
}
