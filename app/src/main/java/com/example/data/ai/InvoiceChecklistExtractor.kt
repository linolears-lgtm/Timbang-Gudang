package com.example.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.example.domain.OrderChecklistItem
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

enum class ExtractionSource {
    CLOUD_AI,
    LOCAL_OCR
}

data class ExtractedInvoiceOrder(
    val invoiceNumber: String,
    val recipientName: String,
    val items: List<OrderChecklistItem>,
    val source: ExtractionSource = ExtractionSource.CLOUD_AI,
    val cloudFallbackReason: String? = null
)

data class PreparedSharedInvoice(
    val previewBitmap: Bitmap,
    val compressedBase64: String
)

private const val TAG = "InvoiceChecklistAI"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val MAX_BASE64_CHARS = 240_000

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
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
 * Extracts a strictly price-free warehouse picking checklist from a shared external invoice image.
 * Primary path: Firebase AI Logic (gemini-4-hydrogen LOW + gemini-3.5-flash-lite MINIMAL failover).
 * Offline/resilience fallback: On-device ML Kit Text Recognition (LocalOcrInvoiceParser) when
 * Cloud AI is unavailable (offline, timeout, or App Check attestation issue).
 */
class InvoiceChecklistExtractor {

    private val invoiceSchema = Schema.obj(
        properties = mapOf(
            "invoiceNumber" to Schema.string(description = "Invoice or receipt number (e.g., INV3766595). Empty string if absent."),
            "recipientName" to Schema.string(description = "Recipient or destination name (Kepada / Pembeli). Empty string if absent."),
            "items" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "name" to Schema.string(description = "Item or commodity name only, strictly without any prices or rupiah values."),
                        "quantity" to Schema.string(description = "Quantity and unit exactly as printed (e.g., '60.00 btg', '2.00 dz', '5 karung').")
                    )
                ),
                description = "List of physical items and their quantities for warehouse preparation. Never include prices, totals, balances, or bank details."
            )
        )
    )

    private val systemPrompt = content {
        text(
            "Anda adalah asisten gudang. Tugas Anda membaca gambar nota/faktur penjualan dan " +
                "mengekstrak HANYA nomor nota, nama tujuan/penerima (Kepada), serta daftar nama barang " +
                "dan banyaknya (jumlah + satuan) untuk persiapan muat gudang. " +
                "JANGAN PERNAH menyertakan harga satuan, subtotal rupiah, total pembayaran, saldo/balance, " +
                "terbilang, atau nomor rekening bank."
        )
    }

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = invoiceSchema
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

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun extractChecklist(bitmap: Bitmap): Result<ExtractedInvoiceOrder> {
        val cloudError: Exception = try {
            val prompt = content {
                image(bitmap)
                text(
                    "Ekstrak nomor nota, tujuan (Kepada), dan seluruh daftar barang beserta " +
                        "banyaknya (jumlah + satuan) dari gambar nota ini. Abaikan semua kolom Harga, " +
                        "Jumlah Rupiah, Paid, Balance, dan Rekening."
                )
            }
            val rawJson = runWithFallback { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString()
            }
            if (rawJson.isBlank()) {
                IllegalStateException("AI tidak mengembalikan data daftar barang.")
            } else {
                val obj = JSONObject(rawJson)
                val invoiceNumber = obj.optString("invoiceNumber", "").trim().take(60)
                val recipientName = obj.optString("recipientName", "").trim().take(120)
                val itemsArr = obj.optJSONArray("items")
                val parsedItems = mutableListOf<OrderChecklistItem>()
                if (itemsArr != null) {
                    for (i in 0 until minOf(itemsArr.length(), 60)) {
                        val itemObj = itemsArr.optJSONObject(i) ?: continue
                        val name = itemObj.optString("name", "").trim().take(120)
                        val qty = itemObj.optString("quantity", "").trim().take(48)
                        if (name.isNotBlank()) {
                            parsedItems.add(
                                OrderChecklistItem(
                                    id = "it_${i + 1}_${UUID.randomUUID().toString().take(4)}",
                                    name = name,
                                    quantity = qty.ifBlank { "1" },
                                    checked = false
                                )
                            )
                        }
                    }
                }
                return Result.success(
                    ExtractedInvoiceOrder(
                        invoiceNumber = invoiceNumber,
                        recipientName = recipientName,
                        items = parsedItems,
                        source = ExtractionSource.CLOUD_AI
                    )
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Invoice extraction timed out after fallback attempt; trying local OCR", e)
            IllegalStateException("Waktu pembacaan Cloud AI habis.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to extract invoice checklist via Firebase AI Logic; trying local OCR", e)
            e
        }

        // Automatic On-Device ML Kit OCR fallback (works 100% offline without App Check token)
        val cloudReason = cloudError.localizedMessage?.take(140) ?: "Cloud AI tidak tersedia"
        val localRes = LocalOcrInvoiceParser.recognizeAndParse(bitmap)
        return localRes.fold(
            onSuccess = { localOrder ->
                Result.success(
                    localOrder.copy(
                        source = ExtractionSource.LOCAL_OCR,
                        cloudFallbackReason = cloudReason
                    )
                )
            },
            onFailure = { ocrErr ->
                Log.e(TAG, "Local OCR fallback also failed", ocrErr)
                Result.failure(
                    IllegalStateException(
                        "Cloud AI gagal ($cloudReason) & OCR lokal tidak menemukan daftar barang."
                    )
                )
            }
        )
    }

    suspend fun extractChecklistOfflineOnly(bitmap: Bitmap): Result<ExtractedInvoiceOrder> {
        return LocalOcrInvoiceParser.recognizeAndParse(bitmap).map { order ->
            order.copy(source = ExtractionSource.LOCAL_OCR, cloudFallbackReason = null)
        }
    }

    companion object {
        /**
         * Safely reads a shared image URI via ContentResolver (zero broad storage permissions),
         * downscales for low-RAM safety, and produces a compact JPEG Base64 string (<= 240 KB).
         */
        suspend fun prepareImageFromUri(context: Context, uri: Uri): Result<PreparedSharedInvoice> =
            withContext(Dispatchers.IO) {
                try {
                    val resolver = context.contentResolver
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    resolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, bounds)
                    }
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                        return@withContext Result.failure(IllegalArgumentException("Gambar nota tidak dapat dibaca."))
                    }

                    val maxDim = 1280
                    var sample = 1
                    while (bounds.outWidth / sample > maxDim * 2 || bounds.outHeight / sample > maxDim * 2) {
                        sample *= 2
                    }

                    val decodeOpts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    val decoded = resolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, decodeOpts)
                    } ?: return@withContext Result.failure(IllegalStateException("Gagal membuka gambar nota."))

                    val previewBitmap = scaleBitmapToMax(decoded, 1200)
                    if (previewBitmap !== decoded) decoded.recycle()

                    val base64 = compressToBoundedBase64(previewBitmap)
                    Result.success(
                        PreparedSharedInvoice(
                            previewBitmap = previewBitmap,
                            compressedBase64 = base64
                        )
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "prepareImageFromUri failed", e)
                    Result.failure(e)
                }
            }

        private fun scaleBitmapToMax(src: Bitmap, maxSide: Int): Bitmap {
            val w = src.width
            val h = src.height
            val longest = max(w, h)
            if (longest <= maxSide) return src
            val ratio = maxSide.toFloat() / longest.toFloat()
            val newW = (w * ratio).roundToInt().coerceAtLeast(1)
            val newH = (h * ratio).roundToInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(src, newW, newH, true)
        }

        private fun compressToBoundedBase64(bitmap: Bitmap): String {
            var working = scaleBitmapToMax(bitmap, 1024)
            var quality = 78
            var encoded = ""
            repeat(6) {
                val out = ByteArrayOutputStream()
                working.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                encoded = b64
                if (b64.length <= MAX_BASE64_CHARS) {
                    if (working !== bitmap) working.recycle()
                    return b64
                }
                if (quality > 45) {
                    quality -= 14
                } else {
                    val smaller = scaleBitmapToMax(working, (max(working.width, working.height) * 0.78f).roundToInt())
                    if (working !== bitmap && working !== smaller) working.recycle()
                    working = smaller
                    quality = 58
                }
            }
            if (working !== bitmap) working.recycle()
            return encoded.take(MAX_BASE64_CHARS)
        }

        fun decodeBase64Bitmap(base64: String): Bitmap? {
            if (base64.isBlank()) return null
            return try {
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (_: Exception) {
                null
            }
        }
    }
}
