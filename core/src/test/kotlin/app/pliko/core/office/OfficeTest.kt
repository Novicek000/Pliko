package app.pliko.core.office

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class OfficeTest {
    private fun res(name: String): File {
        val url = javaClass.getResource("/office/$name") ?: error("missing $name")
        return File(url.toURI())
    }

    @Test
    fun readsDocx() {
        val blocks = DocxReader.read(res("sample.docx"))
        val paras = blocks.filterIsInstance<Block.Para>().map { it.paragraph }
        val heading = paras.first { it.text == "Raport roczny" }
        assertEquals(1, heading.heading)
        val mixed = paras.first { it.text.startsWith("Zwykły") }
        assertEquals("Zwykły tekst, pogrubiony i czerwony", mixed.text)
        assertTrue(mixed.runs.first { it.text == "pogrubiony" }.bold)
        assertEquals(0xFF0000, mixed.runs.first { it.text == "czerwony" }.color)
        assertEquals("•", paras.first { it.text == "Punkt pierwszy" }.bullet)
        assertEquals("1.", paras.first { it.text == "Krok jeden" }.bullet)
        assertEquals("2.", paras.first { it.text == "Krok dwa" }.bullet)
        val table = blocks.filterIsInstance<Block.Table>().single()
        assertEquals("B2", table.rows[1][1].single().text)
        assertEquals(1, blocks.count { it is Block.Image })
        assertTrue(blocks.contains(Block.PageBreak))
        assertEquals("Druga strona", paras.last().text)
    }

    @Test
    fun readsXlsx() {
        val sheets = XlsxReader.read(res("sample.xlsx"))
        assertEquals(listOf("Dane", "Drugi"), sheets.map { it.name })
        val rows = sheets[0].rows
        assertEquals(listOf("Nazwa", "Ilość", "Data", "", ""), rows[0])
        assertEquals("12", rows[1][1])
        assertEquals("2026-12-07", rows[1][2])
        assertEquals("3.5", rows[2][1])
        assertEquals("daleko", rows[4][4])
        assertEquals(26, XlsxReader.colIndex("AA1"))
    }

    @Test
    fun readsPptx() {
        val p = PptxReader.read(res("sample.pptx"))
        assertEquals(2, p.slides.size)
        val s1 = p.slides[0].shapes
        val title = s1.first { sh -> sh.paragraphs.any { it.text == "Tytuł slajdu" } }
        assertTrue("title position comes from the layout", title.x != null && title.w != null)
        val body = s1.first { sh -> sh.paragraphs.any { it.text == "Pierwszy punkt" } }
        assertEquals("•", body.paragraphs[0].bullet)
        assertEquals(2, body.paragraphs.size)
        val s2 = p.slides[1].shapes
        assertTrue(s2.any { it.image != null })
        assertTrue(s2.any { sh -> sh.paragraphs.any { it.text == "Pole tekstowe" } })
    }

    @Test
    fun writesDocxThatReadsBack() {
        val out = File.createTempFile("pliko", ".docx")
        val png = res("sample.docx").let { f -> ZipFile(f).use { z -> z.getInputStream(z.entries().toList().first { it.name.startsWith("word/media/") }).readBytes() } }
        out.outputStream().use {
            DocxWriter.write(it, listOf(DocxPage(listOf("Strona <1> & \"cudzysłów\"", "Druga\nlinia")), DocxPage(emptyList(), OfficeImage(png, 40, 20))))
        }
        val blocks = DocxReader.read(out)
        val texts = blocks.filterIsInstance<Block.Para>().map { it.paragraph.text }
        assertEquals("Strona <1> & \"cudzysłów\"", texts[0])
        assertEquals("Druga\nlinia", texts[1])
        assertEquals(1, blocks.count { it is Block.Image })
        out.delete()
    }

    @Test
    fun writesPptxThatReadsBack() {
        val out = File.createTempFile("pliko", ".pptx")
        val png = res("sample.docx").let { f -> ZipFile(f).use { z -> z.getInputStream(z.entries().toList().first { it.name.startsWith("word/media/") }).readBytes() } }
        out.outputStream().use { PptxWriter.write(it, 12192000, 6858000, sequenceOf(OfficeImage(png, 40, 20), OfficeImage(png, 40, 20))) }
        val p = PptxReader.read(out)
        assertEquals(2, p.slides.size)
        val pic = p.slides[0].shapes.single()
        assertTrue(pic.image != null)
        assertEquals(12192000L, pic.w)
        out.delete()
    }
}
