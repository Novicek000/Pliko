package app.pliko.core.office

/**
 * A simple model of Word / Excel / PowerPoint content: enough to draw a readable PDF
 * (text with basic formatting, lists, tables, pictures), not an exact page layout.
 */
enum class Align { LEFT, CENTER, RIGHT, JUSTIFY }

data class TextRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    /** Font size in points, null = the paragraph's default. */
    val sizePt: Float? = null,
    /** 0xRRGGBB, null = default text colour. */
    val color: Int? = null,
)

data class Paragraph(
    val runs: List<TextRun>,
    /** 1..6 for headings ("Heading 1"), 0 for normal text. */
    val heading: Int = 0,
    /** "•" or "3." for list items. */
    val bullet: String? = null,
    val level: Int = 0,
    val align: Align = Align.LEFT,
) {
    val text: String get() = runs.joinToString("") { it.text }
}

sealed interface Block {
    data class Para(val paragraph: Paragraph) : Block
    data class Table(val rows: List<List<List<Paragraph>>>) : Block
    data class Image(val bytes: ByteArray, val widthEmu: Long, val heightEmu: Long) : Block {
        override fun equals(other: Any?) = this === other
        override fun hashCode() = System.identityHashCode(this)
    }
    data object PageBreak : Block
}

data class Sheet(val name: String, val rows: List<List<String>>)

data class SlideShape(
    /** Position and size in EMU; null when unknown (drawn in reading order). */
    val x: Long?, val y: Long?, val w: Long?, val h: Long?,
    val paragraphs: List<Paragraph> = emptyList(),
    val image: ByteArray? = null,
    /** Default font size for text without an explicit size. */
    val defaultSizePt: Float = 18f,
    /** Solid fill of the shape, 0xRRGGBB. */
    val fill: Int? = null,
    val anchorMiddle: Boolean = false,
)

data class Slide(val shapes: List<SlideShape>, val background: Int? = null)

data class Presentation(val widthEmu: Long, val heightEmu: Long, val slides: List<Slide>)

const val EMU_PER_INCH = 914400L
const val EMU_PER_POINT = 12700L
