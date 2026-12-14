package com.example

import com.example.domain.IndonesianVoiceNumberParser
import com.example.domain.WeighingCalculator
import org.junit.Assert.assertEquals
import org.junit.Test

class WeighingLogicTest {

    @Test
    fun calculatesSacksAndWeightsWithDynamicThresholdAndOptionalDecimalDeductions() {
        val weights = listOf(45.5, 82.3, 0.0, 80.0, 12.26)
        val summary = WeighingCalculator.summarizeWeights(
            weights = weights,
            sackThresholdKg = 80.0
        )

        // 45.5 -> 1 sack, 82.3 (> 80.0) -> 2 sacks, 0.0 -> 0, 80.0 (<= 80.0) -> 1 sack, 12.26 -> 1 sack
        assertEquals(4, summary.filledCount)
        assertEquals(5, summary.totalSacks)
        // 45.5 + 82.3 + 80.0 + 12.3 = 220.1
        assertEquals(220.1, summary.totalBrutoKg, 0.01)

        val sackTare = WeighingCalculator.defaultSackTare(summary.totalSacks, 1.0)
        assertEquals(5.0, sackTare, 0.01)

        // Netto = 220.1 - 5.0 - 2.5 (optional moisture kg) - 0.0 (optional impurity blank) = 212.6
        val netto = WeighingCalculator.calculateNetto(
            totalBrutoKg = summary.totalBrutoKg,
            sackTareKg = sackTare,
            moistureDeductionKg = 2.5,
            impurityDeductionKg = 0.0
        )
        assertEquals(212.6, netto, 0.01)
    }

    @Test
    fun allowsBlankZeroOptionalDeductionsWithCustomCommodityThreshold() {
        val summary = WeighingCalculator.summarizeWeights(
            weights = listOf(31.0, 29.5),
            sackThresholdKg = 30.0 // Bunga Pala custom threshold
        )
        // 31.0 > 30.0 -> 2 sacks; 29.5 -> 1 sack => 3 sacks total
        assertEquals(3, summary.totalSacks)
        assertEquals(60.5, summary.totalBrutoKg, 0.01)

        val sackTare = WeighingCalculator.defaultSackTare(summary.totalSacks, 0.5)
        assertEquals(1.5, sackTare, 0.01)

        val netto = WeighingCalculator.calculateNetto(
            totalBrutoKg = summary.totalBrutoKg,
            sackTareKg = sackTare,
            moistureDeductionKg = 0.0,
            impurityDeductionKg = 0.0
        )
        assertEquals(59.0, netto, 0.01)
    }

    @Test
    fun parsesIndonesianMultiNumberSpeechUtterance() {
        val parsedDigits = IndonesianVoiceNumberParser.parseSequence("52,5 48 61.2 75,0")
        assertEquals(listOf(52.5, 48.0, 61.2, 75.0), parsedDigits)

        val parsedWords = IndonesianVoiceNumberParser.parseSequence(
            "lima puluh dua koma lima empat puluh delapan enam puluh satu koma dua"
        )
        assertEquals(listOf(52.5, 48.0, 61.2), parsedWords)

        val parsedMixed = IndonesianVoiceNumberParser.parseSequence(
            "50 setengah 48 koma 3 lanjut 62 kilo"
        )
        assertEquals(listOf(50.5, 48.3, 62.0), parsedMixed)
    }
}
