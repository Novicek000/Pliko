package app.pliko.core.office

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

class OfficeFormatException(message: String) : IOException(message)

/** Opens an Office Open XML package (DOCX, XLSX, PPTX) and reads its parts. */
internal class OoxmlPackage(file: File) : AutoCloseable {
    private val zip = try {
        ZipFile(file)
    } catch (e: Exception) {
        throw OfficeFormatException("Not an Office file (DOCX, XLSX, PPTX)")
    }

    fun has(path: String) = zip.getEntry(path) != null

    fun bytes(path: String): ByteArray? = zip.getEntry(path)?.let { e ->
        if (e.size > MAX_PART) throw OfficeFormatException("Part too large: $path")
        zip.getInputStream(e).use { it.readBytes() }
    }

    fun xml(path: String): Element? = bytes(path)?.let { b ->
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { isExpandEntityReferences = false }
        }
        f.newDocumentBuilder().parse(b.inputStream()).documentElement
    }

    /** Relationship id → target path inside the package, for the part at [partPath]. */
    fun rels(partPath: String): Map<String, String> {
        val dir = partPath.substringBeforeLast('/', "")
        val relsPath = (if (dir.isEmpty()) "" else "$dir/") + "_rels/" + partPath.substringAfterLast('/') + ".rels"
        val root = xml(relsPath) ?: return emptyMap()
        return root.children("Relationship").associate { r ->
            val target = r.getAttribute("Target")
            r.getAttribute("Id") to (if (r.getAttribute("TargetMode") == "External") "" else resolve(dir, target))
        }
    }

    override fun close() = zip.close()

    companion object {
        const val MAX_PART = 200L * 1024 * 1024

        fun resolve(dir: String, target: String): String {
            if (target.startsWith("/")) return target.removePrefix("/")
            val parts = (if (dir.isEmpty()) emptyList() else dir.split('/')).toMutableList()
            for (p in target.split('/')) when (p) {
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                ".", "" -> {}
                else -> parts += p
            }
            return parts.joinToString("/")
        }
    }
}

// ---------------------------------------------------------------- DOM helpers

internal fun Node.children(): List<Element> {
    val out = ArrayList<Element>()
    val list = childNodes
    for (i in 0 until list.length) (list.item(i) as? Element)?.let { out += it }
    return out
}

internal fun Node.children(local: String) = children().filter { it.localName == local }
internal fun Node.child(local: String): Element? = children().firstOrNull { it.localName == local }
internal fun Node.path(vararg locals: String): Element? {
    var n: Node = this
    for (l in locals) n = n.child(l) ?: return null
    return n as Element
}

internal fun Element.descendants(local: String): List<Element> {
    val out = ArrayList<Element>()
    fun walk(n: Element) {
        for (c in n.children()) {
            if (c.localName == local) out += c
            walk(c)
        }
    }
    walk(this)
    return out
}

/** Attribute by local name, whatever its namespace prefix. */
internal fun Element.attr(local: String): String? {
    val a = attributes
    for (i in 0 until a.length) {
        val n = a.item(i)
        if ((n.localName ?: n.nodeName.substringAfter(':')) == local) return n.nodeValue
    }
    return null
}

/** w:b, w:i: present without val = on; val="0"/"false"/"none" = off. */
internal fun Element?.flag(): Boolean {
    if (this == null) return false
    val v = attr("val") ?: return true
    return v != "0" && v != "false" && v != "none"
}

internal const val R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

internal fun hexColor(v: String?): Int? =
    v?.takeIf { it.length == 6 && it.all { c -> c.isDigit() || c.lowercaseChar() in 'a'..'f' } }?.toInt(16)

// ---------------------------------------------------------------- DOCX

