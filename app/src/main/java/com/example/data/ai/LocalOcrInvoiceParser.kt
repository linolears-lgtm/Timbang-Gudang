package com.example.data.ai

import android.graphics.Bitmap
import com.example.domain.OrderChecklistItem
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max

/**
 * Pure geometry representation of an OCR line so table parsing is 100% deterministic
 * and unit-testable on the JVM without Android framework mocks.
 */
data class OcrLineBox(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val centerY: Float get() = (top + bottom) / 2f
    val height: Int get() = max(1, bottom - top)
}

/**
 * On-device ML Kit OCR fallback parser for Indonesian warehouse/sales invoices.
 * Extracts strictly price-free picking items (invoiceNumber, recipientName, item name + qty),
 * discarding all Harga, Jumlah Rupiah, Paid, Balance, Terbilang, and Bank Account details.
 */
object LocalOcrInvoiceParser {

    private val UNITS_PATTERN =
        "(?:btg|batang|dz|lusin|lsn|bh|buah|pcs|pc|unit|kg|kilo|gr|gram|g|krg|karung|sak|zak|" +
            "dus|dos|box|kotak|pak|pack|roll|rol|mtr|meter|m|cm|lbr|lembar|set|pasang|psg|" +
            "btl|botol|kaleng|klg|ltr|liter|gln|galon|ikat|ikt|ball|bal|koli|colly|rim|bks|bungkus|ls)"

    private val QTY_WITH_UNIT_REGEX =
        Regex("(?i)\\b(\\d+(?:[.,]\\d+)?)\\s*($UNITS_PATTERN)\\b")

    private val PURE_QTY_UNIT_CELL_REGEX =
        Regex("(?i)^\\d+(?:[.,]\\d+)?\\s*$UNITS_PATTERN\\.?$")

    private val SERIAL_NUM_REGEX = Regex("^\\d{1,3}[.)]?$")

    private val PRICE_TOKEN_REGEX = Regex(
        "(?i)(?:^rp\\.?\\s*[\\d.,]+$)|(?:^\\d{1,3}(?:,\\d{3})+(?:\\.\\d{2})?$)|(?:^\\d{1,3}(?:\\.\\d{3})+(?:,\\d{2})?$)"
    )

    private val INVOICE_NO_REGEX = Regex(
        "(?i)(?:no\\.?\\s*(?:nota|faktur|inv|invoice)?\\s*[:.#]?\\s*|invoice\\s*[:.#]?\\s*)([A-Z]{2,}[A-Z0-9\\-/]{2,}|[A-Z0-9\\-/]{5,})"
    )

    private val STANDALONE_INV_REGEX = Regex("\\b(INV[A-Z0-9\\-/]{3,}|FAK[A-Z0-9\\-/]{3,}|SJ[A-Z0-9\\-/]{3,})\\b", RegexOption.IGNORE_CASE)

    private val FOOTER_STOP_KEYWORDS = listOf(
        "jumlah",
        "total",
        "subtotal",
        "sub total",
        "paid",
        "dibayar",
        "bayar",
        "balance",
        "previous balance",
        "outstanding",
        "sisa",
        "amount (in words)",
        "amount in words",
        "terbilang",
        "rekening",
        "atas nama",
        "transfer",
        "bank bri",
        "bank bca",
        "bank bni",
        "bank mandiri",
        "terima kasih"
    )

    private val HEADER_IGNORE_TOKENS = setOf(
        "penjualan", "pembelian", "faktur", "nota", "invoice", "surat jalan", "tgl", "tanggal", "waktu"
    )

