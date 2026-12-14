package com.example.domain

import java.util.Locale
import kotlin.math.roundToLong

/**
 * Cleans and parses Book Keeper "Inventory Summary" CSV files:
 * Columns: "NAME","NO. OF UNITS","UOM","RATE/UNIT","VALUE","DEFAULT SALE PRICE"
 *
 * Rules:
 * 1. Discard top report header rows (store name, "Inventory Summary", date) and footer "TOTAL VALUE".
 * 2. Discard CSV group/category rows whose UOM column is blank ("").
 * 3. Strip HTML tags (<u>, </u>, <b>, </b>, etc.) and backticks (`) from item NAME.
 * 4. Parse comma thousand-separated numbers (e.g. "2,175.00" -> 2175.0, "42,229.80" -> 42229.8).
 * 5. Stock rules:
 *    - < 0 -> StockStatus.UNKNOWN ("?"), units = null (never shown as negative, never dropped)
 *    - = 0 -> StockStatus.ZERO, units = 0.0 (stored in DB, hidden by default filter)
 *    - > 0 -> StockStatus.POSITIVE, units = original positive value
 * 6. Auto-categorize every item into 1 of 8 smart categories using item NAME keywords.
 */
object BookKeeperCsvParser {

    private val htmlTagRegex = Regex("</?[a-zA-Z][^>]*>")
    private val multiSpaceRegex = Regex("\\s+")

    fun parseCsv(
        rawCsv: String,
        fileName: String = "Inventory Summary.csv",
        categoryOverrides: StockCategoryOverrides = StockCategoryOverrides()
    ): Result<ParsedCsvPreview> {
        val cleanedInput = rawCsv.removePrefix("\uFEFF")
        val rows = parseRfc4180Rows(cleanedInput)
        if (rows.isEmpty()) {
            return Result.failure(IllegalArgumentException("File CSV kosong."))
        }

        // Locate table header row ("NAME", "NO. OF UNITS", "UOM", ...)
        val headerRowIndex = rows.indexOfFirst { row ->
            val normalized = row.map { normalizeHeader(it) }
            normalized.contains("NAME") && normalized.contains("UOM")
        }
        if (headerRowIndex < 0) {
            return Result.failure(
                IllegalArgumentException(
                    "Header kolom CSV Book Keeper tidak ditemukan (harus memuat kolom NAME dan UOM)."
                )
            )
        }

        val headers = rows[headerRowIndex].map { normalizeHeader(it) }
        val nameIdx = headers.indexOfFirst { it == "NAME" || it == "ITEM NAME" }
        val unitsIdx = headers.indexOfFirst {
            it == "NO. OF UNITS" || it == "NO OF UNITS" || it == "UNITS" || it == "QTY" || it == "STOCK"
        }
        val uomIdx = headers.indexOfFirst { it == "UOM" || it == "UNIT" }
        val rateIdx = headers.indexOfFirst {
            it == "RATE/UNIT" || it == "RATE / UNIT" || it == "PURCHASE PRICE" || it == "RATE"
        }
        val salePriceIdx = headers.indexOfFirst {
            it == "DEFAULT SALE PRICE" || it == "SALE PRICE" || it == "SELLING PRICE"
        }

        if (nameIdx < 0 || uomIdx < 0 || unitsIdx < 0) {
            return Result.failure(
                IllegalArgumentException("Format kolom CSV tidak lengkap (NAME, NO. OF UNITS, UOM wajib ada).")
            )
        }

        val items = mutableListOf<StockItem>()
        val usedIds = mutableMapOf<String, Int>()
        var skippedRows = headerRowIndex + 1
        var rememberedOverridesCount = 0

        for (i in (headerRowIndex + 1) until rows.size) {
            val row = rows[i]
            if (row.all { it.isBlank() }) {
                skippedRows++
                continue
            }

            val rawName = row.getOrNull(nameIdx).orEmpty()
            val cleanedName = cleanItemName(rawName)
            val upperName = cleanedName.uppercase(Locale.US)

            // Ignore footer rows such as TOTAL VALUE / GRAND TOTAL
            if (cleanedName.isBlank() ||
                upperName == "TOTAL VALUE" ||
                upperName.startsWith("TOTAL VALUE") ||
                upperName == "GRAND TOTAL" ||
                upperName == "TOTAL"
            ) {
                skippedRows++
                continue
            }

            // Ignore built-in CSV group/category rows where UOM is blank ("")
            val cleanedUom = cleanItemName(row.getOrNull(uomIdx).orEmpty())
            if (cleanedUom.isBlank()) {
                skippedRows++
                continue
            }

            val parsedUnits = parseNumber(row.getOrNull(unitsIdx)) ?: 0.0
            val (status, storedUnits) = when {
                parsedUnits < 0.0 -> StockStatus.UNKNOWN to null
                parsedUnits == 0.0 -> StockStatus.ZERO to 0.0
                else -> StockStatus.POSITIVE to round2(parsedUnits)
            }

            val ratePerUnit = if (rateIdx >= 0) {
                parseNumber(row.getOrNull(rateIdx))?.coerceAtLeast(0.0)?.let { round2(it) }
            } else {
                null
            }
            val salePrice = if (salePriceIdx >= 0) {
                parseNumber(row.getOrNull(salePriceIdx))?.coerceAtLeast(0.0)?.let { round2(it) } ?: 0.0
            } else {
                0.0
            }

            val overrideCategory = categoryOverrides.resolveOverride(cleanedName, cleanedUom)
            val category = if (overrideCategory != null) {
                rememberedOverridesCount++
                overrideCategory
            } else {
                SmartStockCategorizer.categorize(cleanedName)
            }
            val baseId = buildStableItemId(cleanedName, cleanedUom)
            val seq = (usedIds[baseId] ?: 0) + 1
            usedIds[baseId] = seq
            val itemId = if (seq == 1) baseId else "${baseId}_$seq"

            items += StockItem(
                id = itemId,
                name = cleanedName.take(140),
                category = category,
                status = status,
                units = storedUnits,
                uom = cleanedUom.take(32),
                ratePerUnit = ratePerUnit,
                defaultSalePrice = salePrice
            )
        }

        if (items.isEmpty()) {
            return Result.failure(
                IllegalArgumentException("Tidak ada barang valid yang ditemukan di file CSV (semua baris tidak memiliki satuan UOM).")
            )
        }

        val categoryCounts = StockCategory.entries.associateWith { cat ->
            items.count { it.category == cat }
        }

        return Result.success(
            ParsedCsvPreview(
                fileName = fileName.ifBlank { "Inventory Summary.csv" },
                items = items,
                positiveCount = items.count { it.status == StockStatus.POSITIVE },
                zeroCount = items.count { it.status == StockStatus.ZERO },
                unknownCount = items.count { it.status == StockStatus.UNKNOWN },
                skippedRowsCount = skippedRows,
                categoryCounts = categoryCounts,
                rememberedOverridesCount = rememberedOverridesCount
            )
        )
    }