object DocxReader {
    fun read(file: File): List<Block> = OoxmlPackage(file).use { pkg ->
        val docPath = "word/document.xml"
        val body = pkg.xml(docPath)?.child("body") ?: throw OfficeFormatException("Not a Word document")
        val rels = pkg.rels(docPath)
        val styles = readStyles(pkg)
        val numbering = readNumbering(pkg)
        val counters = HashMap<String, Int>()
        val out = ArrayList<Block>()

        fun image(e: Element): Block.Image? {
            val blip = e.descendants("blip").firstOrNull() ?: e.descendants("imagedata").firstOrNull() ?: return null
            val id = blip.attr("embed") ?: blip.attr("id") ?: return null
            val target = rels[id]?.takeIf { it.isNotEmpty() } ?: return null
            val bytes = pkg.bytes(target) ?: return null
            val ext = e.descendants("extent").firstOrNull()
            val cx = ext?.attr("cx")?.toLongOrNull() ?: 0L
            val cy = ext?.attr("cy")?.toLongOrNull() ?: 0L
            return Block.Image(bytes, cx, cy)
        }

        fun paragraph(p: Element, into: MutableList<Block>) {
            val pPr = p.child("pPr")
            val styleId = pPr?.child("pStyle")?.attr("val")
            val style = styleId?.let { styles[it] }
            var heading = style?.heading ?: 0
            pPr?.child("outlineLvl")?.attr("val")?.toIntOrNull()?.let { if (heading == 0 && it in 0..5) heading = it + 1 }
            val align = when (pPr?.child("jc")?.attr("val")) {
                "center" -> Align.CENTER
                "right", "end" -> Align.RIGHT
                "both", "distribute" -> Align.JUSTIFY
                else -> Align.LEFT
            }
            var bullet: String? = null
            var level = 0
            val numPr = pPr?.child("numPr")
            if (numPr != null || style?.numId != null) {
                val numId = numPr?.child("numId")?.attr("val") ?: style?.numId
                level = numPr?.child("ilvl")?.attr("val")?.toIntOrNull() ?: style?.numLevel ?: 0
                if (numId != null && numId != "0") {
                    val fmt = numbering[numId to level] ?: "bullet"
                    bullet = if (fmt == "bullet" || fmt == "none") "•" else {
                        val key = "$numId/$level"
                        val n = (counters[key] ?: 0) + 1
                        counters[key] = n
                        // A higher level restarts the deeper ones.
                        counters.keys.filter { it.startsWith("$numId/") && (it.substringAfter('/').toIntOrNull() ?: 0) > level }.forEach { counters.remove(it) }
                        when (fmt) {
                            "lowerLetter" -> ('a' + (n - 1) % 26) + ")"
                            "upperLetter" -> ('A' + (n - 1) % 26) + "."
                            "lowerRoman" -> roman(n).lowercase() + "."
                            "upperRoman" -> roman(n) + "."
                            else -> "$n."
                        }
                    }
                }
            }
            if (pPr?.child("pageBreakBefore").flag()) into += Block.PageBreak
            val runs = ArrayList<TextRun>()
            val after = ArrayList<Block>()
            fun flush(force: Boolean = false) {
                if (runs.isNotEmpty() || force) {
                    into += Block.Para(Paragraph(runs.toList(), heading, bullet, level, align))
                    runs.clear()
                    bullet = null
                }
            }
            fun run(r: Element) {
                val rPr = r.child("rPr")
                val base = TextRun(
                    "",
                    bold = rPr?.child("b")?.flag() ?: style?.bold ?: false,
                    italic = rPr?.child("i").flag(),
                    underline = rPr?.child("u")?.let { it.attr("val") != "none" } ?: false,
                    strike = rPr?.child("strike").flag(),
                    sizePt = rPr?.child("sz")?.attr("val")?.toFloatOrNull()?.div(2f) ?: style?.sizePt,
                    color = hexColor(rPr?.child("color")?.attr("val")) ?: style?.color,
                )
                val sb = StringBuilder()
                for (c in r.children()) when (c.localName) {
                    "t" -> sb.append(c.textContent)
                    "tab" -> sb.append('\t')
                    "noBreakHyphen" -> sb.append('-')
                    "cr" -> sb.append('\n')
                    "br" -> if (c.attr("type") == "page") {
                        if (sb.isNotEmpty()) runs += base.copy(text = sb.toString()).also { sb.clear() }
                        flush()
                        into += Block.PageBreak
                    } else sb.append('\n')
                    "drawing", "pict", "object" -> image(c)?.let { after += it }
                }
                if (sb.isNotEmpty()) runs += base.copy(text = sb.toString())
            }
            fun walk(e: Element) {
                for (c in e.children()) when (c.localName) {
                    "r" -> run(c)
                    "hyperlink", "ins", "smartTag", "sdt", "sdtContent", "fldSimple", "customXml", "moveTo" -> walk(c)
                }
            }
            walk(p)
            flush(force = after.isEmpty())
            into += after
        }

        fun table(t: Element): Block.Table {
            val rows = t.children("tr").map { tr ->
                tr.children("tc").map { tc ->
                    val cell = ArrayList<Block>()
                    fun collect(e: Element) {
                        for (c in e.children()) when (c.localName) {
                            "p" -> paragraph(c, cell)
                            "tbl" -> c.descendants("p").forEach { paragraph(it, cell) }
                            "sdt", "sdtContent", "customXml" -> collect(c)
                        }
                    }
                    collect(tc)
                    cell.filterIsInstance<Block.Para>().map { it.paragraph }
                }
            }
            return Block.Table(rows)
        }

        fun blocks(parent: Element) {
            for (c in parent.children()) when (c.localName) {
                "p" -> paragraph(c, out)
                "tbl" -> out += table(c)
                "sdt", "sdtContent", "customXml" -> blocks(c)
            }
        }
        blocks(body)
        // Trailing empty paragraphs only add blank pages.
        while (out.isNotEmpty() && (out.last() == Block.PageBreak || (out.last() as? Block.Para)?.paragraph?.text?.isBlank() == true)) out.removeAt(out.size - 1)
        out
    }

