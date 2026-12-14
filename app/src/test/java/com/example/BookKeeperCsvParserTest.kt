package com.example

import com.example.domain.AppUpdateConfig
import com.example.domain.BookKeeperCsvParser
import com.example.domain.PlayTestingTrack
import com.example.domain.SmartStockCategorizer
import com.example.domain.StockCategory
import com.example.domain.StockCategoryOverrides
import com.example.domain.StockFormatter
import com.example.domain.StockMeta
import com.example.domain.StockStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookKeeperCsvParserTest {

    @Test
    fun parseCsv_cleansReportHeadersGroupRowsHtmlTagsNumbersAndStockStatuses() {
        val sampleCsv = """
            "TOKO BANGUNAN & HASIL BUMI MAJU"
            "Inventory Summary"
            "As of 12 Dec 2026"
            ""
            "NAME","NO. OF UNITS","UOM","RATE/UNIT","VALUE","DEFAULT SALE PRICE"
            "default","","","","",""
            "Bahan Bangunan","","","","",""
            "<u>Cengkeh Kering</u>","2,175.00","Kg","115,000.00","250,125,000.00","125,000.00"
            "<b>Seng Gelombang `BJLS`</b>","-12.50","Lembar","42,229.80","-527,872.50","55,000.00"
            "Campuran","","","","",""
            "Tehel 40x40 Putih","0.00","Dos","52,500.00","0.00","62,000.00"
            "Pipa Rucika AW 1/2","145","Batang","21,000.00","3,045,000.00","26,500.00"
            "TOTAL VALUE","","","","252,642,127.50",""
        """.trimIndent()

        val result = BookKeeperCsvParser.parseCsv(sampleCsv, "inventory_dec.csv")
        assertTrue("Expected parse success, got: ${result.exceptionOrNull()}", result.isSuccess)

        val preview = result.getOrThrow()
        assertEquals(4, preview.items.size)
        assertEquals(2, preview.positiveCount)
        assertEquals(1, preview.zeroCount)
        assertEquals(1, preview.unknownCount)

        // 1. Positive stock + HTML <u> stripped + thousands comma parsed
        val cengkeh = preview.items[0]
        assertEquals("Cengkeh Kering", cengkeh.name)
        assertEquals(StockCategory.HASIL_BUMI, cengkeh.category)
        assertEquals(StockStatus.POSITIVE, cengkeh.status)
        assertEquals(2175.0, cengkeh.units!!, 0.001)
        assertEquals("Kg", cengkeh.uom)
        assertEquals(115000.0, cengkeh.ratePerUnit!!, 0.001)
        assertEquals(125000.0, cengkeh.defaultSalePrice, 0.001)
        assertEquals("2.175", StockFormatter.formatUnits(cengkeh.units, cengkeh.status))

        // 2. Negative stock -> UNKNOWN ('?') + HTML <b> & backticks stripped + decimal comma number
        val seng = preview.items[1]
        assertEquals("Seng Gelombang BJLS", seng.name)
        assertEquals(StockCategory.ATAP_PLAFON, seng.category)
        assertEquals(StockStatus.UNKNOWN, seng.status)
        assertNull(seng.units)
        assertEquals("?", StockFormatter.formatUnits(seng.units, seng.status))
        assertEquals(42229.8, seng.ratePerUnit!!, 0.001)
        assertEquals(55000.0, seng.defaultSalePrice, 0.001)

        // 3. Zero stock -> stored as ZERO
        val tehel = preview.items[2]
        assertEquals("Tehel 40x40 Putih", tehel.name)
        assertEquals(StockCategory.TEHEL_KERAMIK, tehel.category)
        assertEquals(StockStatus.ZERO, tehel.status)
        assertEquals(0.0, tehel.units!!, 0.001)

        // 4. Pipe item
        val pipa = preview.items[3]
        assertEquals("Pipa Rucika AW 1/2", pipa.name)
        assertEquals(StockCategory.PARALON_PIPA, pipa.category)
        assertEquals(StockStatus.POSITIVE, pipa.status)
        assertEquals(145.0, pipa.units!!, 0.001)
    }

    @Test
    fun parseCsv_preservesAdminRememberedCategoryOverridesAcrossReimports() {
        val sampleCsv = """
            "NAME","NO. OF UNITS","UOM","RATE/UNIT","VALUE","DEFAULT SALE PRICE"
            "<u>Barang Khusus A</u>","10.00","Pcs","15,000.00","150,000.00","20,000.00"
            "Seng Gelombang BJLS","50.00","Lbr","42,000.00","2,100,000.00","50,000.00"
            "Cengkeh Kering","100.00","Kg","110,000.00","11,000,000.00","120,000.00"
        """.trimIndent()

        // Admin previously moved Barang Khusus A -> Alat Listrik, and Seng Gelombang BJLS -> Besi Tukang (even with UOM casing difference)
        val overrides = StockCategoryOverrides()
            .withOverride("Barang Khusus A", "Pcs", StockCategory.ALAT_LISTRIK)
            .withOverride("Seng Gelombang BJLS", "Lembar", StockCategory.BESI_TUKANG)

        val preview = BookKeeperCsvParser.parseCsv(
            rawCsv = sampleCsv,
            fileName = "reimport.csv",
            categoryOverrides = overrides
        ).getOrThrow()

        assertEquals(2, preview.rememberedOverridesCount)
        assertEquals(StockCategory.ALAT_LISTRIK, preview.items[0].category)
        assertEquals(StockCategory.BESI_TUKANG, preview.items[1].category)
        // Non-overridden item continues using SmartStockCategorizer
        assertEquals(StockCategory.HASIL_BUMI, preview.items[2].category)

        // Resetting Seng Gelombang BJLS reverts back to SmartStockCategorizer (Atap & Plafon)
        val afterReset = overrides.withoutOverride("Seng Gelombang BJLS", "Lembar")
        val previewAfterReset = BookKeeperCsvParser.parseCsv(
            rawCsv = sampleCsv,
            fileName = "reimport2.csv",
            categoryOverrides = afterReset
        ).getOrThrow()

        assertEquals(1, previewAfterReset.rememberedOverridesCount)
        assertEquals(StockCategory.ALAT_LISTRIK, previewAfterReset.items[0].category)
        assertEquals(StockCategory.ATAP_PLAFON, previewAfterReset.items[1].category)
    }

    @Test
    fun appUpdateConfig_versionComparisonAndTestingTrackDefaultUrls() {
        val pkg = "com.aistudio.timbanggudang.rkmvqp"
        assertEquals("https://play.google.com/apps/testing/$pkg", PlayTestingTrack.INTERNAL_TESTING.defaultUrl(pkg))
        assertEquals("https://play.google.com/apps/testing/$pkg", PlayTestingTrack.CLOSED_TESTING.defaultUrl(pkg))
        assertEquals("https://play.google.com/apps/testing/$pkg", PlayTestingTrack.OPEN_TESTING.defaultUrl(pkg))
        assertEquals("https://play.google.com/store/apps/details?id=$pkg", PlayTestingTrack.PRODUCTION.defaultUrl(pkg))

        val cfg = AppUpdateConfig(
            adminUid = "admin1",
            targetVersionCode = 5,
            targetVersionName = "5.0",
            testingTrack = PlayTestingTrack.INTERNAL_TESTING,
            playStoreUrl = "https://play.google.com/apps/testing/$pkg",
            pushId = "upd_123",
            hasConfig = true
        )
        assertTrue(cfg.isUpdateRequired(localVersionCode = 4))
        assertFalse(cfg.isUpdateRequired(localVersionCode = 5))
        assertFalse(cfg.isUpdateRequired(localVersionCode = 6))
        assertFalse(cfg.copy(playStoreUrl = "").isUpdateRequired(localVersionCode = 4))
        assertFalse(cfg.copy(hasConfig = false).isUpdateRequired(localVersionCode = 4))
    }

    @Test
    fun smartCategorizer_classifiesAllEightCategoriesAndPriorityEdgeCases() {
        // Hasil Bumi
        assertEquals(StockCategory.HASIL_BUMI, SmartStockCategorizer.categorize("Tangkai Cengkeh"))
        assertEquals(StockCategory.HASIL_BUMI, SmartStockCategorizer.categorize("Kopra Putih"))
        assertEquals(StockCategory.HASIL_BUMI, SmartStockCategorizer.categorize("Bunga Pala Super"))
        assertEquals(StockCategory.HASIL_BUMI, SmartStockCategorizer.categorize("Kemiri Kupas"))

        // Atap & Plafon (including compound overrides over Paku/Baut/PVC)
        assertEquals(StockCategory.ATAP_PLAFON, SmartStockCategorizer.categorize("Spandek 0.30 4m"))
        assertEquals(StockCategory.ATAP_PLAFON, SmartStockCategorizer.categorize("Plafon PVC Motif Kayu"))
        assertEquals(StockCategory.ATAP_PLAFON, SmartStockCategorizer.categorize("Paku Seng 7cm"))
        assertEquals(StockCategory.ATAP_PLAFON, SmartStockCategorizer.categorize("Baut Atap Roofing"))
        assertEquals(StockCategory.ATAP_PLAFON, SmartStockCategorizer.categorize("List Sudut PVC"))

        // Besi Beton & Konstruksi
        assertEquals(StockCategory.BESI_BETON, SmartStockCategorizer.categorize("Besi 10 Full SNI"))
        assertEquals(StockCategory.BESI_BETON, SmartStockCategorizer.categorize("Besi Ulir 13"))
        assertEquals(StockCategory.BESI_BETON, SmartStockCategorizer.categorize("Kawat Bronjong 2x1x0.5"))
        assertEquals(StockCategory.BESI_BETON, SmartStockCategorizer.categorize("Semen Tonasa 50Kg"))
        assertEquals(StockCategory.BESI_BETON, SmartStockCategorizer.categorize("SkimCoat MU-200"))

        // Besi Tukang & Baja Ringan
        assertEquals(StockCategory.BESI_TUKANG, SmartStockCategorizer.categorize("Canal C 0.75"))
        assertEquals(StockCategory.BESI_TUKANG, SmartStockCategorizer.categorize("Hollow Galvanis 4x4"))
        assertEquals(StockCategory.BESI_TUKANG, SmartStockCategorizer.categorize("Kawat Las RD 2.6"))
        assertEquals(StockCategory.BESI_TUKANG, SmartStockCategorizer.categorize("Paku Biasa 7cm"))
        assertEquals(StockCategory.BESI_TUKANG, SmartStockCategorizer.categorize("Palu Kambing 16oz"))
        assertEquals(StockCategory.BESI_TUKANG, SmartStockCategorizer.categorize("Mata Gurinda Potong"))

        // Tehel & Keramik
        assertEquals(StockCategory.TEHEL_KERAMIK, SmartStockCategorizer.categorize("Tehel 60x60 Granit"))
        assertEquals(StockCategory.TEHEL_KERAMIK, SmartStockCategorizer.categorize("Kuku Tehel Cream"))
        assertEquals(StockCategory.TEHEL_KERAMIK, SmartStockCategorizer.categorize("Kloset Jongkok Toto"))
        assertEquals(StockCategory.TEHEL_KERAMIK, SmartStockCategorizer.categorize("Bak Cuci Piring Stainless"))

        // Paralon & Pipa Air
        assertEquals(StockCategory.PARALON_PIPA, SmartStockCategorizer.categorize("Pipa Power 3/4"))
        assertEquals(StockCategory.PARALON_PIPA, SmartStockCategorizer.categorize("L AW 1/2 Rucika"))
        assertEquals(StockCategory.PARALON_PIPA, SmartStockCategorizer.categorize("Oversock 1 x 3/4"))
        assertEquals(StockCategory.PARALON_PIPA, SmartStockCategorizer.categorize("Lem Pipa Isarplas"))
        assertEquals(StockCategory.PARALON_PIPA, SmartStockCategorizer.categorize("Stop Kran PVC 3/4"))

        // Alat Listrik
        assertEquals(StockCategory.ALAT_LISTRIK, SmartStockCategorizer.categorize("Kabel NYM 2x1.5"))
        assertEquals(StockCategory.ALAT_LISTRIK, SmartStockCategorizer.categorize("MCB 10A Schneider"))
        assertEquals(StockCategory.ALAT_LISTRIK, SmartStockCategorizer.categorize("Box MCB 4 Group"))
        assertEquals(StockCategory.ALAT_LISTRIK, SmartStockCategorizer.categorize("Lampu LED 12W"))
        assertEquals(StockCategory.ALAT_LISTRIK, SmartStockCategorizer.categorize("Stop Kontak Broco"))

        // Cat & Lain-Lain (+ fallback)
        assertEquals(StockCategory.CAT_LAINNYA, SmartStockCategorizer.categorize("Cat Avitex 5Kg Putih"))
        assertEquals(StockCategory.CAT_LAINNYA, SmartStockCategorizer.categorize("No Drop 4Kg Abu-Abu"))
        assertEquals(StockCategory.CAT_LAINNYA, SmartStockCategorizer.categorize("Lem Fox Putih 600gr"))
        assertEquals(StockCategory.CAT_LAINNYA, SmartStockCategorizer.categorize("Gerobak Artco Merah"))
        assertEquals(StockCategory.CAT_LAINNYA, SmartStockCategorizer.categorize("Barang Serba Guna XYZ"))
    }

    @Test
    fun stockMeta_staleOver24HoursBoundary() {
        val now = 1_800_000_000_000L
        val under24h = StockMeta(lastStockUpdatedAtMillis = now - (23L * 60L * 60L * 1000L))
        val over24h = StockMeta(lastStockUpdatedAtMillis = now - (25L * 60L * 60L * 1000L))
        val neverUpdated = StockMeta(lastStockUpdatedAtMillis = null)

        assertFalse(under24h.isStaleOver24Hours(now))
        assertTrue(over24h.isStaleOver24Hours(now))
        assertFalse(neverUpdated.isStaleOver24Hours(now))
    }
}
