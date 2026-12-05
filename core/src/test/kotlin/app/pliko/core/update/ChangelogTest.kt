package app.pliko.core.update

import org.junit.Assert.assertEquals
import org.junit.Test

class ChangelogTest {
    @Test
    fun parsesBlocks() {
        val md = """
            Intro line one
            continues here.

            **Nowe**
            - **Edytor** tekstu
            - Drugi punkt
              ciąg dalszy

            ## Poprawki
            - Fix
        """.trimIndent()
        val blocks = Changelog.parse(md)
        assertEquals(
            listOf(
                Changelog.Paragraph("Intro line one continues here."),
                Changelog.Heading("Nowe"),
                Changelog.Bullet("**Edytor** tekstu"),
                Changelog.Bullet("Drugi punkt ciąg dalszy"),
                Changelog.Heading("Poprawki"),
                Changelog.Bullet("Fix"),
            ),
            blocks,
        )
    }

    @Test
    fun spans() {
        assertEquals(
            listOf(Changelog.Span("Edytor", true), Changelog.Span(" tekstu", false)),
            Changelog.spans("**Edytor** tekstu"),
        )
    }

    @Test
    fun versionsToShow() {
        val all = listOf("0.1.0", "0.2.0", "0.3.0", "0.4.0", "0.5.0")
        assertEquals(listOf("0.4.0", "0.3.0"), Changelog.versionsToShow(all, "0.2.0", "0.4.0"))
        assertEquals(listOf("0.4.0"), Changelog.versionsToShow(all, null, "0.4.0-debug"))
        assertEquals(emptyList<String>(), Changelog.versionsToShow(all, "0.4.0", "0.4.0"))
    }
}
