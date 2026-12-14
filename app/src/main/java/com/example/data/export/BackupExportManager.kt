package com.example.data.export

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.domain.ApprovedTicket
import com.example.domain.Commodity
import com.example.domain.NotaMode
import com.example.domain.WeighingCalculator
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RestoredBackupData(
    val commodities: List<Commodity>,
    val approvedTickets: List<ApprovedTicket>
)

/**
 * Handles SAF JSON Backup/Restore, CSV/Excel export (zero storage permissions),
 * and WhatsApp final receipt sharing (Text & high-contrast PNG Image via FileProvider) — NO prices/rupiah.
 */
object BackupExportManager {

    private val displayFmt = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.forLanguageTag("id-ID"))
    private val csvFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun buildBackupJson(commodities: List<Commodity>, tickets: List<ApprovedTicket>): String {
        val root = JSONObject()
        root.put("app", "Timbang Gudang")
        root.put("version", 1)
        root.put("exportedAtMillis", System.currentTimeMillis())

        val commArray = JSONArray()
        commodities.forEach { c ->
            commArray.put(
                JSONObject().apply {
                    put("id", c.id)
                    put("name", c.name)
                    put("sackThresholdKg", c.sackThresholdKg)
                    put("autoSackTareKg", c.autoSackTareKg)
                    put("sortOrder", c.sortOrder)
                }
            )
        }
        root.put("commodities", commArray)

        val ticketArray = JSONArray()
        tickets.forEach { t ->
            ticketArray.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("adminUid", t.adminUid)
                    put("depositorName", t.depositorName)
                    put("commodityId", t.commodityId)
                    put("commodityName", t.commodityName)
                    put("sackThresholdKg", t.sackThresholdKg)
                    put("mode", t.mode.name)
                    put("weights", JSONArray(t.weights))
                    put("totalBrutoKg", t.totalBrutoKg)
                    put("totalSacks", t.totalSacks)
                    put("sackTareKg", t.sackTareKg)
                    put("moistureDeductionKg", t.moistureDeductionKg)
                    put("impurityDeductionKg", t.impurityDeductionKg)
                    put("nettoKg", t.nettoKg)
                    put("adminNote", t.adminNote)
                    put("weigherName", t.weigherName)
                    put("approvedAtMillis", t.approvedAtMillis)
                    put("sheetsSynced", t.sheetsSynced)
                }
            )
        }
        root.put("approvedTickets", ticketArray)
        return root.toString(2)
    }

    fun parseBackupJson(jsonText: String, targetAdminUid: String): Result<RestoredBackupData> {
        return try {
            val root = JSONObject(jsonText)
            val commList = mutableListOf<Commodity>()
            val commArr = root.optJSONArray("commodities") ?: JSONArray()
            for (i in 0 until commArr.length()) {
                val o = commArr.getJSONObject(i)
                commList.add(
                    Commodity(
                        id = o.optString("id", "item_$i"),
                        name = o.optString("name", "Barang"),
                        sackThresholdKg = o.optDouble("sackThresholdKg", 80.0),
                        autoSackTareKg = o.optDouble("autoSackTareKg", 1.0),
                        sortOrder = o.optInt("sortOrder", i)
                    )
                )
            }

            val tickets = mutableListOf<ApprovedTicket>()
            val tArr = root.optJSONArray("approvedTickets") ?: JSONArray()
            for (i in 0 until tArr.length()) {
                val o = tArr.getJSONObject(i)
                val wArr = o.optJSONArray("weights") ?: JSONArray()
                val weights = mutableListOf<Double>()
                for (j in 0 until wArr.length()) {
                    weights.add(wArr.optDouble(j, 0.0))
                }
                tickets.add(
                    ApprovedTicket(
                        id = o.optString("id", "restored_$i"),
                        adminUid = targetAdminUid,
                        depositorName = o.optString("depositorName", "-"),
                        commodityId = o.optString("commodityId", ""),
                        commodityName = o.optString("commodityName", "-"),
                        sackThresholdKg = o.optDouble("sackThresholdKg", 80.0),
                        mode = NotaMode.fromRaw(o.optString("mode")),
                        weights = weights,
                        totalBrutoKg = o.optDouble("totalBrutoKg", 0.0),
                        totalSacks = o.optInt("totalSacks", 0),
                        sackTareKg = o.optDouble("sackTareKg", 0.0),
                        moistureDeductionKg = o.optDouble("moistureDeductionKg", 0.0),
                        impurityDeductionKg = o.optDouble("impurityDeductionKg", 0.0),
                        nettoKg = o.optDouble("nettoKg", 0.0),
                        adminNote = o.optString("adminNote", ""),
                        weigherName = o.optString("weigherName", "Admin"),
                        approvedAtMillis = o.optLong("approvedAtMillis", System.currentTimeMillis()),
                        sheetsSynced = o.optBoolean("sheetsSynced", false)
                    )
                )
            }
            Result.success(RestoredBackupData(commList, tickets))
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Format file JSON backup tidak valid: ${e.localizedMessage}"))
        }
    }

    fun buildApprovedCsv(tickets: List<ApprovedTicket>): String {
        val sb = StringBuilder()
        // UTF-8 BOM so Microsoft Excel opens Indonesian characters cleanly
        sb.append('\uFEFF')
        sb.appendLine("ID Nota,Tanggal,Nama / Penyetor,Jenis Barang,Mode,Jumlah Karung,Total Bruto (kg),Pot. Karung (kg),Pot. Kadar Air (kg),Pot. Kotoran (kg),Berat Bersih / Netto (kg),Penimbang,Catatan Admin,Rincian Kotak (kg)")
        for (t in tickets) {
            val cols = listOf(
                t.id,
                csvFmt.format(Date(t.approvedAtMillis)),
                t.depositorName,
                t.commodityName,
                t.mode.label,
                t.totalSacks.toString(),
                WeighingCalculator.formatKg(t.totalBrutoKg),
                WeighingCalculator.formatKg(t.sackTareKg),
                WeighingCalculator.formatKg(t.moistureDeductionKg),
                WeighingCalculator.formatKg(t.impurityDeductionKg),
                WeighingCalculator.formatKg(t.nettoKg),
                t.weigherName,
                t.adminNote,
                t.weights.joinToString(" | ") { WeighingCalculator.formatKg(it) }
            )
            sb.appendLine(cols.joinToString(",") { escapeCsv(it) })
        }
        return sb.toString()
    }

    private fun escapeCsv(value: String): String {
        val needsQuote = value.contains(',') || value.contains('"') || value.contains('\n')
        val escaped = value.replace("\"", "\"\"")
        return if (needsQuote) "\"$escaped\"" else escaped
    }

    fun writeTextToSafUri(context: Context, uri: Uri, content: String): Result<Unit> {
        return try {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: return Result.failure(IllegalStateException("Tidak dapat membuka file tujuan."))
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun readTextFromSafUri(context: Context, uri: Uri): Result<String> {
        return try {
            val content = context.contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            } ?: return Result.failure(IllegalStateException("Tidak dapat membaca file backup."))
            Result.success(content)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Formats a clean, price-free warehouse weighing receipt text ready for WhatsApp. */
    fun formatReceiptText(ticket: ApprovedTicket, workspaceName: String = "TIMBANG GUDANG"): String {
        val sb = StringBuilder()
        sb.appendLine("==============================")
        sb.appendLine("*$workspaceName*")
        sb.appendLine("STRUK TIMBANGAN HASIL BUMI")
        sb.appendLine("==============================")
        sb.appendLine("Tanggal   : ${displayFmt.format(Date(ticket.approvedAtMillis))}")
        sb.appendLine("Penyetor  : ${ticket.depositorName}")
        sb.appendLine("Barang    : ${ticket.commodityName}")
        sb.appendLine("Mode      : ${ticket.mode.label}")
        sb.appendLine("Penimbang : ${ticket.weigherName}")
        sb.appendLine("------------------------------")
        sb.appendLine("Rincian Timbangan (${ticket.weights.size} kotak):")
        ticket.weights.chunked(5).forEachIndexed { rowIdx, row ->
            val startNo = rowIdx * 5 + 1
            val items = row.mapIndexed { idx, w ->
                val mark = if (w > ticket.sackThresholdKg) "*" else ""
                "${startNo + idx}) ${WeighingCalculator.formatKg(w)}$mark"
            }.joinToString("  ")
            sb.appendLine(items)
        }
        sb.appendLine("(* = >${WeighingCalculator.formatKg(ticket.sackThresholdKg)} kg dihitung 2 karung)")
        sb.appendLine("------------------------------")
        sb.appendLine("Total Karung   : ${ticket.totalSacks} karung")
        sb.appendLine("Total Bruto    : ${WeighingCalculator.formatKg(ticket.totalBrutoKg)} kg")
        sb.appendLine("Pot. Karung    : -${WeighingCalculator.formatKg(ticket.sackTareKg)} kg")
        if (ticket.moistureDeductionKg > 0.0) {
            sb.appendLine("Pot. Kadar Air : -${WeighingCalculator.formatKg(ticket.moistureDeductionKg)} kg")
        }
        if (ticket.impurityDeductionKg > 0.0) {
            sb.appendLine("Pot. Kotoran   : -${WeighingCalculator.formatKg(ticket.impurityDeductionKg)} kg")
        }
        sb.appendLine("==============================")
        sb.appendLine("*BERAT BERSIH (NETTO): ${WeighingCalculator.formatKg(ticket.nettoKg)} kg*")
        sb.appendLine("==============================")
        if (ticket.adminNote.isNotBlank()) {
            sb.appendLine("Catatan: ${ticket.adminNote}")
        }
        return sb.toString()
    }

    fun shareReceiptText(context: Context, ticket: ApprovedTicket, workspaceName: String) {
        val text = formatReceiptText(ticket, workspaceName)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Struk Timbang - ${ticket.depositorName}")
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Bagikan Struk Timbangan"))
    }

    /** Generates a high-contrast industrial receipt PNG image and shares via FileProvider (WhatsApp compatible). */
    fun shareReceiptImage(context: Context, ticket: ApprovedTicket, workspaceName: String): Result<Unit> {
        return try {
            val rowsOfWeights = ticket.weights.chunked(5)
            val width = 900
            val dynamicHeight = 680 + (rowsOfWeights.size * 42) + (if (ticket.adminNote.isNotBlank()) 80 else 0)
            val bitmap = Bitmap.createBitmap(width, dynamicHeight.coerceAtLeast(780), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            // Deep dark slate background
            canvas.drawColor(Color.parseColor("#0D1117"))

            val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#10B981")
                textSize = 42f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#9FB0C6")
                textSize = 24f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#F3F6FA")
                textSize = 26f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            }
            val amberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FBBF24")
                textSize = 26f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            val coralPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FB7185")
                textSize = 26f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            val nettoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#34D399")
                textSize = 44f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            val linePaint = Paint().apply {
                color = Color.parseColor("#313E50")
                strokeWidth = 3f
            }

            var y = 72f
            val pad = 48f
            canvas.drawText(workspaceName.uppercase(Locale.US), pad, y, headerPaint)
            y += 38f
            canvas.drawText("STRUK TIMBANGAN HASIL BUMI • TANPA HARGA", pad, y, subPaint)
            y += 28f
            canvas.drawLine(pad, y, width - pad, y, linePaint)
            y += 44f

            canvas.drawText("Tanggal   : ${displayFmt.format(Date(ticket.approvedAtMillis))}", pad, y, labelPaint); y += 38f
            canvas.drawText("Penyetor  : ${ticket.depositorName}", pad, y, labelPaint); y += 38f
            canvas.drawText("Barang    : ${ticket.commodityName} (${ticket.mode.label})", pad, y, amberPaint); y += 38f
            canvas.drawText("Penimbang : ${ticket.weigherName}", pad, y, labelPaint); y += 26f
            canvas.drawLine(pad, y, width - pad, y, linePaint); y += 40f

            canvas.drawText("Rincian (${ticket.weights.size} kotak • Batas 2 Krg > ${WeighingCalculator.formatKg(ticket.sackThresholdKg)} kg):", pad, y, subPaint)
            y += 38f
            rowsOfWeights.forEachIndexed { rIdx, chunk ->
                val startNo = rIdx * 5 + 1
                val line = chunk.mapIndexed { idx, w ->
                    val mark = if (w > ticket.sackThresholdKg) "*" else ""
                    String.format(Locale.US, "%02d:%5s%s", startNo + idx, WeighingCalculator.formatKg(w), mark)
                }.joinToString("  ")
                canvas.drawText(line, pad, y, labelPaint)
                y += 40f
            }

            y += 10f
            canvas.drawLine(pad, y, width - pad, y, linePaint)
            y += 44f

            canvas.drawText("Total Karung   : ${ticket.totalSacks} karung", pad, y, amberPaint); y += 40f
            canvas.drawText("Total Bruto    : ${WeighingCalculator.formatKg(ticket.totalBrutoKg)} kg", pad, y, labelPaint); y += 40f
            canvas.drawText("Pot. Karung    : -${WeighingCalculator.formatKg(ticket.sackTareKg)} kg", pad, y, coralPaint); y += 38f
            canvas.drawText("Pot. Kadar Air : -${WeighingCalculator.formatKg(ticket.moistureDeductionKg)} kg", pad, y, coralPaint); y += 38f
            canvas.drawText("Pot. Kotoran   : -${WeighingCalculator.formatKg(ticket.impurityDeductionKg)} kg", pad, y, coralPaint); y += 28f

            canvas.drawLine(pad, y, width - pad, y, linePaint)
            y += 58f
            canvas.drawText("NETTO: ${WeighingCalculator.formatKg(ticket.nettoKg)} kg", pad, y, nettoPaint)
            if (ticket.adminNote.isNotBlank()) {
                y += 46f
                canvas.drawText("Catatan: ${ticket.adminNote.take(65)}", pad, y, subPaint)
            }

            val dir = File(context.cacheDir, "receipts").apply { mkdirs() }
            val file = File(dir, "struk_${ticket.id}.png")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
            }
            bitmap.recycle()

            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, "Struk Timbangan: ${ticket.depositorName} (${ticket.commodityName}) — Netto ${WeighingCalculator.formatKg(ticket.nettoKg)} kg")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Bagikan Gambar Struk"))
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
