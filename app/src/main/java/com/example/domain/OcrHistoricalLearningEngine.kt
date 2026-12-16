package com.example.domain

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Real-time 7-Segment LCD OCR Recovery + Historical Self-Learning Engine.
 *
 * Specifically engineered for real warehouse digital indicators (e.g. Avery Weigh-Tronix ZM110
 * showing dark 7-segment LCD digits like `52.65 kg` or `53.60 kg` at medium distance alongside
 * distracting cardboard carton text like `NW = 6.94 KG`, `GW = 8.32 KG`, `CBM = 0.048 M3`, `230mm`):
 * 1. Filters out cardboard/packaging/date/timestamp/bezel distractors.
 * 2. Repairs common 7-segment glyph confusions (`S->5`, `O/D->0`, `Z->2`, `I/l->1`, `b->6`, `B->8`, `g/q->9`).
 * 3. Checks workspace-synced exact learned token corrections before guessing.
 * 4. Recovers dropped decimal points (e.g., `5265 -> 52.65`, `5360 -> 53.60`) using learned
 *    scale decimal places, step increment (0.05 kg), and commodity historical weight priors.
 * 5. Silently learns from every approved/pending ticket, every confirmed input (Manual, Voice,
 *    BLE, OCR, Gemini Vision), and every cell overwrite/correction.
 */
object OcrHistoricalLearningEngine {

    private val distractorKeywords = listOf(
        "NW", "GW", "CBM", "MM", "CM", "PCS", "ZM110", "ZM", "MUGI", "AVERY",
        "WEIGH", "TRONIX", "PENERIMA", "IQOO", "ROLLER", "FRAME", "QUALITY", "M3", "CLEO"
    )
    private val dateTimePattern = Regex("""\d{1,4}[/\-:]\d{1,2}([/\-:]\d{2,4})?""")
    private val sevenSegTokenPattern = Regex("""[0-9SsOoDdQqIil|!ZzBbGgqA.,\s]+""")

    private val sevenSegCharMap = mapOf(
        'S' to '5', 's' to '5',
        'O' to '0', 'o' to '0', 'D' to '0', 'Q' to '0',
        'I' to '1', 'i' to '1', 'l' to '1', '|' to '1', '!' to '1',
        'Z' to '2', 'z' to '2',
        'A' to '4',
        'b' to '6',
        'B' to '8',
        'g' to '9', 'q' to '9'
    )

    /**
     * Tracks spatial + text constancy across frames to detect and penalize static background
     * numbers printed on cartons/boxes (e.g., `6.94`, `8.32`, `230`) when ROI is not locked.
     */
    class StaticDistractorTracker {
        private data class SpotStats(
            var seenFrames: Int = 0,
            var lastText: String = "",
            var unchangedStreak: Int = 0,
            var lastSeenMs: Long = 0L
        )

        private val spots = LinkedHashMap<String, SpotStats>()

        @Synchronized
        fun reset() {
            spots.clear()
        }

        @Synchronized
        fun observeAndPenalty(
            box: NormalizedRect,
            cleanToken: String,
            nowMs: Long
        ): Float {
            // Quantize position to a 12x12 spatial grid
            val gx = (box.centerX * 12f).toInt().coerceIn(0, 11)
            val gy = (box.centerY * 12f).toInt().coerceIn(0, 11)
            val key = "$gx:$gy"

            val stats = spots.getOrPut(key) { SpotStats() }
            stats.seenFrames++
            if (stats.lastText == cleanToken) {
                stats.unchangedStreak++
            } else {
                stats.lastText = cleanToken
                stats.unchangedStreak = 1
            }
            stats.lastSeenMs = nowMs

            // Prune stale spots periodically
            if (spots.size > 48) {
                val iter = spots.entries.iterator()
                while (iter.hasNext()) {
                    if (nowMs - iter.next().value.lastSeenMs > 15_000L) iter.remove()
                }
            }

            // Outer-edge boxes that stay identically frozen for many frames are very likely printed labels
            val isEdgeZone = box.centerX < 0.28f || box.centerX > 0.85f || box.centerY > 0.78f
            return if (isEdgeZone && stats.unchangedStreak >= 6) 0.35f else 1.0f
        }
    }

