package com.example.domain

import java.util.Locale

/**
 * Parses Indonesian continuous voice utterances into a sequence of 1-decimal weights.
 * Supports:
 * - Digit streams: "50,5 48 52.3" -> [50.5, 48.0, 52.3]
 * - Mixed digits & words: "50 koma 5 48 setengah 52" -> [50.5, 48.5, 52.0]
 * - Pure Indonesian words: "lima puluh koma lima empat delapan lima dua" -> [50.5, 48.0, 52.0]
 */
object IndonesianVoiceNumberParser {

    private val unitMap = mapOf(
        "nol" to 0, "kosong" to 0,
        "satu" to 1, "se" to 1,
        "dua" to 2,
        "tiga" to 3,
        "empat" to 4,
        "lima" to 5,
        "enam" to 6, "nam" to 6,
        "tujuh" to 7, "tuju" to 7,
        "delapan" to 8, "lapan" to 8,
        "sembilan" to 9
    )

    private val fillerWords = setOf(
        "kilo", "kilogram", "kg", "terus", "lanjut", "dan", "sama", "kotak", "karung", "berat"
    )

    fun parseSequence(transcript: String): List<Double> {
        if (transcript.isBlank()) return emptyList()

        // Normalize punctuation while keeping decimal commas/dots inside digits
        val normalized = transcript
            .lowercase(Locale.forLanguageTag("id-ID"))
            .replace(Regex("(?<=\\d),(?=\\d)"), ".")
            .replace(";", " ")
            .replace("/", " ")
            .replace("-", " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        val rawTokens = normalized.split(" ").filter { it.isNotBlank() && it !in fillerWords }
        if (rawTokens.isEmpty()) return emptyList()

        val results = mutableListOf<Double>()
        var i = 0

        while (i < rawTokens.size) {
            val token = rawTokens[i]

            // Case 1: direct numeric token (e.g., "52.5", "48", "50")
            val directNum = token.replace(',', '.').toDoubleOrNull()
            if (directNum != null) {
                var value = directNum
                i++
                // Check trailing "koma <digit>" or "titik <digit>" or "setengah"
                if (i < rawTokens.size) {
                    val next = rawTokens[i]
                    if (next == "setengah") {
                        value += 0.5
                        i++
                    } else if ((next == "koma" || next == "titik") && i + 1 < rawTokens.size) {
                        val decToken = rawTokens[i + 1]
                        val decDigit = decToken.toIntOrNull() ?: unitMap[decToken]
                        if (decDigit != null && decDigit in 0..9) {
                            value += decDigit / 10.0
                            i += 2
                        } else {
                            i++
                        }
                    }
                }
                val rounded = WeighingCalculator.round1(value)
                if (rounded > 0.0 && rounded <= 9999.9) {
                    results.add(rounded)
                }
                continue
            }

            // Case 2: Spoken Indonesian number phrase
            val parsedPhrase = consumeIndonesianNumber(rawTokens, i)
            if (parsedPhrase != null) {
                val (value, nextIdx) = parsedPhrase
                val rounded = WeighingCalculator.round1(value)
                if (rounded > 0.0 && rounded <= 9999.9) {
                    results.add(rounded)
                }
                i = nextIdx
            } else {
                i++
            }
        }

        return results
    }

    private fun consumeIndonesianNumber(tokens: List<String>, startIndex: Int): Pair<Double, Int>? {
        var idx = startIndex
        var whole = 0
        var hasWhole = false
        var decimal = 0.0

        val first = tokens[idx]
        if (first == "seratus") {
            whole = 100
            hasWhole = true
            idx++
        } else if (first == "sepuluh") {
            whole = 10
            hasWhole = true
            idx++
        } else if (first == "sebelas") {
            whole = 11
            hasWhole = true
            idx++
        } else if (first in unitMap) {
            val d1 = unitMap[first]!!
            idx++
            if (idx < tokens.size) {
                when (tokens[idx]) {
                    "ratus" -> {
                        whole = d1 * 100
                        hasWhole = true
                        idx++
                    }
                    "puluh" -> {
                        whole = d1 * 10
                        hasWhole = true
                        idx++
                    }
                    "belas" -> {
                        whole = 10 + d1
                        hasWhole = true
                        idx++
                    }
                    else -> {
                        // Shorthand warehouse speech: "empat delapan" -> 48, "lima dua" -> 52
                        val d2 = unitMap[tokens[idx]]
                        val nextAfterD2 = tokens.getOrNull(idx + 1)
                        if (d1 in 1..9 && d2 != null && nextAfterD2 != "puluh" && nextAfterD2 != "ratus" && nextAfterD2 != "belas") {
                            whole = d1 * 10 + d2
                            hasWhole = true
                            idx++
                        } else {
                            whole = d1
                            hasWhole = true
                        }
                    }
                }
            } else {
                whole = d1
                hasWhole = true
            }
        } else {
            return null
        }

        // If we parsed hundreds (e.g., "seratus dua puluh lima"), consume tens/units
        if (whole >= 100 && whole % 100 == 0 && idx < tokens.size) {
            val t = tokens[idx]
            when {
                t == "sepuluh" -> {
                    whole += 10
                    idx++
                }
                t == "sebelas" -> {
                    whole += 11
                    idx++
                }
                t in unitMap -> {
                    val d = unitMap[t]!!
                    val next = tokens.getOrNull(idx + 1)
                    when (next) {
                        "puluh" -> {
                            whole += d * 10
                            idx += 2
                        }
                        "belas" -> {
                            whole += 10 + d
                            idx += 2
                        }
                        else -> {
                            whole += d
                            idx++
                        }
                    }
                }
            }
        }

        // If we parsed tens (e.g., "lima puluh lima"), consume trailing single unit
        if (whole >= 20 && whole % 10 == 0 && idx < tokens.size) {
            val t = tokens[idx]
            val next = tokens.getOrNull(idx + 1)
            if (t in unitMap && next != "puluh" && next != "ratus" && next != "belas") {
                whole += unitMap[t]!!
                idx++
            }
        }

        // Check decimal part: "koma lima" / "titik 5" / "setengah"
        if (idx < tokens.size) {
            val t = tokens[idx]
            if (t == "setengah") {
                decimal = 0.5
                idx++
            } else if ((t == "koma" || t == "titik") && idx + 1 < tokens.size) {
                val dt = tokens[idx + 1]
                val d = dt.toIntOrNull() ?: unitMap[dt]
                if (d != null && d in 0..9) {
                    decimal = d / 10.0
                    idx += 2
                }
            }
        }

        return if (hasWhole) Pair(whole + decimal, idx) else null
    }
}