    private class Style(val heading: Int, val bold: Boolean?, val sizePt: Float?, val color: Int?, val numId: String?, val numLevel: Int?)

    private fun readStyles(pkg: OoxmlPackage): Map<String, Style> {
        val root = pkg.xml("word/styles.xml") ?: return emptyMap()
        val raw = root.children("style").associateBy { it.attr("styleId") ?: "" }
        val out = HashMap<String, Style>()
        fun resolve(id: String, depth: Int = 0): Style? {
            out[id]?.let { return it }
            val s = raw[id] ?: return null
            val parent = s.child("basedOn")?.attr("val")?.takeIf { depth < 10 }?.let { resolve(it, depth + 1) }
            val name = s.child("name")?.attr("val")?.lowercase() ?: ""
            val heading = when {
                name.startsWith("heading ") -> name.removePrefix("heading ").trim().toIntOrNull()?.coerceIn(1, 6) ?: 0
                name == "title" -> 1
                name == "subtitle" -> 3
                else -> s.child("pPr")?.child("outlineLvl")?.attr("val")?.toIntOrNull()?.takeIf { it in 0..5 }?.plus(1) ?: parent?.heading ?: 0
            }
            val rPr = s.child("rPr")
            val st = Style(
                heading = heading,
                bold = rPr?.child("b")?.flag() ?: parent?.bold,
                sizePt = rPr?.child("sz")?.attr("val")?.toFloatOrNull()?.div(2f) ?: parent?.sizePt,
                color = hexColor(rPr?.child("color")?.attr("val")) ?: parent?.color,
                numId = s.child("pPr")?.child("numPr")?.child("numId")?.attr("val") ?: parent?.numId,
                numLevel = s.child("pPr")?.child("numPr")?.child("ilvl")?.attr("val")?.toIntOrNull() ?: parent?.numLevel,
            )
            out[id] = st
            return st
        }
        raw.keys.forEach { resolve(it) }
        return out
    }