    fun cleanItemName(raw: String): String {
        val noHtml = htmlTagRegex.replace(raw, "")
        val decoded = noHtml
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'", ignoreCase = true)
            .replace("&lt;", "<", ignoreCase = true)
            .replace("&gt;", ">", ignoreCase = true)
            .replace("&nbsp;", " ", ignoreCase = true)
            .replace("`", "")
        return multiSpaceRegex.replace(decoded, " ").trim()
    }

    fun parseNumber(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        var s = raw.trim()
            .replace("Rp.", "", ignoreCase = true)
            .replace("Rp", "", ignoreCase = true)
            .replace("IDR", "", ignoreCase = true)
            .replace(" ", "")
        if (s.isBlank() || s == "-") return null

        // Support accounting negative "(123.45)"
        val isAccountingNeg = s.startsWith("(") && s.endsWith(")")
        if (isAccountingNeg) {
            s = "-" + s.substring(1, s.length - 1)
        }

        // Book Keeper exports comma as thousand separator and dot as decimal ("2,175.00", "42,229.80")
        s = s.replace(",", "")
        return s.toDoubleOrNull()
    }

    private fun normalizeHeader(raw: String): String {
        return multiSpaceRegex.replace(cleanItemName(raw).uppercase(Locale.US), " ").trim()
    }

    private fun round2(v: Double): Double = (v * 100.0).roundToLong() / 100.0

    private fun buildStableItemId(name: String, uom: String): String {
        val slug = name.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(24)
            .ifBlank { "item" }
        val hash = ((name.lowercase(Locale.US) + "|" + uom.lowercase(Locale.US)).hashCode() and 0x7fffffff)
            .toString(36)
        return "stk_${slug}_$hash"
    }

