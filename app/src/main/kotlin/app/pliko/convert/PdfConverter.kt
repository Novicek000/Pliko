package app.pliko.convert

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream

/** PDF pages → JPG / PNG images, and a text file → PDF. */
object PdfConverter {
    /** Renders every page at about 150 dpi into [outDir] as "<base>-1.jpg", "<base>-2.jpg"... */
    fun toImages(input: File, outDir: File, base: String, target: ConvertTarget, quality: Int, isActive: () -> Boolean, onProgress: (Float) -> Unit): List<File> {
        val out = mutableListOf<File>()
        ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                val count = pdf.pageCount
                val digits = count.toString().length
                for (i in 0 until count) {
                    if (!isActive()) throw kotlinx.coroutines.CancellationException()
                    pdf.openPage(i).use { page ->
                        val scale = 150f / 72f
                        var w = (page.width * scale).toInt().coerceAtLeast(1)
                        var h = (page.height * scale).toInt().coerceAtLeast(1)
                        val edge = maxOf(w, h)
                        if (edge > 4096) { w = w * 4096 / edge; h = h * 4096 / edge }
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val f = File(outDir, "$base-${(i + 1).toString().padStart(digits, '0')}.${target.extension}")
                        try {
                            ImageConverter.write(bmp, f, target, quality)
                        } finally {
                            bmp.recycle()
                        }
                        out += f
                    }
                    onProgress((i + 1f) / count)
                }
            }
        }
        return out
    }

    /** Plain text on A4 pages, 11 pt, with margins; long lines wrap. */
    fun textToPdf(input: File, output: File, isActive: () -> Boolean, onProgress: (Float) -> Unit) {
        val text = input.readText()
        val pageW = 595
        val pageH = 842
        val margin = 48
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 11f; color = Color.BLACK }
        val width = pageW - 2 * margin
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .build()
        val doc = PdfDocument()
        try {
            var line = 0
            var pageNo = 1
            val usable = pageH - 2 * margin
            while (line < layout.lineCount || pageNo == 1) {
                if (!isActive()) throw kotlinx.coroutines.CancellationException()
                val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
                if (layout.lineCount > 0) {
                    val top = layout.getLineTop(line)
                    var last = line
                    while (last + 1 < layout.lineCount && layout.getLineBottom(last + 1) - top <= usable) last++
                    val c = page.canvas
                    c.save()
                    c.translate(margin.toFloat(), (margin - top).toFloat())
                    c.clipRect(0, top, width, layout.getLineBottom(last))
                    layout.draw(c)
                    c.restore()
                    line = last + 1
                }
                doc.finishPage(page)
                pageNo++
                onProgress(if (layout.lineCount == 0) 1f else line.toFloat() / layout.lineCount)
                if (layout.lineCount == 0) break
            }
            FileOutputStream(output).use { doc.writeTo(it) }
        } catch (e: Throwable) {
            output.delete()
            throw e
        } finally {
            doc.close()
        }
    }
}