    /** (numId, level) → numFmt ("bullet", "decimal", ...). */
    private fun readNumbering(pkg: OoxmlPackage): Map<Pair<String, Int>, String> {
        val root = pkg.xml("word/numbering.xml") ?: return emptyMap()
        val abstract = root.children("abstractNum").associate { a ->
            (a.attr("abstractNumId") ?: "") to a.children("lvl").associate { l ->
                (l.attr("ilvl")?.toIntOrNull() ?: 0) to (l.child("numFmt")?.attr("val") ?: "decimal")
            }
        }
        val out = HashMap<Pair<String, Int>, String>()
        for (n in root.children("num")) {
            val id = n.attr("numId") ?: continue
            val levels = abstract[n.child("abstractNumId")?.attr("val")] ?: continue
            levels.forEach { (lvl, fmt) -> out[id to lvl] = fmt }
        }
        return out
    }

    private fun roman(n: Int): String {
        var x = n.coerceIn(1, 3999)
        val sb = StringBuilder()
        for ((v, s) in listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")) {
            while (x >= v) { sb.append(s); x -= v }
        }
        return sb.toString()
    }
}

// ---------------------------------------------------------------- XLSX

object XlsxReader {
    const val MAX_ROWS = 20_000
    const val MAX_COLS = 200

    fun read(file: File): List<Sheet> = OoxmlPackage(file).use { pkg ->
        val wbPath = "xl/workbook.xml"
        val wb = pkg.xml(wbPath) ?: throw OfficeFormatException("Not an Excel workbook")
        val rels = pkg.rels(wbPath)
        val shared = pkg.xml("xl/sharedStrings.xml")?.children("si")?.map { si -> si.descendants("t").joinToString("") { it.textContent } } ?: emptyList()
        val dateStyles = readDateStyles(pkg)
        val date1904 = wb.child("workbookPr")?.attr("date1904").let { it == "1" || it == "true" }
        wb.child("sheets")?.children("sheet").orEmpty().mapNotNull { s ->
            if (s.attr("state") == "hidden" || s.attr("state") == "veryHidden") return@mapNotNull null
            val path = rels[s.attr("id")] ?: return@mapNotNull null
            val root = pkg.xml(path) ?: return@mapNotNull null
            val grid = HashMap<Int, HashMap<Int, String>>()
            var maxRow = -1
            var maxCol = -1
            var nextRow = 0
            for (row in root.child("sheetData")?.children("row").orEmpty()) {
                val r = (row.attr("r")?.toIntOrNull()?.minus(1)) ?: nextRow
                nextRow = r + 1
                if (r >= MAX_ROWS) break
                var nextCol = 0
                for (c in row.children("c")) {
                    val col = c.attr("r")?.let { colIndex(it) } ?: nextCol
                    nextCol = col + 1
                    if (col >= MAX_COLS) continue
                    val v = c.child("v")?.textContent
                    val text = when (c.attr("t")) {
                        "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) }
                        "inlineStr" -> c.child("is")?.descendants("t")?.joinToString("") { it.textContent }
                        "b" -> if (v == "1") "TRUE" else "FALSE"
                        "str", "e" -> v
                        else -> v?.let { num ->
                            val style = c.attr("s")?.toIntOrNull() ?: 0
                            if (style in dateStyles) formatDate(num, date1904) ?: formatNumber(num) else formatNumber(num)
                        }
                    }
                    if (!text.isNullOrEmpty()) {
                        grid.getOrPut(r) { HashMap() }[col] = text
                        if (r > maxRow) maxRow = r
                        if (col > maxCol) maxCol = col
                    }
                }
            }
            val rows = (0..maxRow).map { r -> (0..maxCol).map { c -> grid[r]?.get(c) ?: "" } }
            Sheet(s.attr("name") ?: "", rows)
        }
    }

