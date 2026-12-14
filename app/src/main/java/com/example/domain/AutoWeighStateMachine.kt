package com.example.domain

import kotlin.math.abs

data class AutoWeighTickOutput(
    val nextState: AutoWeighRuntimeState,
    val capturedWeightKg: Double? = null,
    val capturedWeightFormatted: String? = null
)

/**
 * Pure, deterministic state machine for Hands-Free Automatic Weighing:
 * 1. WAITING_FOR_LOAD: waits for liveWeightKg >= minThresholdWeight
 * 2. STABILIZING: holds steady within +-stabilityTolerance for stabilityDurationSeconds;
 *    cancels back to WAITING_FOR_LOAD if weight drops below minThresholdWeight, or resets
 *    anchor + timer if fluctuation exceeds stabilityTolerance.
 *    Upon completion, triggers a single capture and transitions to LOCKED_WAITING_ZERO.
 * 3. LOCKED_WAITING_ZERO: ignores readings until liveWeightKg <= zeroResetThreshold
 *    continuously for at least ZERO_RESET_HOLD_MS (500ms), then returns to WAITING_FOR_LOAD.
 */
object AutoWeighStateMachine {

    const val ZERO_RESET_HOLD_MS: Long = 500L

    fun step(
        currentState: AutoWeighRuntimeState,
        liveWeightKg: Double,
        isConnected: Boolean,
        config: AutoWeighConfig,
        precision: WeightDecimalPrecision,
        deltaMs: Long
    ): AutoWeighTickOutput {
        if (!config.autoWeighEnabled || !isConnected) {
            return AutoWeighTickOutput(
                nextState = currentState.copy(
                    phase = AutoWeighPhase.WAITING_FOR_LOAD,
                    anchorWeightKg = 0.0,
                    stabilizingElapsedMs = 0L,
                    zeroHoldElapsedMs = 0L
                )
            )
        }

        val safeDelta = deltaMs.coerceAtLeast(0L)
        val minThreshold = config.minThresholdWeight.coerceAtLeast(0.1)
        val requiredDurationMs = config.stabilityDurationSeconds.coerceIn(1, 30) * 1000L
        val tolerance = config.stabilityTolerance.coerceAtLeast(0.0)
        val zeroThreshold = config.zeroResetThreshold.coerceAtLeast(0.0)

        return when (currentState.phase) {
            AutoWeighPhase.WAITING_FOR_LOAD -> {
                if (liveWeightKg >= minThreshold) {
                    AutoWeighTickOutput(
                        nextState = currentState.copy(
                            phase = AutoWeighPhase.STABILIZING,
                            anchorWeightKg = liveWeightKg,
                            stabilizingElapsedMs = 0L,
                            zeroHoldElapsedMs = 0L
                        )
                    )
                } else {
                    AutoWeighTickOutput(
                        nextState = currentState.copy(
                            stabilizingElapsedMs = 0L,
                            zeroHoldElapsedMs = 0L
                        )
                    )
                }
            }

            AutoWeighPhase.STABILIZING -> {
                if (liveWeightKg < minThreshold) {
                    AutoWeighTickOutput(
                        nextState = currentState.copy(
                            phase = AutoWeighPhase.WAITING_FOR_LOAD,
                            anchorWeightKg = 0.0,
                            stabilizingElapsedMs = 0L,
                            zeroHoldElapsedMs = 0L
                        )
                    )
                } else if (abs(liveWeightKg - currentState.anchorWeightKg) > tolerance) {
                    // Load is still moving — reset anchor and restart countdown cleanly
                    AutoWeighTickOutput(
                        nextState = currentState.copy(
                            phase = AutoWeighPhase.STABILIZING,
                            anchorWeightKg = liveWeightKg,
                            stabilizingElapsedMs = 0L
                        )
                    )
                } else {
                    val nextElapsed = (currentState.stabilizingElapsedMs + safeDelta).coerceAtMost(requiredDurationMs)
                    if (nextElapsed >= requiredDurationMs) {
                        val roundedKg = precision.applyRoundDown(liveWeightKg)
                        val formatted = precision.formatWeight(liveWeightKg)
                        AutoWeighTickOutput(
                            nextState = currentState.copy(
                                phase = AutoWeighPhase.LOCKED_WAITING_ZERO,
                                anchorWeightKg = liveWeightKg,
                                stabilizingElapsedMs = requiredDurationMs,
                                zeroHoldElapsedMs = 0L,
                                lastCapturedWeightFormatted = formatted,
                                captureNonce = currentState.captureNonce + 1L
                            ),
                            capturedWeightKg = roundedKg,
                            capturedWeightFormatted = formatted
                        )
                    } else {
                        AutoWeighTickOutput(
                            nextState = currentState.copy(
                                stabilizingElapsedMs = nextElapsed
                            )
                        )
                    }
                }
            }

            AutoWeighPhase.LOCKED_WAITING_ZERO -> {
                if (liveWeightKg <= zeroThreshold) {
                    val nextZeroHold = currentState.zeroHoldElapsedMs + safeDelta
                    if (nextZeroHold >= ZERO_RESET_HOLD_MS) {
                        AutoWeighTickOutput(
                            nextState = currentState.copy(
                                phase = AutoWeighPhase.WAITING_FOR_LOAD,
                                anchorWeightKg = 0.0,
                                stabilizingElapsedMs = 0L,
                                zeroHoldElapsedMs = 0L
                            )
                        )
                    } else {
                        AutoWeighTickOutput(
                            nextState = currentState.copy(zeroHoldElapsedMs = nextZeroHold)
                        )
                    }
                } else {
                    AutoWeighTickOutput(
                        nextState = currentState.copy(zeroHoldElapsedMs = 0L)
                    )
                }
            }
        }
    }
}
