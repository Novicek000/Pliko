package app.pliko.core.fs

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class FileTypesTest {
    @Test
    fun documentsAreToldApart() {
        val expected = mapOf(
            "pdf" to DocumentKind.PDF, "DOCX" to DocumentKind.TEXT, "odt" to DocumentKind.TEXT, "xls" to DocumentKind.SHEET,
            "csv" to DocumentKind.SHEET, "pptx" to DocumentKind.SLIDES, "key" to DocumentKind.SLIDES, "epub" to DocumentKind.BOOK,
        )
        for ((ext, kind) in expected) {
            assertEquals(ext, kind, FileTypes.documentKind(ext))
            assertEquals(ext, FileKind.DOCUMENT, FileTypes.kindOfExtension(ext))
        }
        assertNull(FileTypes.documentKind("zip"))
    }
}