    /** "AB12" → 27. */
    fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (ch !in 'A'..'Z' && ch !in 'a'..'z') break
            n = n * 26 + (ch.uppercaseChar() - 'A' + 1)
        }
        return n - 1
    }

    fun formatNumber(v: String): String = runCatching {
        BigDecimal(v).round(MathContext(12)).stripTrailingZeros().toPlainString()
    }.getOrDefault(v)

    fun formatDate(v: String, date1904: Boolean): String? {
        val d = v.toDoubleOrNull() ?: return null
        if (d < 0 || d > 2958465) return null
        val base = if (date1904) LocalDateTime.of(1904, 1, 1, 0, 0) else LocalDateTime.of(1899, 12, 30, 0, 0)
        val days = kotlin.math.floor(d).toLong()
        val secs = Math.round((d - days) * 86400)
        val t = base.plusDays(days).plusSeconds(secs)
        return when {
            days == 0L && !date1904 -> t.format(DateTimeFormatter.ofPattern("HH:mm"))
            secs == 0L -> t.toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
            else -> t.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        }
    }

    /** Indexes of cell styles (cellXfs) that show numbers as dates or times. */
    private fun readDateStyles(pkg: OoxmlPackage): Set<Int> {
        val root = pkg.xml("xl/styles.xml") ?: return emptySet()
        val custom = root.child("numFmts")?.children("numFmt").orEmpty().associate {
            (it.attr("numFmtId")?.toIntOrNull() ?: -1) to (it.attr("formatCode") ?: "")
        }
        fun isDate(id: Int): Boolean {
            if (id in 14..22 || id in 45..47) return true
            val code = custom[id] ?: return false
            val plain = code.replace(Regex("\"[^\"]*\"|\\[[^\\]]*]|\\\\."), "").lowercase()
            return plain.any { it == 'd' || it == 'y' || it == 'h' || it == 's' } || (plain.contains('m') && !plain.contains('0') && !plain.contains('#'))
        }
        return root.child("cellXfs")?.children("xf").orEmpty().mapIndexedNotNull { i, xf ->
            i.takeIf { isDate(xf.attr("numFmtId")?.toIntOrNull() ?: 0) }
        }.toSet()
    }
}

// ---------------------------------------------------------------- PPTX

object PptxReader {
    fun read(file: File): Presentation = OoxmlPackage(file).use { pkg ->
        val presPath = "ppt/presentation.xml"
        val pres = pkg.xml(presPath) ?: throw OfficeFormatException("Not a PowerPoint presentation")
        val rels = pkg.rels(presPath)
        val size = pres.child("sldSz")
        val cx = size?.attr("cx")?.toLongOrNull() ?: 12192000L
        val cy = size?.attr("cy")?.toLongOrNull() ?: 6858000L
        val slides = pres.child("sldIdLst")?.children("sldId").orEmpty().mapNotNull { id ->
            if (id.attr("show") == "0") return@mapNotNull null
            val path = rels[id.getAttributeNS(R_NS, "id")] ?: return@mapNotNull null
            readSlide(pkg, path, cx, cy)
        }
        Presentation(cx, cy, slides)
    }

    private class Frame(val x: Long, val y: Long, val w: Long, val h: Long)

    /** Placeholder positions of a layout or master: by idx and by type. */
    private class Placeholders(val byIdx: Map<String, Frame>, val byType: Map<String, Frame>, val background: Int?)

    private fun placeholders(pkg: OoxmlPackage, path: String?): Placeholders? {
        val root = path?.let { pkg.xml(it) } ?: return null
        val byIdx = HashMap<String, Frame>()
        val byType = HashMap<String, Frame>()
        for (sp in root.descendants("sp")) {
            val ph = sp.path("nvSpPr", "nvPr", "ph") ?: continue
            val f = frame(sp.child("spPr")) ?: continue
            ph.attr("idx")?.let { byIdx[it] = f }
            byType.putIfAbsent(ph.attr("type") ?: "body", f)
        }
        return Placeholders(byIdx, byType, background(root))
    }

