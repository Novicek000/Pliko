package app.pliko.convert

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import app.pliko.core.office.Align
import app.pliko.core.office.Block
import app.pliko.core.office.DocxPage
import app.pliko.core.office.DocxReader
import app.pliko.core.office.DocxWriter
import app.pliko.core.office.EMU_PER_POINT
import app.pliko.core.office.OfficeImage
import app.pliko.core.office.Paragraph
import app.pliko.core.office.PptxReader
import app.pliko.core.office.PptxWriter
import app.pliko.core.office.Presentation
import app.pliko.core.office.Sheet
import app.pliko.core.office.SlideShape
import app.pliko.core.office.XlsxReader
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * Word / Excel / PowerPoint → PDF with Pliko's own simple renderer (text, formatting, lists,
 * tables, pictures; not the exact layout Office would produce), and PDF → Word (text) /
 * PowerPoint (pages as pictures).
 */
object OfficeConverter {
    private const val A4_W = 595
    private const val A4_H = 842
    private const val MARGIN = 50f

    fun toPdf(context: Context, input: File, output: File, isActive: () -> Boolean, onProgress: (Float) -> Unit) {
        val doc = PdfDocument()
        try {
            when (input.extension.lowercase()) {
                "docx" -> renderDocx(DocxReader.read(input), doc, isActive, onProgress)
                "xlsx" -> renderSheets(XlsxReader.read(input), doc, isActive, onProgress)
                "pptx" -> renderSlides(PptxReader.read(input), doc, isActive, onProgress)
                else -> error("unsupported: ${input.name}")
            }
            if (doc.pages.isEmpty()) Flow(doc).apply { newPage(); finish() }
            output.outputStream().use { doc.writeTo(it) }
        } catch (e: Throwable) {
            output.delete()
            throw e
        } finally {
            doc.close()
        }
    }

    // ------------------------------------------------------------ text flow on A4 pages

    private class Flow(val doc: PdfDocument, val pageW: Int = A4_W, val pageH: Int = A4_H) {
        var page: PdfDocument.Page? = null
        lateinit var canvas: Canvas
        var y = MARGIN
        var empty = true
        val left = MARGIN
        val width get() = pageW - 2 * MARGIN
        val bottom get() = pageH - MARGIN

