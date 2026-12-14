package com.example

import com.example.domain.AutoWeighConfig
import com.example.domain.AutoWeighPhase
import com.example.domain.AutoWeighRuntimeState
import com.example.domain.AutoWeighStateMachine
import com.example.domain.BleScaleUuids
import com.example.domain.MacAddressUtils
import com.example.domain.ScaleDivisorMode
import com.example.domain.UniversalScaleStreamBuffer
import com.example.domain.UniversalWeightParser
import com.example.domain.WeightDecimalPrecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BleScaleParserTest {

    @Test
    fun parsesAlexaTm2ExactPacketWithNullPadding() {
        // 20 20 37 31 37 35 0A 00 -> "  7175\n" -> 71.75 kg
        val packet = byteArrayOf(0x20, 0x20, 0x37, 0x31, 0x37, 0x35, 0x0A, 0x00)
        val buffer = UniversalScaleStreamBuffer()

        val (raw, readings) = buffer.appendBytes(packet, divisorMode = ScaleDivisorMode.AUTO)

        assertEquals("7175", raw)
        assertEquals(1, readings.size)
        assertEquals(71.75, readings[0].weightKg, 0.0001)
        assertEquals("71.75", readings[0].formattedWeight)
        assertEquals("kg", readings[0].detectedUnit)
        assertNull(readings[0].originalUnitBadge())
    }

    @Test
    fun parsesExplicitDecimalAsciiFormatsWithoutDividing() {
        val stGs = UniversalWeightParser.parseAsciiLine("ST,GS,+  15.50kg")
        assertNotNull(stGs)
        assertEquals(15.50, stGs!!.weightKg, 0.0001)
        assertEquals("15.50", stGs.formattedWeight)

        val usNt = UniversalWeightParser.parseAsciiLine("US,NT,-004.25kg")
        assertNotNull(usNt)
        assertEquals(-4.25, usNt!!.weightKg, 0.0001)
        assertEquals("-4.25", usNt.formattedWeight)

        val eqPrefix = UniversalWeightParser.parseAsciiLine("=012.50")
        assertNotNull(eqPrefix)
        assertEquals(12.50, eqPrefix!!.weightKg, 0.0001)
        assertEquals("12.50", eqPrefix.formattedWeight)
    }

    @Test
    fun parsesIntegerAsciiWithCustomDivisorModes() {
        val div1 = UniversalWeightParser.parseAsciiLine("  7635", ScaleDivisorMode.DIV_1)
        val div10 = UniversalWeightParser.parseAsciiLine("  7635", ScaleDivisorMode.DIV_10)
        val div100 = UniversalWeightParser.parseAsciiLine("  7635", ScaleDivisorMode.DIV_100)
        val div1000 = UniversalWeightParser.parseAsciiLine("  7635", ScaleDivisorMode.DIV_1000)

        assertEquals(7635.0, div1!!.weightKg, 0.0001)
        assertEquals(763.5, div10!!.weightKg, 0.0001)
        assertEquals(76.35, div100!!.weightKg, 0.0001)
        assertEquals(7.635, div1000!!.weightKg, 0.0001)
    }

    @Test
    fun parsesReversedAsciiStringsForA12eXk3190Adapters() {
        val reversed = UniversalWeightParser.parseAsciiLine(
            rawLine = "05.51=",
            divisorMode = ScaleDivisorMode.AUTO,
            reverseDigits = true
        )
        assertNotNull(reversed)
        assertEquals(15.50, reversed!!.weightKg, 0.0001)
        assertEquals("15.50", reversed.formattedWeight)
    }

    @Test
    fun detectsAndConvertsGramsAndPoundsToKgWhileKeepingOriginalBadge() {
        val grams = UniversalWeightParser.parseAsciiLine("1500 g")
        assertNotNull(grams)
        assertEquals("g", grams!!.detectedUnit)
        assertEquals(1500.0, grams.originalValueInUnit, 0.0001)
        assertEquals(1.50, grams.weightKg, 0.0001)
        assertEquals("1.50", grams.formattedWeight)
        assertEquals("1500 g", grams.originalUnitBadge())

        val pounds = UniversalWeightParser.parseAsciiLine("ST,GS, 10.00 lb")
        assertNotNull(pounds)
        assertEquals("lb", pounds!!.detectedUnit)
        assertEquals(10.0, pounds.originalValueInUnit, 0.0001)
        assertEquals(4.5359237, pounds.weightKg, 0.0001)
        assertEquals("4.54", pounds.formattedWeight)
        assertEquals("10.00 lb", pounds.originalUnitBadge())
    }

    @Test
    fun parsesStandardBluetoothWeightMeasurement2A9D() {
        // SI kg: flags=0x00, uint16=14350 (0x380E -> LE: 0x0E, 0x38) -> 14350 * 0.005 = 71.75 kg
        val siBytes = byteArrayOf(0x00, 0x0E, 0x38)
        val siReading = UniversalWeightParser.parseStandardWeightMeasurement2A9D(siBytes)
        assertNotNull(siReading)
        assertEquals(71.75, siReading!!.weightKg, 0.0001)
        assertEquals("kg", siReading.detectedUnit)

        // Imperial lb: flags=0x01, uint16=1000 (0x03E8 -> LE: 0xE8, 0x03) -> 10.00 lb -> 4.5359 kg
        val impBytes = byteArrayOf(0x01, 0xE8.toByte(), 0x03)
        val impReading = UniversalWeightParser.parseStandardWeightMeasurement2A9D(impBytes)
        assertNotNull(impReading)
        assertEquals("lb", impReading!!.detectedUnit)
        assertEquals(10.0, impReading.originalValueInUnit, 0.0001)
        assertEquals(4.5359237, impReading.weightKg, 0.0001)
    }

    @Test
    fun streamBufferStripsControlBytesAndFlushesWithoutNewline() {
        val buffer = UniversalScaleStreamBuffer()
        // STX (0x02) + " 42.80kg" + ETX (0x03) without CR/LF
        val noNewline = byteArrayOf(0x02) + " 42.80kg".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x03)

        val (_, immediate) = buffer.appendBytes(noNewline)
        assertTrue(immediate.isEmpty())
        assertTrue(buffer.hasPendingData())

        val (flushedRaw, flushedReading) = buffer.flushPending()
        assertEquals("42.80kg", flushedRaw)
        assertNotNull(flushedReading)
        assertEquals(42.80, flushedReading!!.weightKg, 0.0001)
        assertFalse(buffer.hasPendingData())
    }

    @Test
    fun roundDownDecimalPrecisionFloorsWithoutRoundingUp() {
        assertEquals("73.55", WeightDecimalPrecision.TWO_DECIMALS.formatWeight(73.559))
        assertEquals("73.5", WeightDecimalPrecision.ONE_DECIMAL_DOWN.formatWeight(73.55))
        assertEquals("73.5", WeightDecimalPrecision.ONE_DECIMAL_DOWN.formatWeight(73.59))
        assertEquals("73.5", WeightDecimalPrecision.ONE_DECIMAL_DOWN.formatWeight(73.50))
        assertEquals("73", WeightDecimalPrecision.WHOLE_DOWN.formatWeight(73.55))
        assertEquals("73", WeightDecimalPrecision.WHOLE_DOWN.formatWeight(73.99))
        assertEquals(73.5, WeightDecimalPrecision.ONE_DECIMAL_DOWN.applyRoundDown(73.58), 0.0001)
        assertEquals(73.0, WeightDecimalPrecision.WHOLE_DOWN.applyRoundDown(73.95), 0.0001)
    }

    @Test
    fun detectsLikelyScaleDevicesAndFormatsMacAddresses() {
        assertTrue(BleScaleUuids.isLikelyScaleDevice("BleSeriaPort", emptyList()))
        assertTrue(BleScaleUuids.isLikelyScaleDevice("XK3190-A12E", emptyList()))
        assertTrue(
            BleScaleUuids.isLikelyScaleDevice(
                "UnknownBT",
                listOf("0000ffe0-0000-1000-8000-00805f9b34fb")
            )
        )
        assertFalse(BleScaleUuids.isLikelyScaleDevice("MyHeadphones", emptyList()))

        assertEquals("97:02:02:27:12:23", MacAddressUtils.formatMacInput("970202271223"))
        assertTrue(MacAddressUtils.isValidMac("97:02:02:27:12:23"))
        assertFalse(MacAddressUtils.isValidMac("97:02:02:27"))
    }

    @Test
    fun autoWeighStateMachineFullLifecyclePreventsDuplicatesUntilZeroReset() {
        val config = AutoWeighConfig(
            autoWeighEnabled = true,
            minThresholdWeight = 100.0,
            stabilityDurationSeconds = 5,
            stabilityTolerance = 0.05,
            zeroResetThreshold = 0.2
        )
        val precision = WeightDecimalPrecision.ONE_DECIMAL_DOWN

        var state = AutoWeighRuntimeState()

        // 1. Below min threshold stays WAITING_FOR_LOAD
        var out = AutoWeighStateMachine.step(state, 50.0, true, config, precision, 500L)
        state = out.nextState
        assertEquals(AutoWeighPhase.WAITING_FOR_LOAD, state.phase)
        assertNull(out.capturedWeightFormatted)

        // 2. Load >= 100 kg starts STABILIZING
        out = AutoWeighStateMachine.step(state, 125.58, true, config, precision, 100L)
        state = out.nextState
        assertEquals(AutoWeighPhase.STABILIZING, state.phase)
        assertEquals(0L, state.stabilizingElapsedMs)

        // 3. Steady within ±0.05 kg advances timer to 3000ms
        out = AutoWeighStateMachine.step(state, 125.60, true, config, precision, 3000L)
        state = out.nextState
        assertEquals(AutoWeighPhase.STABILIZING, state.phase)
        assertEquals(3000L, state.stabilizingElapsedMs)

        // 4. Fluctuation > 0.05 kg resets timer and updates anchor
        out = AutoWeighStateMachine.step(state, 126.20, true, config, precision, 500L)
        state = out.nextState
        assertEquals(AutoWeighPhase.STABILIZING, state.phase)
        assertEquals(0L, state.stabilizingElapsedMs)
        assertEquals(126.20, state.anchorWeightKg, 0.0001)

        // 5. Hold steady for full 5000ms -> captures once with round-down precision and locks
        out = AutoWeighStateMachine.step(state, 126.19, true, config, precision, 5000L)
        state = out.nextState
        assertEquals(AutoWeighPhase.LOCKED_WAITING_ZERO, state.phase)
        assertEquals("126.1", out.capturedWeightFormatted)
        assertEquals(126.1, out.capturedWeightKg!!, 0.0001)
        assertEquals(1L, state.captureNonce)

        // 6. Keeping load on scale does NOT trigger duplicate capture
        out = AutoWeighStateMachine.step(state, 126.19, true, config, precision, 6000L)
        state = out.nextState
        assertEquals(AutoWeighPhase.LOCKED_WAITING_ZERO, state.phase)
        assertNull(out.capturedWeightFormatted)
        assertEquals(1L, state.captureNonce)

        // 7. Momentary drop <= 0.2 kg for only 300ms does not unlock yet
        out = AutoWeighStateMachine.step(state, 0.1, true, config, precision, 300L)
        state = out.nextState
        assertEquals(AutoWeighPhase.LOCKED_WAITING_ZERO, state.phase)

        // 8. Additional 250ms at <= 0.2 kg (>= 500ms total) unlocks back to WAITING_FOR_LOAD
        out = AutoWeighStateMachine.step(state, 0.0, true, config, precision, 250L)
        state = out.nextState
        assertEquals(AutoWeighPhase.WAITING_FOR_LOAD, state.phase)
    }
}