    suspend fun recognizeAndParse(bitmap: Bitmap): Result<ExtractedInvoiceOrder> = withContext(Dispatchers.Default) {
        try {
            val visionText = recognizeText(bitmap)
            val boxes = mutableListOf<OcrLineBox>()
            for (block in visionText.textBlocks) {
                for (line in block.lines) {
                    val rect = line.boundingBox ?: continue
                    val clean = line.text.trim()
                    if (clean.isNotEmpty()) {
                        boxes.add(
                            OcrLineBox(
                                text = clean,
                                left = rect.left,
                                top = rect.top,
                                right = rect.right,
                                bottom = rect.bottom
                            )
                        )
                    }
                }
            }
            val parsed = parseBoxes(boxes)
            if (parsed.items.isEmpty() && parsed.invoiceNumber.isBlank() && parsed.recipientName.isBlank()) {
                Result.failure(IllegalStateException("Teks daftar barang tidak terbaca jelas pada gambar nota."))
            } else {
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun recognizeText(bitmap: Bitmap): Text = suspendCancellableCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                recognizer.close()
                if (cont.isActive) cont.resume(result)
            }
            .addOnFailureListener { err ->
                recognizer.close()
                if (cont.isActive) cont.resumeWithException(err)
            }
        cont.invokeOnCancellation {
            runCatching { recognizer.close() }
        }
    }

    /**
     * Pure Kotlin tabular invoice parser: groups OCR boxes by visual row, detects price columns
     * geometrically so Harga & Jumlah are cut off, and extracts price-free picking items.
     */
    fun parseBoxes(boxes: List<OcrLineBox>): ExtractedInvoiceOrder {
        if (boxes.isEmpty()) {
            return ExtractedInvoiceOrder(
                invoiceNumber = "",
                recipientName = "",
                items = emptyList(),
                source = ExtractionSource.LOCAL_OCR
            )
        }

        val rows = groupIntoVisualRows(boxes)
        val invoiceNumber = extractInvoiceNumber(rows)
        val recipientName = extractRecipientName(rows)

        // Locate table header row (e.g., "No | Barang | Banyaknya | Harga | Jumlah")
        var headerRowIdx = -1
        var priceColumnLeftX: Int? = null
        var qtyColumnLeftX: Int? = null

        for (i in rows.indices) {
            val row = rows[i]
            val lowerTexts = row.map { it.text.lowercase() }
            val hasBarang = lowerTexts.any {
                it.contains("barang") || it.contains("uraian") || it.contains("deskripsi") ||
                    it == "item" || it.contains("nama item") || it.contains("produk")
            }
            val hasQtyOrPrice = lowerTexts.any {
                it.contains("banyak") || it.contains("qty") || it.contains("jumlah") ||
                    it.contains("harga") || it.contains("satuan")
            }
            if (hasBarang && hasQtyOrPrice) {
                headerRowIdx = i
                // Find the leftmost X of "Harga" (or rightmost "Jumlah" / "Total" column)
                val hargaBox = row.firstOrNull {
                    val l = it.text.lowercase()
                    l.contains("harga") || l.contains("price") || l.contains("nilai")
                }
                val jumlahBox = row.lastOrNull {
                    val l = it.text.lowercase()
                    l.contains("jumlah") || l.contains("total") || l.contains("subtotal")
                }
                priceColumnLeftX = hargaBox?.left ?: jumlahBox?.left

                val qtyBox = row.firstOrNull {
                    val l = it.text.lowercase()
                    l.contains("banyak") || l.contains("qty") || l.contains("jml") || l.contains("kuantitas")
                }
                qtyColumnLeftX = qtyBox?.left
                break
            }
        }

        val items = mutableListOf<OrderChecklistItem>()
        val startRow = if (headerRowIdx >= 0) headerRowIdx + 1 else 0

        for (i in startRow until rows.size) {
            val row = rows[i]
            if (row.isEmpty()) continue

            val fullRowLower = row.joinToString(" ") { it.text }.lowercase()

            // Stop once we enter totals / payment / bank footer section
            if (isFooterRow(row, fullRowLower, priceColumnLeftX)) {
                if (items.isNotEmpty() || headerRowIdx >= 0) break
                continue
            }

            // Cut off everything in or to the right of the Harga / Jumlah price columns
            val nonPriceBoxes = if (priceColumnLeftX != null) {
                val cutoff = priceColumnLeftX - 24
                row.filter { it.left < cutoff && !isPriceLikeText(it.text) }
            } else {
                row.filter { !isPriceLikeText(it.text) }
            }

            if (nonPriceBoxes.isEmpty()) continue

            val parsedItem = parseItemRow(
                boxes = nonPriceBoxes,
                qtyColumnLeftX = qtyColumnLeftX,
                insideDetectedTable = headerRowIdx >= 0,
                index = items.size + 1
            )
            if (parsedItem != null) {
                items.add(parsedItem)
                if (items.size >= 60) break
            }
        }

        return ExtractedInvoiceOrder(
            invoiceNumber = invoiceNumber.take(60),
            recipientName = recipientName.take(120),
            items = items,
            source = ExtractionSource.LOCAL_OCR
        )
    }

    private fun groupIntoVisualRows(boxes: List<OcrLineBox>): List<List<OcrLineBox>> {
        val sorted = boxes.sortedWith(compareBy<OcrLineBox> { it.top }.thenBy { it.left })
        val avgHeight = boxes.map { it.height }.average().toFloat().coerceAtLeast(14f)
        val yTolerance = max(12f, avgHeight * 0.65f)

        val rows = mutableListOf<MutableList<OcrLineBox>>()
        val rowCenters = mutableListOf<Float>()

        for (box in sorted) {
            var placed = false
            for (r in rows.indices) {
                if (abs(box.centerY - rowCenters[r]) <= yTolerance) {
                    rows[r].add(box)
                    rowCenters[r] = rows[r].map { it.centerY }.average().toFloat()
                    placed = true
                    break
                }
            }
            if (!placed) {
                rows.add(mutableListOf(box))
                rowCenters.add(box.centerY)
            }
        }

        return rows.map { row -> row.sortedBy { it.left } }
    }

    private fun extractInvoiceNumber(rows: List<List<OcrLineBox>>): String {
        for (row in rows.take(12)) {
            for (box in row) {
                val standalone = STANDALONE_INV_REGEX.find(box.text)
                if (standalone != null) {
                    return standalone.groupValues[1].trim()
                }
                val match = INVOICE_NO_REGEX.find(box.text)
                if (match != null) {
                    val candidate = match.groupValues[1].trim()
                    // Avoid mistaking Indonesian phone numbers (08...) for invoice numbers
                    if (!candidate.startsWith("08") && candidate.any { it.isDigit() }) {
                        return candidate
                    }
                }
            }
            val joined = row.joinToString(" ") { it.text }
            val rowMatch = INVOICE_NO_REGEX.find(joined)
            if (rowMatch != null) {
                val candidate = rowMatch.groupValues[1].trim()
                if (!candidate.startsWith("08") && candidate.any { it.isDigit() }) {
                    return candidate
                }
            }
        }
        return ""
    }

    private fun extractRecipientName(rows: List<List<OcrLineBox>>): String {
        for (i in rows.indices.take(14)) {
            val row = rows[i]
            val kepadaBox = row.firstOrNull { box ->
                val l = box.text.lowercase()
                l.startsWith("kepada") || l.startsWith("tujuan") || l.startsWith("pembeli") || l.startsWith("customer")
            } ?: continue

            // Check inline value after "Kepada:"
            val afterColon = kepadaBox.text.substringAfter(':', "").trim()
            if (afterColon.length >= 2 && afterColon.lowercase() !in HEADER_IGNORE_TOKENS) {
                return sanitizeRecipient(afterColon)
            }

            // Check box immediately to the right on the same row (still on left half)
            val rightOnSameRow = row.firstOrNull {
                it.left > kepadaBox.right &&
                    it.left < kepadaBox.left + 420 &&
                    it.text.lowercase() !in HEADER_IGNORE_TOKENS &&
                    !it.text.lowercase().startsWith("no.") &&
                    !it.text.lowercase().startsWith("tgl")
            }
            if (rightOnSameRow != null && rightOnSameRow.text.length >= 2) {
                return sanitizeRecipient(rightOnSameRow.text)
            }

            // Otherwise check the very next row aligned near kepadaBox.left
            val nextRow = rows.getOrNull(i + 1) ?: continue
            val below = nextRow.firstOrNull {
                abs(it.left - kepadaBox.left) <= 120 &&
                    !it.text.lowercase().startsWith("no.") &&
                    !it.text.lowercase().startsWith("tgl") &&
                    !it.text.lowercase().contains("barang")
            }
            if (below != null && below.text.length >= 2) {
                return sanitizeRecipient(below.text)
            }
        }
        return ""
    }

    private fun sanitizeRecipient(raw: String): String {
        return raw.replace(Regex("(?i)^(kepada|tujuan|pembeli|yth\\.?)[\\s:]*"), "").trim()
    }

    private fun isFooterRow(
        row: List<OcrLineBox>,
        fullRowLower: String,
        priceColumnLeftX: Int?
    ): Boolean {
        val leftBoxesText = if (priceColumnLeftX != null) {
            row.filter { it.left < priceColumnLeftX - 10 }.joinToString(" ") { it.text }.lowercase()
        } else {
            fullRowLower
        }

        if (FOOTER_STOP_KEYWORDS.any { kw ->
                leftBoxesText == kw ||
                    leftBoxesText.startsWith("$kw ") ||
                    leftBoxesText.startsWith("$kw:") ||
                    fullRowLower.contains("amount (in words)") ||
                    fullRowLower.contains("amount in words") ||
                    fullRowLower.contains("rekening") ||
                    fullRowLower.contains("outstanding") ||
                    fullRowLower.contains("previous balance")
            }
        ) {
            return true
        }

        // Purely right-aligned currency total line (no left item text, only price numbers)
        val hasOnlyPrices = row.all { isPriceLikeText(it.text) || it.text.equals("rp", ignoreCase = true) }
        return hasOnlyPrices && row.isNotEmpty()
    }

    private fun parseItemRow(
        boxes: List<OcrLineBox>,
        qtyColumnLeftX: Int?,
        insideDetectedTable: Boolean,
        index: Int
    ): OrderChecklistItem? {
        val mutable = boxes.toMutableList()

        // Strip leading serial number column ("1", "2", "1.")
        val hadLeadingSerial = if (mutable.size >= 2 && SERIAL_NUM_REGEX.matches(mutable.first().text.trim())) {
            mutable.removeAt(0)
            true
        } else {
            false
        }

        if (mutable.isEmpty()) return null

        var detectedQty = ""
        val nameParts = mutableListOf<String>()

        for (box in mutable) {
            val t = box.text.trim()
            if (t.isEmpty() || isPriceLikeText(t)) continue

            val isInQtyColumn = qtyColumnLeftX != null && box.left >= qtyColumnLeftX - 45
            if (detectedQty.isEmpty() && (PURE_QTY_UNIT_CELL_REGEX.matches(t) || (isInQtyColumn && t.any { it.isDigit() }))) {
                detectedQty = normalizeQuantity(t)
                continue
            }
            nameParts.add(t)
        }

        var rawName = nameParts.joinToString(" ").trim()

        // Strip leading inline serial number if OCR merged "1 Hollow Plafon..." into one box
        val inlineSerialMatch = Regex("^(\\d{1,2})[.)]?\\s+(.+)$").find(rawName)
        val hadInlineSerial = if (!hadLeadingSerial && inlineSerialMatch != null) {
            rawName = inlineSerialMatch.groupValues[2].trim()
            true
        } else {
            false
        }

        // If quantity was merged into the end of the item line (e.g. "Hollow Plafon 3x3x0.3 60.00 btg")
        if (detectedQty.isEmpty()) {
            val qtyMatches = QTY_WITH_UNIT_REGEX.findAll(rawName).toList()
            val lastMatch = qtyMatches.lastOrNull()
            if (lastMatch != null) {
                detectedQty = normalizeQuantity(lastMatch.value)
                rawName = rawName.removeRange(lastMatch.range).trim()
            }
        }

        // Remove any residual currency / price fragments from item name
        rawName = rawName
            .replace(Regex("(?i)\\brp\\.?\\s*[\\d.,]+"), "")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '-', ':', '|', '.')

        // Guard against noise rows outside a detected table
        if (!insideDetectedTable && !hadLeadingSerial && !hadInlineSerial && detectedQty.isEmpty()) {
            return null
        }

        if (rawName.length < 2 || isPriceLikeText(rawName)) {
            return null
        }

        val lowerName = rawName.lowercase()
        if (FOOTER_STOP_KEYWORDS.any { lowerName == it || lowerName.startsWith("$it ") }) {
            return null
        }

        return OrderChecklistItem(
            id = "ocr_${index}_${UUID.randomUUID().toString().take(4)}",
            name = rawName.take(120),
            quantity = detectedQty.ifBlank { "1" }.take(48),
            checked = false
        )
    }

    private fun isPriceLikeText(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase()
        if (lower.startsWith("rp") && lower.any { it.isDigit() }) return true
        return PRICE_TOKEN_REGEX.matches(trimmed)
    }

    private fun normalizeQuantity(raw: String): String {
        val compact = raw.trim().replace(Regex("\\s+"), " ")
        // Format "60.00btg" -> "60.00 btg" for crisp readability
        return compact.replace(Regex("(?i)^(\\d+(?:[.,]\\d+)?)($UNITS_PATTERN)\\.?$"), "$1 $2")
    }
}
