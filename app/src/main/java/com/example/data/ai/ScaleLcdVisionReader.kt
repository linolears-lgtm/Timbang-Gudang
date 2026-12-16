package com.example.data.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import com.example.domain.CommodityWeightPrior
import com.example.domain.GlobalOcrExemplar
import com.example.domain.OcrLearningProfile
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class ScaleVisionReadResult(
    val weightKg: Double,
    val rawDisplayText: String,
    val confidence: String,
    val unit: String
)

private const val VISION_TAG = "ScaleLcdVisionAI"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val VISION_TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val VISION_NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val VISION_TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

/**
 * On-demand Gemini Vision digital scale LCD reader via Firebase AI Logic (`Firebase.ai`).
 * Only invoked when the user explicitly taps "Cek AI" (e.g., blurry, glared, or distant 7-segment LCD).
 *
 * Uses `gemini-4-hydrogen` (ThinkingLevel.LOW) with automatic failover to `gemini-3.5-flash-lite`
 * (ThinkingLevel.MINIMAL) on transient timeouts/429/503, streaming structured JSON output.
 */
class ScaleLcdVisionReader {

    private val responseSchema = Schema.obj(
        properties = mapOf(
            "detected" to Schema.boolean(description = "True if a digital weighing scale numeric display is readable in the image."),
            "weightKg" to Schema.double(description = "Numeric weight shown on the digital scale LCD in kilograms (e.g. 52.65 or 53.60). Use 0.0 if unreadable."),
            "rawDisplayText" to Schema.string(description = "Exact numeric text visible on the scale LCD display (e.g. '52.65'). Empty string if unreadable."),
            "unit" to Schema.string(description = "Unit displayed next to the number, usually 'kg' or 'g'."),
            "confidence" to Schema.enumeration(
                values = listOf("HIGH", "MEDIUM", "LOW"),
                description = "Reading confidence level."
            )
        )
    )

    private val systemPrompt = content {
        text(
            "Anda adalah pembaca layar timbangan digital gudang yang sangat presisi. " +
                "Tugas Anda HANYA membaca angka berat pada layar indikator digital (LCD/LED 7-segmen) timbangan. " +
                "ABAIKAN semua angka lain di luar layar timbangan seperti tulisan pada kardus (NW, GW, CBM, mm, Pcs), " +
                "nomor seri bodi timbangan (seperti ZM110), merek, atau watermark tanggal/jam kamera. " +
                "Perhatikan titik desimal 7-segmen dengan sangat teliti (misalnya 52.65 atau 53.60 kg)."
        )
    }

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = this@ScaleLcdVisionReader.responseSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || VISION_NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) {
                return false
            }
            return VISION_TRANSIENT_HTTP_REGEX.containsMatchIn(msg) ||
                VISION_TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(VISION_TAG, "Primary model timed out; falling back to flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            Log.w(VISION_TAG, "Primary model hit transient error; falling back to flash-lite", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun readScaleDisplay(
        bitmap: Bitmap,
        commodityName: String?,
        commodityPrior: CommodityWeightPrior?,
        profile: OcrLearningProfile,
        fewShotExemplars: List<GlobalOcrExemplar> = emptyList()
    ): Result<ScaleVisionReadResult> {
        val decodedExemplars = mutableListOf<Pair<GlobalOcrExemplar, Bitmap>>()
        return try {
            // Decode up to 3 compact Global Cloud LCD crop examples for multimodal few-shot accuracy
            for (ex in fewShotExemplars.take(3)) {
                val bytes = runCatching { Base64.decode(ex.lcdCropWebpBase64, Base64.DEFAULT) }.getOrNull()
                    ?: continue
                val exBmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
                    ?: continue
                decodedExemplars.add(ex to exBmp)
            }

            val contextHint = buildString {
                append("Baca angka berat pada layar timbangan digital di foto BARU ini.")
                if (!commodityName.isNullOrBlank()) {
                    append(" Komoditas yang sedang ditimbang: $commodityName.")
                }
                if (commodityPrior != null && commodityPrior.sampleCount >= 2) {
                    append(
                        " Sebagai referensi pola komoditas (bukan patokan mutlak), berat biasanya berkisar " +
                            "sekitar ${String.format(java.util.Locale.US, "%.1f", commodityPrior.p10Kg)}–" +
                            "${String.format(java.util.Locale.US, "%.1f", commodityPrior.p90Kg)} kg."
                    )
                }
                if (profile.totalLearnedSamples >= 2) {
                    append(
                        " Indikator biasanya memakai ${profile.dominantDecimalPlaces} angka di belakang koma " +
                            "dengan kelipatan ${profile.dominantStepIncrement} kg."
                    )
                }
                append(" Pastikan membaca angka aktual yang tampak pada layar LCD, bukan teks pada kardus.")
            }

            val prompt = content {
                if (decodedExemplars.isNotEmpty()) {
                    text(
                        "Berikut ${decodedExemplars.size} contoh nyata tampilan layar timbangan digital dari " +
                            "database pembelajaran Cloud Global beserta hasil baca yang sudah terverifikasi:"
                    )
                    decodedExemplars.forEachIndexed { idx, (ex, exBmp) ->
                        image(exBmp)
                        text(
                            "Contoh #${idx + 1}: tampilan layar ini terbaca ${ex.formattedWeight} kg" +
                                (if (ex.rawOcrText.isNotBlank()) " (OCR mentah: '${ex.rawOcrText}')" else "") +
                                (if (ex.commodityName.isNotBlank()) " untuk ${ex.commodityName}" else "") + "."
                        )
                    }
                    text("Sekarang perhatikan foto BARU di bawah ini dan baca angka beratnya dengan pola layar serupa:")
                }
                image(bitmap)
                text(contextHint)
            }

            val rawJson = runWithFallback { model ->
                val sb = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        sb.append(delta)
                    }
                }
                sb.toString()
            }

            if (rawJson.isBlank()) {
                return Result.failure(IllegalStateException("Gemini Vision tidak mengembalikan respons."))
            }

            val json = JSONObject(rawJson)
            val detected = json.optBoolean("detected", false)
            val weight = json.optDouble("weightKg", Double.NaN)
            val rawText = json.optString("rawDisplayText", "").trim()
            val unit = json.optString("unit", "kg").trim().ifBlank { "kg" }
            val confidence = json.optString("confidence", "MEDIUM").trim().uppercase()

            if (!detected || !weight.isFinite() || weight < 0.0 || weight > 10_000.0) {
                return Result.failure(IllegalStateException("Angka pada layar timbangan tidak terbaca jelas di foto."))
            }

            Result.success(
                ScaleVisionReadResult(
                    weightKg = weight,
                    rawDisplayText = rawText.ifBlank { String.format(java.util.Locale.US, "%.2f", weight) },
                    confidence = confidence,
                    unit = unit
                )
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(VISION_TAG, "Vision verification timed out", e)
            Result.failure(IllegalStateException("Waktu verifikasi AI habis. Periksa koneksi internet dan coba lagi."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(VISION_TAG, "Vision verification failed", e)
            Result.failure(IllegalStateException(e.localizedMessage ?: "Verifikasi Gemini Vision gagal."))
        } finally {
            decodedExemplars.forEach { (_, exBmp) ->
                if (!exBmp.isRecycled) exBmp.recycle()
            }
        }
    }
}