        fun newPage() {
            page?.let { doc.finishPage(it) }
            val p = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, doc.pages.size + 1).create())
            page = p
            canvas = p.canvas
            y = MARGIN
            empty = true
        }

        fun ensure(h: Float) {
            if (page == null || (y + h > bottom && !empty)) newPage()
        }

        fun pageBreak() {
            if (page != null && !empty) newPage()
        }

        /** Draws [layout] at [x], continuing on the next pages when it does not fit. */
        fun draw(layout: StaticLayout, x: Float, extra: ((top: Float) -> Unit)? = null) {
            var line = 0
            var first = true
            while (line < layout.lineCount) {
                ensure(layout.getLineBottom(line).toFloat() - layout.getLineTop(line))
                val top = layout.getLineTop(line)
                var last = line
                while (last + 1 < layout.lineCount && y + (layout.getLineBottom(last + 1) - top) <= bottom) last++
                val h = (layout.getLineBottom(last) - top).toFloat()
                if (first) extra?.invoke(y)
                canvas.save()
                canvas.translate(x, y - top)
                canvas.clipRect(0f, top.toFloat(), layout.width.toFloat(), layout.getLineBottom(last).toFloat())
                layout.draw(canvas)
                canvas.restore()
                y += h
                empty = false
                first = false
                line = last + 1
                if (line < layout.lineCount) newPage()
            }
        }

        fun finish() {
            page?.let { doc.finishPage(it) }
            page = null
        }
    }

    private fun layout(text: CharSequence, paint: TextPaint, width: Int, align: Align = Align.LEFT): StaticLayout {
        val b = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(10))
            .setAlignment(
                when (align) {
                    Align.CENTER -> Layout.Alignment.ALIGN_CENTER
                    Align.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                    else -> Layout.Alignment.ALIGN_NORMAL
                },
            )
            .setLineSpacing(0f, 1.15f)
            .setIncludePad(false)
        if (align == Align.JUSTIFY && android.os.Build.VERSION.SDK_INT >= 26) b.setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD)
        return b.build()
    }

    private fun basePaint(sizePt: Float, color: Int = Color.BLACK) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePt
        this.color = color
        typeface = Typeface.SANS_SERIF
    }

    private fun headingSize(level: Int) = when (level) {
        1 -> 20f
        2 -> 16f
        3 -> 14f
        4, 5, 6 -> 12f
        else -> 11f
    }

    /** Runs of [p] as styled text; sizes are in points (= PDF units). */
    private fun spans(p: Paragraph, scale: Float = 1f, defaultColor: Int? = null, darkBackground: Boolean = false): CharSequence {
        val sb = SpannableStringBuilder()
        for (r in p.runs) {
            val start = sb.length
            sb.append(r.text.replace('\t', ' ').replace("\u000b", "\n"))
            val end = sb.length
            if (end == start) continue
            val style = when {
                (r.bold || p.heading > 0) && r.italic -> Typeface.BOLD_ITALIC
                r.bold || p.heading > 0 -> Typeface.BOLD
                r.italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            if (style != Typeface.NORMAL) sb.setSpan(StyleSpan(style), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (r.underline) sb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (r.strike) sb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            r.sizePt?.let { sb.setSpan(AbsoluteSizeSpan((it.coerceIn(4f, 96f) * scale).toInt().coerceAtLeast(1)), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            val c = r.color ?: defaultColor
            if (c != null) {
                var color = 0xFF000000.toInt() or c
                // White text on a white page would vanish.
                if (!darkBackground && luminance(color) > 0.85) color = Color.BLACK
                sb.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return sb
    }

    private fun luminance(c: Int) = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0

    private fun decode(bytes: ByteArray, maxEdge: Int = 1600): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / sample > maxEdge) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    // ------------------------------------------------------------ Word

    private fun renderDocx(blocks: List<Block>, doc: PdfDocument, isActive: () -> Boolean, onProgress: (Float) -> Unit) {
        val flow = Flow(doc)
        flow.newPage()
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.6f; color = 0xFF9E9E9E.toInt() }
        blocks.forEachIndexed { i, block ->
            if (!isActive()) throw CancellationException()
            when (block) {
                is Block.PageBreak -> flow.pageBreak()
                is Block.Para -> paragraph(flow, block.paragraph)
                is Block.Image -> {
                    val bmp = decode(block.bytes) ?: return@forEachIndexed
                    var w = if (block.widthEmu > 0) block.widthEmu / EMU_PER_POINT.toFloat() else bmp.width * 0.75f
                    var h = if (block.heightEmu > 0) block.heightEmu / EMU_PER_POINT.toFloat() else bmp.height * 0.75f
                    val maxW = flow.width
                    val maxH = flow.bottom - MARGIN
                    if (w > maxW) { h = h * maxW / w; w = maxW }
                    if (h > maxH) { w = w * maxH / h; h = maxH }
                    flow.ensure(h)
                    flow.canvas.drawBitmap(bmp, null, RectF(flow.left, flow.y, flow.left + w, flow.y + h), Paint(Paint.FILTER_BITMAP_FLAG))
                    bmp.recycle()
                    flow.y += h + 6f
                    flow.empty = false
                }
                is Block.Table -> {
                    val cols = block.rows.maxOfOrNull { it.size } ?: 0
                    if (cols == 0) return@forEachIndexed
                    val colW = flow.width / cols
                    val paint = basePaint(9.5f)
                    for (row in block.rows) {
                        val cells = (0 until cols).map { c ->
                            val paras = row.getOrNull(c).orEmpty()
                            val text = SpannableStringBuilder()
                            paras.forEachIndexed { pi, p ->
                                if (pi > 0) text.append('\n')
                                p.bullet?.let { text.append(it).append(' ') }
                                text.append(spans(p, 9.5f / 11f))
                            }
                            layout(text, paint, (colW - 8).toInt())
                        }
                        val h = (cells.maxOf { it.height } + 8f).coerceAtMost(flow.bottom - MARGIN)
                        flow.ensure(h)
                        cells.forEachIndexed { c, l ->
                            val x = flow.left + c * colW
                            flow.canvas.drawRect(x, flow.y, x + colW, flow.y + h, border)
                            flow.canvas.save()
                            flow.canvas.clipRect(x, flow.y, x + colW, flow.y + h)
                            flow.canvas.translate(x + 4f, flow.y + 4f)
                            l.draw(flow.canvas)
                            flow.canvas.restore()
                        }
                        flow.y += h
                        flow.empty = false
                    }
                    flow.y += 8f
                }
            }
            onProgress((i + 1f) / blocks.size)
        }
        flow.finish()
    }

    private fun paragraph(flow: Flow, p: Paragraph) {
        val size = headingSize(p.heading)
        val paint = basePaint(size)
        if (p.heading > 0) flow.y += if (flow.empty) 0f else size * 0.6f
        if (p.text.isBlank()) {
            flow.ensure(size)
            flow.y += size * 1.1f
            return
        }
        val indent = p.level * 18f + if (p.bullet != null) 18f else 0f
        val l = layout(spans(p), paint, (flow.width - indent).toInt(), p.align)
        flow.draw(l, flow.left + indent) { top ->
            p.bullet?.let { b -> flow.canvas.drawText(b, flow.left + p.level * 18f, top - l.getLineTop(0) + l.getLineBaseline(0), paint) }
        }
        flow.y += size * 0.5f
    }

    // ------------------------------------------------------------ Excel

    private fun renderSheets(sheets: List<Sheet>, doc: PdfDocument, isActive: () -> Boolean, onProgress: (Float) -> Unit) {
        val grid = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.4f; color = 0xFFBDBDBD.toInt() }
        val header = Paint().apply { color = 0xFFF1F3F4.toInt() }
        sheets.forEachIndexed { si, sheet ->
            if (sheet.rows.isEmpty()) return@forEachIndexed
            val cols = sheet.rows.maxOf { it.size }
            var font = 9f
            val measure = basePaint(font)
            val widths = FloatArray(cols) { c ->
                (sheet.rows.take(500).maxOfOrNull { measure.measureText(it.getOrElse(c) { "" }) } ?: 0f).plus(8f).coerceIn(24f, 200f)
            }
            val total = widths.sum()
            val landscape = total > A4_W - 2 * MARGIN
            val pageW = if (landscape) A4_H else A4_W
            val pageH = if (landscape) A4_W else A4_H
            val avail = pageW - 2 * MARGIN
            // Shrink the font a little before splitting the columns over several pages.
            val shrink = (avail / total).coerceIn(0.6f, 1f)
            font *= shrink
            for (i in widths.indices) widths[i] *= shrink
            val groups = ArrayList<IntRange>()
            var start = 0
            var acc = 0f
            for (c in 0 until cols) {
                if (acc + widths[c] > avail && c > start) { groups += start until c; start = c; acc = 0f }
                acc += widths[c]
            }
            groups += start until cols
            val paint = basePaint(font)
            val bold = basePaint(font).apply { typeface = Typeface.DEFAULT_BOLD }
            val rowH = font * 1.7f
            val flow = Flow(doc, pageW, pageH)
            for (g in groups) {
                flow.newPage()
                flow.canvas.drawText(sheet.name, flow.left, flow.y + 12f, basePaint(13f).apply { typeface = Typeface.DEFAULT_BOLD })
                flow.y += 22f
                sheet.rows.forEachIndexed { ri, row ->
                    if (!isActive()) throw CancellationException()
                    flow.ensure(rowH)
                    var x = flow.left
                    for (c in g) {
                        val w = widths[c]
                        if (ri == 0) flow.canvas.drawRect(x, flow.y, x + w, flow.y + rowH, header)
                        flow.canvas.drawRect(x, flow.y, x + w, flow.y + rowH, grid)
                        val text = row.getOrElse(c) { "" }
                        if (text.isNotEmpty()) {
                            val p = if (ri == 0) bold else paint
                            val shown = TextUtils.ellipsize(text.replace('\n', ' '), p, w - 6f, TextUtils.TruncateAt.END).toString()
                            val numeric = text.toDoubleOrNull() != null
                            val tx = if (numeric) x + w - 3f - p.measureText(shown) else x + 3f
                            flow.canvas.drawText(shown, tx, flow.y + rowH * 0.7f, p)
                        }
                        x += w
                    }
                    flow.y += rowH
                    flow.empty = false
                }
            }
            flow.finish()
            onProgress((si + 1f) / sheets.size)
        }
    }

    // ------------------------------------------------------------ PowerPoint

    private fun renderSlides(pres: Presentation, doc: PdfDocument, isActive: () -> Boolean, onProgress: (Float) -> Unit) {
        val pageW = 720
        val pageH = (pageW * pres.heightEmu / pres.widthEmu.coerceAtLeast(1)).toInt().coerceIn(100, 4000)
        val s = pageW / pres.widthEmu.toFloat()
        // Points on the slide → units on the page.
        val pt = s * EMU_PER_POINT
        pres.slides.forEachIndexed { i, slide ->
            if (!isActive()) throw CancellationException()
            val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, doc.pages.size + 1).create())
            val c = page.canvas
            val bg = slide.background?.let { 0xFF000000.toInt() or it } ?: Color.WHITE
            c.drawColor(bg)
            val dark = luminance(bg) < 0.45
            var cursor = pageH * 0.08f
            for (shape in slide.shapes) {
                val sx = shape.x; val sy = shape.y; val sw = shape.w; val sh = shape.h
                val rect = if (sx != null && sy != null && sw != null && sh != null && sw > 0) {
                    RectF(sx * s, sy * s, (sx + sw) * s, (sy + sh) * s)
                } else {
                    // No position: put it below the previous one.
                    RectF(pageW * 0.07f, cursor, pageW * 0.93f, cursor + pageH * 0.2f)
                }
                cursor = maxOf(cursor, rect.bottom + 6f)
                shape.fill?.let { f -> c.drawRect(rect, Paint().apply { color = 0xFF000000.toInt() or f }) }
                shape.image?.let { bytes ->
                    decode(bytes)?.let { bmp ->
                        c.drawBitmap(bmp, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
                        bmp.recycle()
                    }
                }
                if (shape.paragraphs.isNotEmpty()) slideText(c, shape, rect, pt, dark || (shape.fill?.let { luminance(0xFF000000.toInt() or it) < 0.45 } ?: false))
            }
            doc.finishPage(page)
            onProgress((i + 1f) / pres.slides.size)
        }
    }

    private fun slideText(c: Canvas, shape: SlideShape, rect: RectF, pt: Float, dark: Boolean) {
        val inset = 7.2f * pt
        val width = (rect.width() - 2 * inset).toInt().coerceAtLeast(20)
        val defaultColor = if (dark) 0xFFFFFF else 0x000000
        // Shrink text that does not fit, like PowerPoint's autofit.
        var scale = 1f
        var layouts: List<Pair<Paragraph, StaticLayout>>
        while (true) {
            layouts = shape.paragraphs.map { p ->
                val size = shape.defaultSizePt * pt * scale * (1f - 0.1f * p.level.coerceAtMost(4))
                val paint = basePaint(size, if (dark) Color.WHITE else Color.BLACK)
                val indent = (p.level * 24f + if (p.bullet != null) 20f else 0f) * pt * scale
                p to layout(spans(p, pt * scale, defaultColor, dark), paint, (width - indent).toInt(), p.align)
            }
            val total = layouts.sumOf { it.second.height.toDouble() }.toFloat() + layouts.size * 4f * pt * scale
            if (total <= rect.height() - 2 * inset || scale <= 0.5f) break
            scale -= 0.1f
        }
        val total = layouts.sumOf { it.second.height.toDouble() }.toFloat() + layouts.size * 4f * pt * scale
        var y = if (shape.anchorMiddle) rect.top + (rect.height() - total) / 2 else rect.top + inset
        for ((p, l) in layouts) {
            val indent = (p.level * 24f + if (p.bullet != null) 20f else 0f) * pt * scale
            p.bullet?.let { b ->
                val size = shape.defaultSizePt * pt * scale * (1f - 0.1f * p.level.coerceAtMost(4))
                c.drawText(b, rect.left + inset + p.level * 24f * pt * scale, y + l.getLineBaseline(0), basePaint(size, if (dark) Color.WHITE else Color.BLACK))
            }
            c.save()
            c.translate(rect.left + inset + indent, y)
            l.draw(c)
            c.restore()
            y += l.height + 4f * pt * scale
        }
    }

    // ------------------------------------------------------------ PDF → Word / PowerPoint

    /** The text of every page as editable paragraphs; pages without text (scans) as pictures. */
    fun pdfToDocx(context: Context, input: File, output: File, isActive: () -> Boolean, onProgress: (Float) -> Unit) {
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context.applicationContext)
        val pages = ArrayList<DocxPage>()
        try {
            com.tom_roush.pdfbox.pdmodel.PDDocument.load(input).use { pdf ->
                val count = pdf.numberOfPages
                val stripper = com.tom_roush.pdfbox.text.PDFTextStripper().apply {
                    sortByPosition = true
                    paragraphEnd = " "
                }
                ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    PdfRenderer(fd).use { renderer ->
                        for (i in 1..count) {
                            if (!isActive()) throw CancellationException()
                            stripper.startPage = i
                            stripper.endPage = i
                            val text = stripper.getText(pdf)
                            val paras = text.split(' ').map { para ->
                                para.lines().map { it.trim() }.filter { it.isNotEmpty() }.fold(StringBuilder()) { sb, line ->
                                    if (sb.isNotEmpty()) {
                                        // "po-\nłowa" → "połowa"
                                        if (sb.endsWith("-") && line.firstOrNull()?.isLowerCase() == true) sb.setLength(sb.length - 1) else sb.append(' ')
                                    }
                                    sb.append(line)
                                }.toString()
                            }.filter { it.isNotBlank() }
                            pages += if (paras.isEmpty()) DocxPage(emptyList(), renderPage(renderer, i - 1, 1240, jpeg = true)) else DocxPage(paras)
                            onProgress(i.toFloat() / count)
                        }
                    }
                }
            }
            output.outputStream().buffered().use { DocxWriter.write(it, pages) }
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    /** Every page as one slide picture; the slide has the first page's proportions. */
    fun pdfToPptx(input: File, output: File, isActive: () -> Boolean, onProgress: (Float) -> Unit) {
        try {
            ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    val count = renderer.pageCount
                    val (pw, ph) = renderer.openPage(0).use { it.width to it.height }
                    val cx = 12192000L
                    val cy = (cx * ph / pw.coerceAtLeast(1)).coerceIn(914400L, 51206400L)
                    val images = (0 until count).asSequence().map { i ->
                        if (!isActive()) throw CancellationException()
                        renderPage(renderer, i, 1920, jpeg = true).also { onProgress((i + 1f) / count) }
                    }
                    output.outputStream().buffered().use { PptxWriter.write(it, cx, cy, images) }
                }
            }
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    private fun renderPage(renderer: PdfRenderer, index: Int, longEdge: Int, jpeg: Boolean): OfficeImage =
        renderer.openPage(index).use { page ->
            val ratio = longEdge / maxOf(page.width, page.height).toFloat()
            val w = (page.width * ratio).toInt().coerceAtLeast(1)
            val h = (page.height * ratio).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val bytes = ByteArrayOutputStream().also { bmp.compress(if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 88, it) }.toByteArray()
            bmp.recycle()
            OfficeImage(bytes, w, h)
        }
}
