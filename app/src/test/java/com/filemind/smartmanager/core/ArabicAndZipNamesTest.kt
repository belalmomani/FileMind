package com.filemind.smartmanager.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArabicAndZipNamesTest {
    @Test fun digitsAndDiacritics() {
        assertEquals("صورة 0123456789", ArabicText.digitsToLatin("صورة ٠١٢٣٤٥٦٧٨٩"))
        assertEquals("456", ArabicText.digitsToLatin("۴۵۶"))
        assertEquals("محمد", ArabicText.stripDiacritics("مُحَمَّد"))
        assertEquals("كتاب", ArabicText.stripDiacritics("كتــاب"))
    }

    @Test fun renamerAppliesArabicOptionsToTheBaseNameOnly() {
        val e = FileEntry("/x/مُلف ١٢.jpg", "مُلف ١٢.jpg", 1, null)
        val p = BulkRenamer.preview(listOf(e), RenameOptions(arabicDigits = true, stripDiacritics = true)).single()
        assertEquals("ملف 12.jpg", p.newName)
    }

    private fun zipOf(cs: Charset, name: String): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos, cs).use { z -> z.putNextEntry(ZipEntry(name)); z.write(1); z.closeEntry() }
        return bos.toByteArray()
    }

    @Test fun windowsArabicZipNameIsRecovered() {
        val l = ZipLab.list(ByteArrayInputStream(zipOf(Charset.forName("windows-1256"), "مرحبا/ملف.txt")))
        assertEquals(null, l.error)
        assertEquals("مرحبا/ملف.txt", l.items.single().name)
    }

    @Test fun utf8ZipNameStaysCorrect() {
        val l = ZipLab.list(ByteArrayInputStream(zipOf(Charsets.UTF_8, "تقرير.pdf")))
        assertEquals("تقرير.pdf", l.items.single().name)
    }

    @Test fun asciiNamesAreUntouched() {
        assertEquals("a/b.txt", ZipLab.fixName("a/b.txt"))
    }
}