    /**
     * Full RFC-4180 CSV parser supporting quoted fields with embedded commas,
     * escaped double quotes (""), and CRLF/LF line endings.
     */
    internal fun parseRfc4180Rows(input: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val len = input.length

        while (i < len) {
            val ch = input[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < len && input[i + 1] == '"') {
                        field.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> {
                        if (field.isEmpty()) {
                            inQuotes = true
                        } else {
                            field.append(ch)
                        }
                    }
                    ',' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                        rows.add(currentRow.toList())
                        currentRow.clear()
                        if (i + 1 < len && input[i + 1] == '\n') {
                            i++
                        }
                    }
                    '\n' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                        rows.add(currentRow.toList())
                        currentRow.clear()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }

        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            rows.add(currentRow.toList())
        }
        return rows
    }
}

/**
 * Smart keyword-based auto-categorizer for building materials & agricultural commodities.
 * Compound/specific phrases are checked before generic keywords to prevent misclassifications
 * (e.g. "Paku Seng" -> Atap & Plafon, "Lem Pipa" -> Paralon & Pipa Air, "Plafon PVC" -> Atap & Plafon).
 */
object SmartStockCategorizer {

    private val priorityCompounds: List<Pair<Regex, StockCategory>> = listOf(
        // Atap & Plafon compounds (before Paku/Baut/PVC)
        Regex("\\b(paku\\s+seng|baut\\s+atap|baut\\s+roofing|baut\\s+spandek|plafon\\s+pvc|lis\\s+plafon|list\\s+plafon|list\\s+lurus|list\\s+sudut|ornamen\\s+plafon|wall\\s+panel|talang\\s+air|alum[iu]nium\\s+foil)\\b") to StockCategory.ATAP_PLAFON,
        // Paralon & Pipa compounds (before Lem / Bak)
        Regex("\\b(lem\\s+pipa|lem\\s+paralon|lem\\s+pvc|stop\\s+kran|kran\\s+air|sok\\s+drat|sok\\s+kran|sock\\s+drat|sock\\s+kran|pompa\\s+air|over\\s+sock|water\\s+m[ou]{1,2}r|pipa\\s+power)\\b") to StockCategory.PARALON_PIPA,
        // Tehel & Keramik compounds
        Regex("\\b(kuku\\s+tehel|list\\s+tehel|nat\\s+tehel|bak\\s+cuci\\s+piring|bak\\s+mandi|floor\\s+drain)\\b") to StockCategory.TEHEL_KERAMIK,
        // Alat Listrik compounds (before Klem / Box / Isolasi)
        Regex("\\b(box\\s+mcb|stop\\s+kontak|lampu\\s+led|isolasi\\s+kabel|klem\\s+kabel|terminal\\s+listrik)\\b") to StockCategory.ALAT_LISTRIK,
        // Besi Beton & Konstruksi compounds (before generic Besi / Kawat)
        Regex("\\b(besi\\s+sni|besi\\s+ulir|besi\\s+beton|besi\\s+polos|kawat\\s+bronjong|kapur\\s+mill|bata\\s+ringan|skim\\s*coat)\\b") to StockCategory.BESI_BETON,
        Regex("\\bbesi\\s+(?:polos\\s+|ulir\\s+|sni\\s+)?(?:6|8|10|12|13|14|16)(?:\\s*mm|\\s*m|\\b)") to StockCategory.BESI_BETON,
        // Besi Tukang & Baja Ringan compounds
        Regex("\\b(canal\\s*c|kanal\\s*c|baja\\s+ringan|besi\\s+kotak|besi\\s+galvanis|besi\\s+strip|besi\\s+unp|besi\\s+siku|besi\\s+plat|besi\\s+as|kawat\\s+las|kunci\\s+pintu|mata\\s+bor|mata\\s+g[ue]rinda|meter\\s+roll)\\b") to StockCategory.BESI_TUKANG,
        // Cat & Lain-Lain compounds
        Regex("\\b(no\\s*drop|lem\\s+fox|lem\\s+silicone|lem\\s+silikon|lem\\s+kayu|lem\\s+korea|lem\\s+aibon)\\b") to StockCategory.CAT_LAINNYA
    )

