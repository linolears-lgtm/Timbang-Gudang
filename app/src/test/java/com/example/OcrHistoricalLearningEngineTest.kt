package com.example

import com.example.domain.EmployeeAutoRoiLearner
import com.example.domain.GlobalOcrExemplar
import com.example.domain.NormalizedRect
import com.example.domain.OcrHistoricalLearningEngine
import com.example.domain.OcrLearningProfile
import com.example.domain.OcrVisualExemplarMatcher
import com.example.domain.ScaleIndicatorNumberParser
import com.example.domain.TokenCorrectionEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrHistoricalLearningEngineTest {

    @Test
    fun rejectsCardboardAndBezelDistractorsFromRealScalePhotos() {
        val distractors = listOf(
            "NW = 6.94 KG",
            "GW = 8.32 KG",
            "CBM = 0.048 M3",
            "230mm",
            "4 Pcs",
            "ZM110",
            "Avery Weigh-Tronix",
            "2026/12/14 13:50",
            "MUGI"
        )
        for (line in distractors) {
            assertTrue(
                "Expected distractor to be rejected: '$line'",
                OcrHistoricalLearningEngine.isDistractorLine(line, insideLockedRoi = false)
            )
        }
        assertFalse(OcrHistoricalLearningEngine.isDistractorLine("52.65 kg", insideLockedRoi = false))
        assertFalse(OcrHistoricalLearningEngine.isDistractorLine("53.60", insideLockedRoi = false))
    }

    @Test
    fun repairsSevenSegmentLookalikeGlyphsFor5265And5360() {
        assertEquals("52.65", OcrHistoricalLearningEngine.repairSevenSegmentNumericToken("52.6S kg", insideLockedRoi = false))
        assertEquals("53.60", OcrHistoricalLearningEngine.repairSevenSegmentNumericToken("53.6O", insideLockedRoi = false))
        assertEquals("53.60", OcrHistoricalLearningEngine.repairSevenSegmentNumericToken("S3.6O", insideLockedRoi = true))
        assertEquals("52.65", OcrHistoricalLearningEngine.repairSevenSegmentNumericToken("52 65", insideLockedRoi = true))
        assertEquals("5265", OcrHistoricalLearningEngine.repairSevenSegmentNumericToken("526S", insideLockedRoi = true))
    }

    @Test
    fun recoversDroppedDecimalsUsingHistoricalCommodityPriorAndScaleStep() {
        val historicalWeights = mapOf(
            "kopra" to listOf(51.45, 52.10, 52.65, 53.05, 53.60, 54.20, 52.85, 51.90)
        )
        val profile = OcrHistoricalLearningEngine.bootstrapFromHistoricalTickets(
            current = OcrLearningProfile(),
            weightsByCommodity = historicalWeights
        )

        assertEquals(2, profile.dominantDecimalPlaces)
        assertEquals(0.05, profile.dominantStepIncrement, 0.001)
        val prior = profile.commodityPriors["kopra"]
        assertNotNull(prior)
        assertEquals(8, prior!!.sampleCount)

        // Dropped decimal point: "5265" -> 52.65 and "5360" -> 53.60
        val res1 = OcrHistoricalLearningEngine.resolveBestWeightHypothesis(
            repairedToken = "5265",
            rawLookupKey = "5265",
            commodityPrior = prior,
            profile = profile
        )
        assertNotNull(res1)
        assertEquals(52.65, res1!!.first, 0.001)

        val res2 = OcrHistoricalLearningEngine.resolveBestWeightHypothesis(
            repairedToken = "5360",
            rawLookupKey = "5360",
            commodityPrior = prior,
            profile = profile
        )
        assertNotNull(res2)
        assertEquals(53.60, res2!!.first, 0.001)
    }

    @Test
    fun selectsTrueScaleIndicatorOverCardboardNumbersInWarehouseScene() {
        val profile = OcrHistoricalLearningEngine.bootstrapFromHistoricalTickets(
            current = OcrLearningProfile(),
            weightsByCommodity = mapOf(
                "sawit" to listOf(50.25, 52.65, 53.60, 54.15, 51.80, 52.95)
            )
        )

        val sceneCandidates = listOf(
            // Cardboard box labels on the left/edges
            ScaleIndicatorNumberParser.RawTextCandidate("NW = 6.94 KG", NormalizedRect(0.05f, 0.25f, 0.25f, 0.30f)),
            ScaleIndicatorNumberParser.RawTextCandidate("GW = 8.32 KG", NormalizedRect(0.05f, 0.32f, 0.25f, 0.37f)),
            ScaleIndicatorNumberParser.RawTextCandidate("CBM = 0.048 M3", NormalizedRect(0.05f, 0.39f, 0.28f, 0.44f)),
            ScaleIndicatorNumberParser.RawTextCandidate("230mm", NormalizedRect(0.80f, 0.75f, 0.95f, 0.80f)),
            ScaleIndicatorNumberParser.RawTextCandidate("ZM110", NormalizedRect(0.55f, 0.28f, 0.63f, 0.31f)),
            // Unlabeled stray carton number near edge
            ScaleIndicatorNumberParser.RawTextCandidate("6.94", NormalizedRect(0.06f, 0.48f, 0.14f, 0.52f)),
            // Actual dark 7-segment LCD reading (even with a dropped decimal!)
            ScaleIndicatorNumberParser.RawTextCandidate("5265", NormalizedRect(0.56f, 0.31f, 0.64f, 0.35f))
        )

        val selected = OcrHistoricalLearningEngine.selectSmartIndicator(
            candidates = sceneCandidates,
            activeCommodityId = "sawit",
            profile = profile,
            lockedRoiRect = null
        )

        assertNotNull(selected)
        assertEquals(52.65, selected!!.weightKg, 0.001)
    }

    @Test
    fun silentLearningRemembersCorrectionAndMergesAcrossTeamDevices() {
        var deviceA = OcrLearningProfile()
        deviceA = OcrHistoricalLearningEngine.learnFromConfirmedWeight(
            current = deviceA,
            commodityId = "beras",
            confirmedWeightKg = 53.60,
            rawOcrText = "53.6O",
            nowMillis = 1000L
        )
        deviceA = OcrHistoricalLearningEngine.learnFromConfirmedWeight(
            current = deviceA,
            commodityId = "beras",
            confirmedWeightKg = 52.65,
            rawOcrText = "52.6S",
            nowMillis = 2000L
        )

        // Exact learned correction should immediately resolve "53.6O" -> 53.60
        val learnedHit = OcrHistoricalLearningEngine.resolveBestWeightHypothesis(
            repairedToken = "53.60",
            rawLookupKey = OcrHistoricalLearningEngine.normalizeRawLookupKey("53.6O"),
            commodityPrior = deviceA.commodityPriors["beras"],
            profile = deviceA
        )
        assertNotNull(learnedHit)
        assertEquals(53.60, learnedHit!!.first, 0.001)

        // Second team device with different commodity history
        val deviceB = OcrHistoricalLearningEngine.learnFromConfirmedWeight(
            current = OcrLearningProfile(),
            commodityId = "jagung",
            confirmedWeightKg = 48.50,
            rawOcrText = "4850",
            nowMillis = 3000L
        )

        val merged = deviceA.mergeWith(deviceB)
        assertTrue(merged.commodityPriors.containsKey("beras"))
        assertTrue(merged.commodityPriors.containsKey("jagung"))
        assertTrue(merged.tokenCorrections.containsKey("53.6O"))
        assertTrue(merged.tokenCorrections.containsKey("4850"))
        assertEquals(2, merged.totalLearnedSamples)
        assertEquals(53.60, merged.tokenCorrections["53.6O"]!!.weightKg, 0.001)
    }

    @Test
    fun globalConsensusMergeResistsSinglePoisonedShard() {
        val honest1 = OcrLearningProfile(
            totalLearnedSamples = 20,
            tokenCorrections = mapOf("52.6S" to TokenCorrectionEntry(weightKg = 52.65, count = 10, updatedAtMillis = 1000L)),
            decimalVotes = mapOf("dec_2" to 20, "step_005" to 20),
            updatedAtMillis = 1000L
        )
        val honest2 = OcrLearningProfile(
            totalLearnedSamples = 18,
            tokenCorrections = mapOf("52.6S" to TokenCorrectionEntry(weightKg = 52.65, count = 12, updatedAtMillis = 2000L)),
            decimalVotes = mapOf("dec_2" to 18, "step_005" to 18),
            updatedAtMillis = 2000L
        )
        // Poisoned shard attempts to override with huge count (999) — per-contributor cap (15) prevents takeover
        val poisoned = OcrLearningProfile(
            totalLearnedSamples = 50,
            tokenCorrections = mapOf("52.6S" to TokenCorrectionEntry(weightKg = 999.0, count = 999, updatedAtMillis = 9000L)),
            decimalVotes = mapOf("dec_0" to 999),
            updatedAtMillis = 9000L
        )

        val merged = OcrVisualExemplarMatcher.mergeGlobalShards(
            remoteShards = listOf(honest1, honest2, poisoned),
            localShard = null
        )

        assertEquals(88, merged.totalLearnedSamples)
        assertEquals(2, merged.dominantDecimalPlaces)
        assertNotNull(merged.tokenCorrections["52.6S"])
        assertEquals(52.65, merged.tokenCorrections["52.6S"]!!.weightKg, 0.001)
    }

    @Test
    fun visualExemplarMatcherFindsClosestLcdHashAndSelectsDiverseFewShotExamples() {
        val ex5265 = GlobalOcrExemplar(
            exemplarId = "ex1",
            contributorUid = "u1",
            weightKg = 52.65,
            formattedWeight = "52.65",
            rawOcrText = "52.6S",
            commodityName = "Kopra",
            visualHashHex = "0123456789abcdef0123456789abcdef",
            lcdCropWebpBase64 = "UklGRgAAAABXRUJQ",
            captureSource = "MANUAL",
            updatedAtMillis = 1000L
        )
        val ex5360 = GlobalOcrExemplar(
            exemplarId = "ex2",
            contributorUid = "u2",
            weightKg = 53.60,
            formattedWeight = "53.60",
            rawOcrText = "53.6O",
            commodityName = "Kopra",
            visualHashHex = "0123456789abcdef0000ffff0000ffff",
            lcdCropWebpBase64 = "UklGRgAAAABXRUJQ",
            captureSource = "GEMINI_VISION",
            updatedAtMillis = 2000L
        )
        val ex4810 = GlobalOcrExemplar(
            exemplarId = "ex3",
            contributorUid = "u3",
            weightKg = 48.10,
            formattedWeight = "48.10",
            rawOcrText = "48.10",
            commodityName = "Jagung",
            visualHashHex = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            lcdCropWebpBase64 = "UklGRgAAAABXRUJQ",
            captureSource = "BLE_CYCLE",
            updatedAtMillis = 3000L
        )

        // Exact hash distance = 0; 1-bit flip distance = 1
        assertEquals(0, OcrVisualExemplarMatcher.hammingDistanceHex(ex5265.visualHashHex, ex5265.visualHashHex))
        assertEquals(1, OcrVisualExemplarMatcher.hammingDistanceHex("0123456789abcdef0123456789abcdee", ex5265.visualHashHex))

        // Live hash very close to ex5265 (1 bit diff) should match 52.65
        val match = OcrVisualExemplarMatcher.findClosestVisualMatch(
            liveHashHex = "0123456789abcdef0123456789abcdee",
            liveRawOcrText = "5265",
            exemplars = listOf(ex5265, ex5360, ex4810)
        )
        assertNotNull(match)
        assertEquals(52.65, match!!.exemplar.weightKg, 0.001)
        assertEquals(1, match.hammingDistance)

        // Completely unrelated hash should return null
        val noMatch = OcrVisualExemplarMatcher.findClosestVisualMatch(
            liveHashHex = "55555555555555555555555555555555",
            liveRawOcrText = "",
            exemplars = listOf(ex5265, ex5360)
        )
        assertNull(noMatch)

        // Few-shot selection prioritizes same commodity ("Kopra") and returns up to 2 diverse items
        val fewShot = OcrVisualExemplarMatcher.selectFewShotExemplars(
            exemplars = listOf(ex4810, ex5265, ex5360),
            commodityName = "KOPRA ",
            liveRawOcrText = "52.65",
            liveHashHex = "0123456789abcdef0123456789abcdee",
            maxCount = 2
        )
        assertEquals(2, fewShot.size)
        assertEquals("ex1", fewShot[0].exemplarId)
        assertEquals("ex2", fewShot[1].exemplarId)
    }

    @Test
    fun employeeAutoRoiLearnerLocksAfterThreeConsistentCapturesAndAdaptsWhenCameraMoves() {
        val learner = EmployeeAutoRoiLearner()
        val lcdBox1 = NormalizedRect(0.45f, 0.28f, 0.62f, 0.36f)
        val lcdBox2 = NormalizedRect(0.46f, 0.29f, 0.63f, 0.37f)
        val lcdBox3 = NormalizedRect(0.44f, 0.27f, 0.61f, 0.35f)

        // Unrelated stray carton number (detected 6.94 kg when confirmed 52.65 kg) must be ignored
        assertNull(learner.observeCaptureIndicatorBox(NormalizedRect(0.05f, 0.70f, 0.20f, 0.76f), 52.65, 6.94))

        // First two consistent hits accumulate without locking yet
        assertNull(learner.observeCaptureIndicatorBox(lcdBox1, 52.65, 52.65))
        assertNull(learner.observeCaptureIndicatorBox(lcdBox2, 53.60, 5360.0)) // dropped decimal still matches!

        // Third consistent hit establishes padded auto-locked ROI around the LCD center (~0.53, 0.32)
        val lockedRoi = learner.observeCaptureIndicatorBox(lcdBox3, 52.10, 52.10)
        assertNotNull(lockedRoi)
        assertTrue(lockedRoi!!.left < lcdBox1.left)
        assertTrue(lockedRoi.right > lcdBox1.right)
        assertTrue(lockedRoi.top < lcdBox1.top)
        assertTrue(lockedRoi.bottom > lcdBox1.bottom)

        // Now move camera mount to lower-left region: 3 outlier captures reset cluster, then 2 more re-lock
        val newLoc = NormalizedRect(0.12f, 0.65f, 0.28f, 0.73f)
        learner.observeCaptureIndicatorBox(newLoc, 51.0, 51.0) // outlier 1
        learner.observeCaptureIndicatorBox(newLoc, 51.2, 51.2) // outlier 2
        learner.observeCaptureIndicatorBox(newLoc, 51.4, 51.4) // outlier 3 -> resets cluster to newLoc (hit 1)
        learner.observeCaptureIndicatorBox(newLoc, 51.5, 51.5) // hit 2
        val relocked = learner.observeCaptureIndicatorBox(newLoc, 51.6, 51.6) // hit 3 -> relocks at newLoc!

        assertNotNull(relocked)
        assertTrue("Expected auto-ROI center X to shift left (< 0.30), got ${relocked!!.centerX}", relocked.centerX < 0.30f)
        assertTrue("Expected auto-ROI center Y to shift down (> 0.60), got ${relocked.centerY}", relocked.centerY > 0.60f)
    }
}
