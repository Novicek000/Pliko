package app.pliko.core.text

import app.pliko.core.text.MarkdownLite.Block
import app.pliko.core.text.MarkdownLite.Span
import app.pliko.core.text.MarkdownLite.Style
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownLiteTest {
    @Test
    fun blocks() {
        val md = """
            # Tytuł
            Akapit
            dalej.

            - jeden
              - dwa
            1. pierwszy
            - [x] zrobione
            > cytat
            ---
            ```
            kod  linia
            ```
        """.trimIndent()
        assertEquals(
            listOf(
                Block.Heading(1, "Tytuł"),
                Block.Paragraph("Akapit dalej."),
                Block.Item("•", "jeden", 0),
                Block.Item("•", "dwa", 1),
                Block.Item("1.", "pierwszy", 0),
                Block.Item("☑", "zrobione", 0),
                Block.Quote("cytat"),
                Block.Rule,
                Block.Code("kod  linia"),
            ),
            MarkdownLite.parse(md),
        )
    }

    @Test
    fun inline() {
        assertEquals(
            listOf(
                Span("a ", Style.PLAIN), Span("b", Style.BOLD), Span(" ", Style.PLAIN), Span("c", Style.ITALIC),
                Span(" ", Style.PLAIN), Span("d()", Style.CODE), Span(" ", Style.PLAIN), Span("link", Style.LINK),
            ),
            MarkdownLite.inline("a **b** *c* `d()` [link](http://x)"),
        )
        assertEquals(listOf(Span("2 * 3 = 6", Style.PLAIN)), MarkdownLite.inline("2 * 3 = 6"))
        assertEquals(listOf(Span("snake_case_name", Style.PLAIN)), MarkdownLite.inline("snake_case_name"))
    }
}