    private val hasilBumiRegex = Regex(
        "\\b(cengkeh|kopra|kelapa|coklat|cokelat|kakao|pala|fuli|jagung|beras|kemiri|merica|lada|arang|tempurung|walet|pinang|vanili|gabah|kopi)\\b"
    )
    private val atapPlafonRegex = Regex(
        "\\b(seng|spandek|spandex|bumbungan|nok|plafon|talang|terpal|roofing|genteng|asbes|gypsum|gipsum|kalsiboard|polycarbonate|onduline)\\b"
    )
    private val tehelKeramikRegex = Regex(
        "\\b(tehel|keramik|granit|granite|kloset|closet|wastafel|afur|drainer|urinoir|sink)\\b"
    )
    private val paralonPipaRegex = Regex(
        "\\b(pipa|paralon|rucika|vinilon|mizu|wavin|knee|keni|kni|tee|oversock|sock|sok|doff|dop|kran|keran|shower|pelampung|selang|watermoor|tandon|toren|pompa|flange|klep)\\b"
    )
    private val pipeShortTokenRegex = Regex(
        "(?:^|\\s)(?:l|t|cap)(?:\\s+(?:aw|d|pvc|paralon|pipa|rucika|power|vinilon|mizu|\\d+(?:/\\d+)?\\s*(?:\"|in|inch|dim)?)|\\s*\\d+/\\d+)"
    )
    private val pipePowerBrandRegex = Regex(
        "\\bpower\\b.*\\b(aw|d|pvc|pipa|paralon|knee|tee|sok|sock|doff|inch|dim|\\d+/\\d+)\\b|\\b(aw|d|pvc|pipa|paralon|knee|tee|sok|sock|doff)\\b.*\\bpower\\b"
    )
    private val alatListrikRegex = Regex(
        "\\b(kabel|mcb|rcbo|elcb|saklar|sakelar|stopkontak|steker|fitting|fiting|lampu|led|isolasi|solasi|broco|schneider|philips|hannochs|sekring|fuse|tespen|inbow|outbow|colokan)\\b"
    )
    private val besiBetonRegex = Regex(
        "\\b(behel|begel|bendrap|bendrat|bronjong|semen|tonasa|bosowa|conch|kapur|skimcoat|pasir|hebel|wiremesh|batako|mortar)\\b"
    )
    private val besiTukangRegex = Regex(
        "\\b(reng|hollow|hollo|holo|paku|baut|mur|sekrup|skrup|dynabolt|dinabolt|engsel|grendel|gerendel|gembok|kunci|palu|martil|linggis|sekop|skop|cangkul|gergaji|gurinda|gerinda|meteran|kikir|galvanis|unp|cnp|siku|plat|kawat|tang|obeng|pahat|cetok|waterpass|bor)\\b"
    )
    private val catLainnyaRegex = Regex(
        "\\b(cat|avitex|avian|aries|lenkote|nippon|dulux|jotun|aquaproof|plamir|dempul|thinner|tiner|kuas|kapi|amplas|lem|gerobak|artco|karung|tali|ember)\\b"
    )

    fun categorize(itemName: String): StockCategory {
        val norm = itemName.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9/\"\\s-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (norm.isBlank()) return StockCategory.CAT_LAINNYA

        for ((regex, category) in priorityCompounds) {
            if (regex.containsMatchIn(norm)) return category
        }

        return when {
            hasilBumiRegex.containsMatchIn(norm) -> StockCategory.HASIL_BUMI
            atapPlafonRegex.containsMatchIn(norm) -> StockCategory.ATAP_PLAFON
            tehelKeramikRegex.containsMatchIn(norm) -> StockCategory.TEHEL_KERAMIK
            paralonPipaRegex.containsMatchIn(norm) ||
                pipeShortTokenRegex.containsMatchIn(norm) ||
                pipePowerBrandRegex.containsMatchIn(norm) -> StockCategory.PARALON_PIPA
            alatListrikRegex.containsMatchIn(norm) -> StockCategory.ALAT_LISTRIK
            besiBetonRegex.containsMatchIn(norm) -> StockCategory.BESI_BETON
            besiTukangRegex.containsMatchIn(norm) -> StockCategory.BESI_TUKANG
            catLainnyaRegex.containsMatchIn(norm) -> StockCategory.CAT_LAINNYA
            else -> StockCategory.CAT_LAINNYA
        }
    }
}
