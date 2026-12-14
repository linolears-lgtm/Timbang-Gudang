package com.example

import com.example.data.ai.ExtractionSource
import com.example.data.ai.LocalOcrInvoiceParser
import com.example.data.ai.OcrLineBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalOcrInvoiceParserTest {

    @Test
    fun parseBoxes_extractsPriceFreeChecklistFromSalesInvoiceLayout() {
        // Mirrors real invoice layout (AMJ / Koperasi Merah Putih - Maninili Induk / INV3766595)
        val boxes = listOf(
            OcrLineBox("AMJ", 20, 20, 100, 46),
            OcrLineBox("081354600309 / 082190223272", 20, 100, 350, 124),
            OcrLineBox("Kepada:", 20, 160, 120, 186),
            OcrLineBox("Penjualan", 820, 160, 980, 194),
            OcrLineBox("Koperasi Merah Putih - Maninili Induk", 20, 195, 420, 222),
            OcrLineBox("No. INV3766595", 820, 198, 980, 224),
            OcrLineBox("Tgl: 08-12-2026", 820, 232, 980, 256),

            // Table Header
            OcrLineBox("No", 20, 300, 50, 326),
            OcrLineBox("Barang", 70, 300, 180, 326),
            OcrLineBox("Banyaknya", 460, 300, 590, 326),
            OcrLineBox("Harga", 690, 300, 770, 326),
            OcrLineBox("Jumlah", 890, 300, 980, 326),

            // Item 1
            OcrLineBox("1", 20, 340, 40, 366),
            OcrLineBox("Hollow Plafon 3x3x0.3", 70, 340, 340, 366),
            OcrLineBox("60.00 btg", 470, 340, 580, 366),
            OcrLineBox("34,000.00", 690, 340, 790, 366),
            OcrLineBox("2,040,000.00", 860, 340, 980, 366),

            // Item 2
            OcrLineBox("2", 20, 380, 40, 406),
            OcrLineBox("Paku Beton 2\"", 70, 380, 260, 406),
            OcrLineBox("2.00 dz", 480, 380, 580, 406),
            OcrLineBox("25,000.00", 690, 380, 790, 406),
            OcrLineBox("50,000.00", 880, 380, 980, 406),

            // Item 3
            OcrLineBox("3", 20, 420, 40, 446),
            OcrLineBox("Sekrup Gypsum 6x1", 70, 420, 310, 446),
            OcrLineBox("2.00 dz", 480, 420, 580, 446),
            OcrLineBox("65,000.00", 690, 420, 790, 446),
            OcrLineBox("130,000.00", 870, 420, 980, 446),

            // Item 4
            OcrLineBox("4", 20, 460, 40, 486),
            OcrLineBox("Kloset Jongkok Ina", 70, 460, 300, 486),
            OcrLineBox("2.00 bh", 480, 460, 580, 486),
            OcrLineBox("250,000.00", 680, 460, 790, 486),
            OcrLineBox("500,000.00", 870, 460, 980, 486),

            // Totals, Balance & Bank Footer (MUST BE EXCLUDED)
            OcrLineBox("2,720,000.00", 860, 500, 980, 526),
            OcrLineBox("Jumlah", 70, 540, 170, 566),
            OcrLineBox("66.00 unit", 470, 540, 590, 566),
            OcrLineBox("Rp 2,720,000.00", 840, 540, 980, 566),
            OcrLineBox("Paid", 710, 580, 770, 606),
            OcrLineBox("Rp 0.00", 900, 580, 980, 606),
            OcrLineBox("Balance", 690, 620, 770, 646),
            OcrLineBox("Rp 2,720,000.00", 840, 620, 980, 646),
            OcrLineBox("Amount (in words): Rp Two Million Seven Hundred Twenty Thousand only", 20, 700, 750, 726),
            OcrLineBox("Rekening - Atas Nama : Brave", 20, 760, 400, 786),
            OcrLineBox("BRI 0363.01.000.892.562", 20, 800, 400, 826)
        )

        val result = LocalOcrInvoiceParser.parseBoxes(boxes)

        assertEquals(ExtractionSource.LOCAL_OCR, result.source)
        assertEquals("INV3766595", result.invoiceNumber)
        assertEquals("Koperasi Merah Putih - Maninili Induk", result.recipientName)
        assertEquals(4, result.items.size)

        assertEquals("Hollow Plafon 3x3x0.3", result.items[0].name)
        assertEquals("60.00 btg", result.items[0].quantity)
        assertEquals("Paku Beton 2\"", result.items[1].name)
        assertEquals("2.00 dz", result.items[1].quantity)
        assertEquals("Sekrup Gypsum 6x1", result.items[2].name)
        assertEquals("2.00 dz", result.items[2].quantity)
        assertEquals("Kloset Jongkok Ina", result.items[3].name)
        assertEquals("2.00 bh", result.items[3].quantity)

        // Verify ZERO prices, rupiah, balance, or bank account numbers leaked into items
        val combinedText = result.items.joinToString(" ") { "${it.name} ${it.quantity}" }
        assertFalse(combinedText.contains("34,000"))
        assertFalse(combinedText.contains("2,040,000"))
        assertFalse(combinedText.contains("2,720,000"))
        assertFalse(combinedText.contains("Rp", ignoreCase = true))
        assertFalse(combinedText.contains("BRI", ignoreCase = true))
        assertTrue(result.items.none { it.name.contains("Jumlah", ignoreCase = true) })
    }
}
