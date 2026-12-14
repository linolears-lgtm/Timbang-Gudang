package com.example.domain

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

enum class StockCategory(
    val id: String,
    val displayName: String,
    val shortLabel: String
) {
    HASIL_BUMI("HASIL_BUMI", "Hasil Bumi", "Hasil Bumi"),
    ATAP_PLAFON("ATAP_PLAFON", "Atap & Plafon", "Atap & Plafon"),
    BESI_BETON("BESI_BETON", "Besi Beton & Konstruksi", "Besi Beton"),
    BESI_TUKANG("BESI_TUKANG", "Besi Tukang & Baja Ringan", "Besi Tukang"),
    TEHEL_KERAMIK("TEHEL_KERAMIK", "Tehel & Keramik", "Tehel & Keramik"),
    PARALON_PIPA("PARALON_PIPA", "Paralon & Pipa Air", "Paralon & Pipa"),
    ALAT_LISTRIK("ALAT_LISTRIK", "Alat Listrik", "Alat Listrik"),
    CAT_LAINNYA("CAT_LAINNYA", "Cat & Lain-Lain", "Cat & Lain");

    companion object {
        val allIds: List<String> = entries.map { it.id }

        fun fromId(raw: String?): StockCategory {
            if (raw.isNullOrBlank()) return CAT_LAINNYA
            return entries.firstOrNull { it.id.equals(raw.trim(), ignoreCase = true) } ?: CAT_LAINNYA
        }
    }
}

enum class StockStatus {
    POSITIVE,
    ZERO,
    UNKNOWN;

    companion object {
        fun fromRaw(raw: String?): StockStatus {
            return entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNKNOWN
        }
    }
}

enum class StockFilterMode(val label: String) {
    DEFAULT_ACTIVE("Tersedia & ?"),
    AVAILABLE_ONLY("Tersedia (> 0)"),
    ZERO_ONLY("Stok Kosong (0)"),
    UNKNOWN_ONLY("Stok Bermasalah (?)")
}

data class StockItem(
    val id: String,
    val name: String,
    val category: StockCategory,
    val status: StockStatus,
    val units: Double?,
    val uom: String,
    val ratePerUnit: Double? = null,
    val defaultSalePrice: Double = 0.0
) {
    val assetValuation: Double
        get() = if (status == StockStatus.POSITIVE && units != null && ratePerUnit != null) {
            units * ratePerUnit
        } else {
            0.0
        }
}

data class StockMeta(
    val allowedCategories: Set<StockCategory> = StockCategory.entries.toSet(),
    val totalItems: Int = 0,
    val lastStockUpdatedAtMillis: Long? = null,
    val hasCloudMeta: Boolean = false
) {
    fun isStaleOver24Hours(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val updated = lastStockUpdatedAtMillis ?: return false
        return (nowMillis - updated) > TWENTY_FOUR_HOURS_MS
    }

    companion object {
        const val TWENTY_FOUR_HOURS_MS: Long = 24L * 60L * 60L * 1000L
    }
}

data class StockCategoryOverrides(
    val byItemKey: Map<String, StockCategory> = emptyMap(),
    val byName: Map<String, StockCategory> = emptyMap()
) {
    fun resolveOverride(name: String, uom: String): StockCategory? {
        val itemKey = buildItemKey(name, uom)
        val nameKey = normalizeName(name)
        return byItemKey[itemKey] ?: byName[nameKey]
    }

    fun hasOverride(name: String, uom: String): Boolean {
        return resolveOverride(name, uom) != null
    }

    fun withOverride(name: String, uom: String, category: StockCategory): StockCategoryOverrides {
        val itemKey = buildItemKey(name, uom)
        val nameKey = normalizeName(name)
        if (nameKey.isBlank()) return this
        return copy(
            byItemKey = byItemKey + (itemKey to category),
            byName = byName + (nameKey to category)
        )
    }

    fun withoutOverride(name: String, uom: String): StockCategoryOverrides {
        val itemKey = buildItemKey(name, uom)
        val nameKey = normalizeName(name)
        return copy(
            byItemKey = byItemKey - itemKey,
            byName = byName - nameKey
        )
    }

    companion object {
        private val spaceRegex = Regex("\\s+")

        fun normalizeName(raw: String): String {
            return spaceRegex.replace(BookKeeperCsvParser.cleanItemName(raw).lowercase(Locale.US), " ").trim()
        }

        fun normalizeUom(raw: String): String {
            return spaceRegex.replace(BookKeeperCsvParser.cleanItemName(raw).lowercase(Locale.US), " ").trim()
        }

        fun buildItemKey(name: String, uom: String): String {
            return "${normalizeName(name)}|${normalizeUom(uom)}"
        }
    }
}

data class ParsedCsvPreview(
    val fileName: String,
    val items: List<StockItem>,
    val positiveCount: Int,
    val zeroCount: Int,
    val unknownCount: Int,
    val skippedRowsCount: Int,
    val categoryCounts: Map<StockCategory, Int>,
    val rememberedOverridesCount: Int = 0
)

object StockFormatter {
    private val idSymbols = DecimalFormatSymbols(Locale.forLanguageTag("id-ID")).apply {
        groupingSeparator = '.'
        decimalSeparator = ','
    }

    fun formatUnits(units: Double?, status: StockStatus): String {
        if (status == StockStatus.UNKNOWN || units == null) return "?"
        if (status == StockStatus.ZERO || units == 0.0) return "0"
        val roundedInt = units.roundToLong()
        return if (abs(units - roundedInt.toDouble()) < 0.005) {
            DecimalFormat("#,##0", idSymbols).format(roundedInt)
        } else {
            DecimalFormat("#,##0.##", idSymbols).format(units)
        }
    }

    fun formatRupiah(amount: Double?): String {
        if (amount == null) return "-"
        val rounded = amount.roundToLong()
        return "Rp ${DecimalFormat("#,##0", idSymbols).format(rounded)}"
    }

    fun formatRelativeUpdateAge(timestampMillis: Long?, nowMillis: Long = System.currentTimeMillis()): String {
        if (timestampMillis == null) return "Belum pernah diperbarui"
        val diffMs = (nowMillis - timestampMillis).coerceAtLeast(0L)
        val minutes = diffMs / 60_000L
        val hours = diffMs / 3_600_000L
        val days = diffMs / 86_400_000L
        return when {
            minutes < 1 -> "Baru saja diperbarui"
            minutes < 60 -> "$minutes menit lalu"
            hours < 24 -> "$hours jam lalu"
            else -> "$days hari lalu"
        }
    }
}