    /**
     * Produces a canonical normalized key for token-correction lookup (preserves 7-seg letters
     * so "526S" stays distinct from "5265" until mapped, strips whitespace & trailing kg).
     */
    fun normalizeRawLookupKey(rawText: String): String {
        return rawText.trim()
            .uppercase()
            .replace(Regex("""\s*(KG|G)\s*$"""), "")
            .replace(" ", "")
            .take(16)
    }

    /**
     * Checks whether a text line contains obvious packaging/cardboard/watermark/bezel distractors.
     */
    fun isDistractorLine(rawLine: String, insideLockedRoi: Boolean): Boolean {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) return true
        if (dateTimePattern.containsMatchIn(trimmed)) return true
        if (insideLockedRoi) return false

        val upper = trimmed.uppercase()
        // Reject carton/bezel keywords like "NW = 6.94 KG", "GW = 8.32 KG", "230mm", "ZM110"
        for (kw in distractorKeywords) {
            if (upper.contains(kw)) return true
        }
        // Reject lines with "=" or ":" (e.g. "NW = 6.94", "13:50")
        if (trimmed.contains('=') || trimmed.contains(':')) return true
        return false
    }

    /**
     * Cleans and repairs 7-segment LCD characters into a numeric token string.
     * Examples:
     * - "52.65 kg" -> "52.65"
     * - "52.6S" -> "52.65"
     * - "53.6O" -> "53.60"
     * - "52 65" -> "52.65" (when space separates 2-digit decimal tail)
     * - "S265" -> "5265"
     */
    fun repairSevenSegmentNumericToken(rawText: String, insideLockedRoi: Boolean): String? {
        val stripped = rawText.trim()
            .replace(Regex("""(?i)\s*(kg|g)\s*$"""), "")
            .trim()
        if (stripped.isEmpty()) return null

        // Extract the best candidate span matching 7-seg characters
        val spans = sevenSegTokenPattern.findAll(stripped)
            .map { it.value.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (spans.isEmpty()) return null

        val bestSpan = spans.maxByOrNull { span ->
            val digitCount = span.count { it.isDigit() }
            digitCount * 10 + span.length
        } ?: return null

        val rawCompact = bestSpan.replace(Regex("""\s+"""), " ").trim()
        val nonSpaceChars = rawCompact.filter { !it.isWhitespace() && it != '.' && it != ',' }
        if (nonSpaceChars.isEmpty()) return null

        val realDigitCount = nonSpaceChars.count { it.isDigit() }
        val digitRatio = realDigitCount.toFloat() / nonSpaceChars.length.toFloat()
        // Outside locked ROI require majority real digits so plain English/Indonesian words aren't converted
        val minRatio = if (insideLockedRoi) 0.45f else 0.65f
        if (realDigitCount == 0 || digitRatio < minRatio) return null

        // Map 7-segment lookalike letters to digits
        val mapped = buildString(rawCompact.length) {
            for (ch in rawCompact) {
                when {
                    ch.isDigit() || ch == '.' || ch == ',' || ch == ' ' -> append(ch)
                    sevenSegCharMap.containsKey(ch) -> append(sevenSegCharMap[ch])
                }
            }
        }.trim()

        if (mapped.isEmpty()) return null

        // Handle space where decimal point was missed on 7-seg LCD: e.g. "52 65" -> "52.65" or "53 . 60" -> "53.60"
        var normalized = mapped
            .replace(Regex("""\s*([.,])\s*"""), "$1")
            .replace(',', '.')

        if (!normalized.contains('.') && normalized.contains(' ')) {
            val parts = normalized.split(Regex("""\s+""")).filter { it.isNotBlank() }
            normalized = if (parts.size == 2 && parts[1].length in 1..2 && parts[0].length in 1..4) {
                "${parts[0]}.${parts[1]}"
            } else {
                parts.joinToString("")
            }
        } else {
            normalized = normalized.replace(" ", "")
        }

        normalized = normalized.trim('.')
        if (normalized.isEmpty()) return null

        // Reject multiple decimal points unless thousands separator pattern
        val dotCount = normalized.count { it == '.' }
        if (dotCount > 1) return null

        return normalized
    }

    /**
     * Generates plausible weight hypotheses from a repaired numeric token, including
     * dropped-decimal recovery (e.g. `5265` -> `52.65`, `5360` -> `53.60`), and picks the
     * highest-scoring hypothesis against the workspace's learned decimal/step/commodity history.
     */
    fun resolveBestWeightHypothesis(
        repairedToken: String,
        rawLookupKey: String,
        commodityPrior: CommodityWeightPrior?,
        profile: OcrLearningProfile
    ): Pair<Double, Float>? {
        // 1. Direct learned correction hit (highest trust)
        val exactLearned = profile.tokenCorrections[rawLookupKey]
        if (exactLearned != null) {
            val boost = 1.65f + min(exactLearned.count, 10) * 0.08f
            return exactLearned.weightKg to boost
        }

        val hasExplicitDot = repairedToken.contains('.')
        val directVal = repairedToken.toDoubleOrNull() ?: return null
        if (!directVal.isFinite() || directVal < 0.0) return null

        // Build candidate hypotheses: (weightKg, basePreference)
        val hypotheses = mutableListOf<Pair<Double, Float>>()
        if (directVal <= 10_000.0) {
            val explicitDecimals = if (hasExplicitDot) repairedToken.substringAfter('.').length else 0
            var baseScore = if (hasExplicitDot) 1.35f else 1.0f
            // If explicit dot matches learned dominant decimal places (e.g. 52.65 with 2 decimals), reward it
            if (hasExplicitDot && profile.hasLearnedDecimalVotes && explicitDecimals == profile.dominantDecimalPlaces) {
                baseScore += 0.35f
            }
            hypotheses.add(directVal to baseScore)
        }

        // Dropped-decimal recovery: common on small 7-segment LCDs like ZM110 where the tiny dot is missed
        // e.g. "5265" -> 52.65, "5360" -> 53.60, "526" -> 52.6
        val pureDigits = repairedToken.filter { it.isDigit() }
        if (!hasExplicitDot && pureDigits.length in 3..5) {
            val rawInt = pureDigits.toDoubleOrNull()
            if (rawInt != null && rawInt > 0.0) {
                val expectedDec = if (profile.hasLearnedDecimalVotes) profile.dominantDecimalPlaces else 2
                // Test 1-decimal and 2-decimal insertions
                listOf(1, 2).forEach { dec ->
                    val scaled = rawInt / 10.0.pow(dec)
                    if (scaled in 0.05..10_000.0) {
                        var pref = if (dec == expectedDec) 1.25f else 0.85f
                        // For 4-digit no-dot readings like 5265 / 5360, dividing by 100 gives typical sack weight (52.65)
                        if (pureDigits.length == 4 && dec == 2 && scaled in 1.0..500.0) {
                            pref += 0.25f
                        }
                        hypotheses.add(scaled to pref)
                    }
                }
            }
        }

        if (hypotheses.isEmpty()) return null

        var bestWeight = hypotheses.first().first
        var bestScore = -1f

        for ((candidateKg, basePref) in hypotheses) {
            var score = basePref
            score *= scoreAgainstStepIncrement(candidateKg, profile)
            score *= scoreAgainstCommodityPrior(candidateKg, commodityPrior)

            // Mild realistic warehouse sack sanity prior when no commodity history exists yet
            if (commodityPrior == null || commodityPrior.sampleCount < 2) {
                score *= when {
                    candidateKg == 0.0 -> 0.95f
                    candidateKg in 1.0..300.0 -> 1.15f
                    candidateKg in 300.0..1500.0 -> 0.85f
                    else -> 0.35f
                }
            }

            if (score > bestScore) {
                bestScore = score
                bestWeight = candidateKg
            }
        }

        return bestWeight to bestScore
    }

    private fun scoreAgainstStepIncrement(weightKg: Double, profile: OcrLearningProfile): Float {
        if (!profile.hasLearnedStepVotes && profile.totalLearnedSamples < 3) return 1.0f
        val step = profile.dominantStepIncrement.coerceIn(0.01, 10.0)
        val nearestMultiple = (weightKg / step).roundToInt() * step
        val diff = abs(weightKg - nearestMultiple)
        return when {
            diff <= 0.006 -> 1.22f // Exact multiple of learned scale increment (e.g., 52.65 / 53.60 for 0.05)
            diff <= step * 0.25 -> 1.0f
            else -> 0.78f
        }
    }

    private fun scoreAgainstCommodityPrior(weightKg: Double, prior: CommodityWeightPrior?): Float {
        if (prior == null || prior.sampleCount < 2) return 1.0f
        // Always allow near-zero readings so Auto-Cycle reset-to-zero works reliably!
        if (weightKg <= 1.0) return 1.05f

        val span = max(prior.p90Kg - prior.p10Kg, prior.medianKg * 0.20).coerceAtLeast(5.0)
        return when {
            weightKg in (prior.p10Kg - span * 0.35)..(prior.p90Kg + span * 0.35) -> 1.55f
            weightKg in (prior.minKg * 0.5)..(prior.maxKg * 1.5) -> 1.20f
            weightKg in (prior.minKg * 0.2)..(prior.maxKg * 2.2) -> 0.70f
            else -> 0.22f // Far outside historical commodity range (e.g., 5265 kg vs 52 kg sacks, or 6.94 kg carton)
        }
    }

    /**
     * Selects the best scale indicator reading from OCR text line candidates using:
     * - Locked LCD ROI isolation (when active)
     * - Cardboard/packaging/bezel distractor filtering
     * - Static background distractor tracking
     * - 7-segment character repair & dropped-decimal recovery
     * - Workspace historical commodity prior & scale step scoring
     */
    fun selectSmartIndicator(
        candidates: List<ScaleIndicatorNumberParser.RawTextCandidate>,
        activeCommodityId: String?,
        profile: OcrLearningProfile,
        lockedRoiRect: NormalizedRect?,
        distractorTracker: StaticDistractorTracker? = null,
        nowMs: Long = System.currentTimeMillis()
    ): OcrIndicatorDetection? {
        val insideLockedRoi = lockedRoiRect != null
        val prior = activeCommodityId?.let { profile.commodityPriors[it] }

        var best: OcrIndicatorDetection? = null
        var bestScore = -1f

        for (candidate in candidates) {
            if (isDistractorLine(candidate.text, insideLockedRoi)) continue

            val repaired = repairSevenSegmentNumericToken(candidate.text, insideLockedRoi) ?: continue
            val lookupKey = normalizeRawLookupKey(candidate.text)
            val (weightKg, hypothesisScore) = resolveBestWeightHypothesis(
                repairedToken = repaired,
                rawLookupKey = lookupKey,
                commodityPrior = prior,
                profile = profile
            ) ?: continue

            val box = candidate.normalizedBox
            if (!insideLockedRoi && (box.width < 0.015f || box.height < 0.008f)) continue

            // Spatial & size scoring
            val areaFactor = (ln(1.0 + box.area * 800.0).toFloat()).coerceAtLeast(0.25f)
            val centerBias = if (insideLockedRoi) {
                1.0f + (1f - abs(box.centerX - 0.5f) * 0.4f)
            } else {
                val hBias = 1f - abs(box.centerX - 0.5f) * 0.45f
                val vBias = if (box.centerY in 0.06f..0.62f) 1.25f else 0.75f
                hBias * vBias
            }

            val staticPenalty = if (!insideLockedRoi && distractorTracker != null) {
                distractorTracker.observeAndPenalty(box, repaired, nowMs)
            } else {
                1.0f
            }

            val totalScore = areaFactor * centerBias * hypothesisScore * staticPenalty
            if (totalScore > bestScore) {
                bestScore = totalScore
                // Map ROI-relative bounding box back into full-frame normalized coordinates when ROI is locked
                val frameBox = if (lockedRoiRect != null) {
                    NormalizedRect(
                        left = (lockedRoiRect.left + box.left * lockedRoiRect.width).coerceIn(0f, 1f),
                        top = (lockedRoiRect.top + box.top * lockedRoiRect.height).coerceIn(0f, 1f),
                        right = (lockedRoiRect.left + box.right * lockedRoiRect.width).coerceIn(0f, 1f),
                        bottom = (lockedRoiRect.top + box.bottom * lockedRoiRect.height).coerceIn(0f, 1f)
                    )
                } else {
                    box
                }
                best = OcrIndicatorDetection(
                    weightKg = weightKg,
                    rawText = candidate.text.trim(),
                    normalizedBox = frameBox,
                    timestampMillis = nowMs
                )
            }
        }
        return best
    }

    /**
     * Silently updates the workspace OCR learning profile from a confirmed weight value
     * (entered via Manual, Voice, BLE, OCR, cell overwrite, or Gemini Vision verification).
     */
    fun learnFromConfirmedWeight(
        current: OcrLearningProfile,
        commodityId: String?,
        confirmedWeightKg: Double,
        rawOcrText: String? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): OcrLearningProfile {
        if (!confirmedWeightKg.isFinite() || confirmedWeightKg <= 0.0 || confirmedWeightKg > 10_000.0) {
            return current
        }

        // 1. Update commodity weight prior (exponential moving quantiles for bounded memory)
        val updatedPriors = LinkedHashMap(current.commodityPriors)
        if (!commodityId.isNullOrBlank()) {
            val prev = updatedPriors[commodityId]
            updatedPriors[commodityId] = if (prev == null) {
                CommodityWeightPrior(
                    minKg = confirmedWeightKg,
                    maxKg = confirmedWeightKg,
                    medianKg = confirmedWeightKg,
                    p10Kg = confirmedWeightKg * 0.90,
                    p90Kg = confirmedWeightKg * 1.10,
                    sampleCount = 1
                )
            } else {
                val n = prev.sampleCount + 1
                val alpha = (1.0 / min(n, 30)).coerceIn(0.03, 0.35)
                val newMedian = prev.medianKg + alpha * (confirmedWeightKg - prev.medianKg)
                val newP10 = if (confirmedWeightKg < prev.medianKg) {
                    prev.p10Kg + alpha * 1.2 * (confirmedWeightKg - prev.p10Kg)
                } else {
                    prev.p10Kg + alpha * 0.25 * (newMedian * 0.85 - prev.p10Kg)
                }
                val newP90 = if (confirmedWeightKg > prev.medianKg) {
                    prev.p90Kg + alpha * 1.2 * (confirmedWeightKg - prev.p90Kg)
                } else {
                    prev.p90Kg + alpha * 0.25 * (newMedian * 1.15 - prev.p90Kg)
                }
                CommodityWeightPrior(
                    minKg = min(prev.minKg, confirmedWeightKg),
                    maxKg = max(prev.maxKg, confirmedWeightKg),
                    medianKg = newMedian,
                    p10Kg = min(newP10, newMedian).coerceAtLeast(0.0),
                    p90Kg = max(newP90, newMedian),
                    sampleCount = n
                )
            }
        }

        // 2. Infer decimal places & scale step increment votes
        val updatedVotes = LinkedHashMap(current.decimalVotes)
        val hundredths = (confirmedWeightKg * 100.0).roundToInt()
        val decKey = when {
            hundredths % 100 == 0 -> "d0"
            hundredths % 10 == 0 -> "d1"
            else -> "d2"
        }
        updatedVotes[decKey] = (updatedVotes[decKey] ?: 0) + 1

        val stepKey = when {
            hundredths % 100 == 0 -> "s1.0"
            hundredths % 50 == 0 -> "s0.5"
            hundredths % 10 == 0 -> "s0.1"
            hundredths % 5 == 0 -> "s0.05"
            else -> "s0.05"
        }
        updatedVotes[stepKey] = (updatedVotes[stepKey] ?: 0) + 1

        // 3. Learn raw-OCR -> confirmed weight correction pair (when raw OCR text is available)
        val updatedCorrections = LinkedHashMap(current.tokenCorrections)
        val updatedConfusions = LinkedHashMap(current.charConfusions)

        if (!rawOcrText.isNullOrBlank()) {
            val lookupKey = normalizeRawLookupKey(rawOcrText)
            val cleanDirect = repairSevenSegmentNumericToken(rawOcrText, insideLockedRoi = true)?.toDoubleOrNull()
            // Only record correction if raw token is reasonably close or looks like a 7-seg misread/dropped dot
            val looksRelated = lookupKey.length in 2..10 && (
                (cleanDirect != null && (
                    abs(cleanDirect - confirmedWeightKg) <= max(10.0, confirmedWeightKg * 0.25) ||
                    abs(cleanDirect / 10.0 - confirmedWeightKg) <= 2.0 ||
                    abs(cleanDirect / 100.0 - confirmedWeightKg) <= 2.0
                )) || lookupKey.any { it.isLetter() }
            )
            if (looksRelated) {
                val prevEntry = updatedCorrections[lookupKey]
                val newCount = if (prevEntry != null && abs(prevEntry.weightKg - confirmedWeightKg) <= 0.01) {
                    prevEntry.count + 1
                } else {
                    1
                }
                updatedCorrections[lookupKey] = TokenCorrectionEntry(
                    weightKg = confirmedWeightKg,
                    count = newCount,
                    updatedAtMillis = nowMillis
                )

                // Record single-character 7-segment substitutions (e.g. S->5, O->0)
                val targetStr = String.format(java.util.Locale.US, "%.2f", confirmedWeightKg)
                val rawNoDot = lookupKey.replace(".", "").replace(",", "")
                val targetNoDot = targetStr.replace(".", "")
                if (rawNoDot.length == targetNoDot.length) {
                    for (i in rawNoDot.indices) {
                        val r = rawNoDot[i]
                        val t = targetNoDot[i]
                        if (r != t && (r.isLetter() || r.isDigit())) {
                            val pairKey = "$r->$t"
                            updatedConfusions[pairKey] = (updatedConfusions[pairKey] ?: 0) + 1
                        }
                    }
                }
            }
        }

        val resolvedDecimals = OcrLearningProfile.resolveDominantDecimalPlaces(updatedVotes, current.dominantDecimalPlaces)
        val resolvedStep = OcrLearningProfile.resolveDominantStep(updatedVotes, current.dominantStepIncrement)

        return OcrLearningProfile(
            dominantDecimalPlaces = resolvedDecimals,
            dominantStepIncrement = resolvedStep,
            totalLearnedSamples = current.totalLearnedSamples + 1,
            commodityPriors = updatedPriors.entries
                .sortedByDescending { it.value.sampleCount }
                .take(OcrLearningProfile.MAX_COMMODITY_PRIORS)
                .associate { it.key to it.value },
            tokenCorrections = updatedCorrections.entries
                .sortedWith(compareByDescending<Map.Entry<String, TokenCorrectionEntry>> { it.value.count }
                    .thenByDescending { it.value.updatedAtMillis })
                .take(OcrLearningProfile.MAX_TOKEN_CORRECTIONS)
                .associate { it.key to it.value },
            charConfusions = updatedConfusions.entries
                .sortedByDescending { it.value }
                .take(OcrLearningProfile.MAX_CHAR_CONFUSIONS)
                .associate { it.key to it.value },
            decimalVotes = updatedVotes,
            updatedAtMillis = nowMillis
        )
    }

    /**
     * Passively bootstraps commodity priors & decimal/step patterns from existing
     * ApprovedTicket and PendingTicket history so OCR is immediately smart on first use.
     */
    fun bootstrapFromHistoricalTickets(
        current: OcrLearningProfile,
        weightsByCommodity: Map<String, List<Double>>,
        nowMillis: Long = System.currentTimeMillis()
    ): OcrLearningProfile {
        val totalIncoming = weightsByCommodity.values.sumOf { it.size }
        if (totalIncoming == 0) return current

        val updatedPriors = LinkedHashMap(current.commodityPriors)
        val updatedVotes = LinkedHashMap(current.decimalVotes)
        var addedSamples = 0

        for ((commId, rawWeights) in weightsByCommodity) {
            val valid = rawWeights.filter { it.isFinite() && it > 0.0 && it <= 10_000.0 }.sorted()
            if (valid.isEmpty()) continue

            val existing = updatedPriors[commId]
            if (existing == null || valid.size > existing.sampleCount) {
                val n = valid.size
                val median = valid[n / 2]
                val p10 = valid[((n - 1) * 0.10).roundToInt().coerceIn(0, n - 1)]
                val p90 = valid[((n - 1) * 0.90).roundToInt().coerceIn(0, n - 1)]
                updatedPriors[commId] = CommodityWeightPrior(
                    minKg = min(existing?.minKg ?: valid.first(), valid.first()),
                    maxKg = max(existing?.maxKg ?: valid.last(), valid.last()),
                    medianKg = median,
                    p10Kg = p10,
                    p90Kg = p90,
                    sampleCount = max(existing?.sampleCount ?: 0, n)
                )
            }

            if (current.totalLearnedSamples < totalIncoming) {
                for (w in valid) {
                    val hundredths = (w * 100.0).roundToInt()
                    val decKey = when {
                        hundredths % 100 == 0 -> "d0"
                        hundredths % 10 == 0 -> "d1"
                        else -> "d2"
                    }
                    updatedVotes[decKey] = (updatedVotes[decKey] ?: 0) + 1
                    val stepKey = when {
                        hundredths % 100 == 0 -> "s1.0"
                        hundredths % 50 == 0 -> "s0.5"
                        hundredths % 10 == 0 -> "s0.1"
                        else -> "s0.05"
                    }
                    updatedVotes[stepKey] = (updatedVotes[stepKey] ?: 0) + 1
                    addedSamples++
                }
            }
        }

        val resolvedDecimals = OcrLearningProfile.resolveDominantDecimalPlaces(updatedVotes, current.dominantDecimalPlaces)
        val resolvedStep = OcrLearningProfile.resolveDominantStep(updatedVotes, current.dominantStepIncrement)

        return current.copy(
            dominantDecimalPlaces = resolvedDecimals,
            dominantStepIncrement = resolvedStep,
            totalLearnedSamples = max(current.totalLearnedSamples, addedSamples),
            commodityPriors = updatedPriors.entries
                .sortedByDescending { it.value.sampleCount }
                .take(OcrLearningProfile.MAX_COMMODITY_PRIORS)
                .associate { it.key to it.value },
            decimalVotes = updatedVotes,
            updatedAtMillis = max(current.updatedAtMillis, nowMillis)
        )
    }
}