    private fun frame(spPr: Element?): Frame? {
        val xfrm = spPr?.child("xfrm") ?: return null
        val off = xfrm.child("off") ?: return null
        val ext = xfrm.child("ext") ?: return null
        return Frame(
            off.attr("x")?.toLongOrNull() ?: 0, off.attr("y")?.toLongOrNull() ?: 0,
            ext.attr("cx")?.toLongOrNull() ?: 0, ext.attr("cy")?.toLongOrNull() ?: 0,
        )
    }

    private fun background(root: Element): Int? =
        root.path("cSld", "bg", "bgPr", "solidFill", "srgbClr")?.attr("val")?.let { hexColor(it) }

    private fun readSlide(pkg: OoxmlPackage, path: String, slideW: Long, slideH: Long): Slide? {
        val root = pkg.xml(path) ?: return null
        val rels = pkg.rels(path)
        val layoutPath = rels.values.firstOrNull { it.contains("slideLayouts/") }
        val layout = placeholders(pkg, layoutPath)
        val master = placeholders(pkg, layoutPath?.let { lp -> pkg.rels(lp).values.firstOrNull { it.contains("slideMasters/") } })
        val shapes = ArrayList<SlideShape>()

        fun walk(tree: Element, transform: (Frame) -> Frame) {
            for (e in tree.children()) when (e.localName) {
                "sp" -> {
                    val ph = e.path("nvSpPr", "nvPr", "ph")
                    val type = ph?.attr("type") ?: if (ph != null) "body" else null
                    if (type in setOf("dt", "ftr", "sldNum")) continue
                    val own = frame(e.child("spPr"))
                    val f = own?.let(transform) ?: ph?.let { p ->
                        val idx = p.attr("idx")
                        (idx?.let { layout?.byIdx?.get(it) } ?: layout?.byType?.get(type)
                            ?: idx?.let { master?.byIdx?.get(it) } ?: master?.byType?.get(type)
                            ?: master?.byType?.get(if (type == "ctrTitle") "title" else "body"))
                    }
                    val title = type == "title" || type == "ctrTitle"
                    val defaultSize = when (type) {
                        "ctrTitle" -> 44f
                        "title" -> 36f
                        "subTitle" -> 24f
                        null -> 18f
                        else -> 22f
                    }
                    val autoBullet = ph != null && !title && type != "subTitle"
                    val paras = e.child("txBody")?.let { paragraphs(it, autoBullet) }.orEmpty()
                    val fill = hexColor(e.child("spPr")?.path("solidFill", "srgbClr")?.attr("val"))
                    if (paras.isEmpty() && fill == null) continue
                    val anchor = e.child("txBody")?.child("bodyPr")?.attr("anchor")
                    shapes += SlideShape(
                        f?.x, f?.y, f?.w, f?.h, paras, null, defaultSize, fill,
                        anchorMiddle = anchor == "ctr" || (anchor == null && (type == "ctrTitle" || type == "title")),
                    )
                }
                "pic" -> {
                    val id = e.descendants("blip").firstOrNull()?.attr("embed") ?: continue
                    val bytes = rels[id]?.takeIf { it.isNotEmpty() }?.let { pkg.bytes(it) } ?: continue
                    val f = frame(e.child("spPr"))?.let(transform)
                    shapes += SlideShape(f?.x, f?.y, f?.w, f?.h, image = bytes)
                }
                "graphicFrame" -> {
                    val tbl = e.descendants("tbl").firstOrNull() ?: continue
                    val xfrm = e.child("xfrm")
                    val f = xfrm?.let { x ->
                        val off = x.child("off"); val ext = x.child("ext")
                        Frame(off?.attr("x")?.toLongOrNull() ?: 0, off?.attr("y")?.toLongOrNull() ?: 0, ext?.attr("cx")?.toLongOrNull() ?: 0, ext?.attr("cy")?.toLongOrNull() ?: 0)
                    }?.let(transform)
                    val rows = tbl.children("tr").map { tr ->
                        Paragraph(listOf(TextRun(tr.children("tc").joinToString("   ") { tc -> tc.descendants("t").joinToString("") { it.textContent } })))
                    }
                    shapes += SlideShape(f?.x, f?.y, f?.w, f?.h, rows, defaultSizePt = 14f)
                }
                "grpSp" -> {
                    val x = e.path("grpSpPr", "xfrm")
                    val off = x?.child("off"); val ext = x?.child("ext"); val chOff = x?.child("chOff"); val chExt = x?.child("chExt")
                    val inner: (Frame) -> Frame = if (off != null && ext != null && chOff != null && chExt != null) {
                        val ox = off.attr("x")?.toLongOrNull() ?: 0; val oy = off.attr("y")?.toLongOrNull() ?: 0
                        val ew = ext.attr("cx")?.toDoubleOrNull() ?: 1.0; val eh = ext.attr("cy")?.toDoubleOrNull() ?: 1.0
                        val cxo = chOff.attr("x")?.toLongOrNull() ?: 0; val cyo = chOff.attr("y")?.toLongOrNull() ?: 0
                        val cw = (chExt.attr("cx")?.toDoubleOrNull() ?: ew).takeIf { it > 0 } ?: ew
                        val ch = (chExt.attr("cy")?.toDoubleOrNull() ?: eh).takeIf { it > 0 } ?: eh
                        val sx = ew / cw; val sy = eh / ch
                        { fr -> transform(Frame(ox + ((fr.x - cxo) * sx).toLong(), oy + ((fr.y - cyo) * sy).toLong(), (fr.w * sx).toLong(), (fr.h * sy).toLong())) }
                    } else transform
                    walk(e, inner)
                }
            }
        }
        root.path("cSld", "spTree")?.let { walk(it) { f -> f } }
        val bg = background(root) ?: layout?.background ?: master?.background
        return Slide(shapes, bg)
    }

    private fun paragraphs(txBody: Element, autoBullet: Boolean): List<Paragraph> {
        val out = ArrayList<Paragraph>()
        for (p in txBody.children("p")) {
            val pPr = p.child("pPr")
            val level = pPr?.attr("lvl")?.toIntOrNull() ?: 0
            val align = when (pPr?.attr("algn")) {
                "ctr" -> Align.CENTER
                "r" -> Align.RIGHT
                "just", "dist" -> Align.JUSTIFY
                else -> Align.LEFT
            }
            val runs = ArrayList<TextRun>()
            for (c in p.children()) when (c.localName) {
                "r", "fld" -> {
                    val rPr = c.child("rPr")
                    val text = c.child("t")?.textContent ?: ""
                    if (text.isEmpty()) continue
                    runs += TextRun(
                        text,
                        bold = rPr?.attr("b").let { it == "1" || it == "true" },
                        italic = rPr?.attr("i").let { it == "1" || it == "true" },
                        underline = rPr?.attr("u").let { it != null && it != "none" },
                        strike = rPr?.attr("strike").let { it != null && it != "noStrike" },
                        sizePt = rPr?.attr("sz")?.toFloatOrNull()?.div(100f),
                        color = hexColor(rPr?.path("solidFill", "srgbClr")?.attr("val")),
                    )
                }
                "br" -> runs += TextRun("\n")
            }
            val explicit = pPr?.child("buChar")?.attr("char")
            val numbered = pPr?.child("buAutoNum") != null
            val none = pPr?.child("buNone") != null
            val text = runs.joinToString("") { it.text }
            val bullet = when {
                text.isBlank() || none -> null
                numbered -> "${out.count { it.bullet?.endsWith('.') == true } + 1}."
                explicit != null -> "•"
                autoBullet -> "•"
                else -> null
            }
            out += Paragraph(runs, bullet = bullet, level = level, align = align)
        }
        while (out.isNotEmpty() && out.last().text.isBlank()) out.removeAt(out.size - 1)
        return out
    }
}
