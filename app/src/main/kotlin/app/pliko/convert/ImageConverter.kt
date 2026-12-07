package app.pliko.convert

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Build
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/** Image → JPG / PNG / WEBP / BMP / HEIC, and images → one PDF. Uses only Android's own codecs. */
object ImageConverter {
    /** Largest edge decoded; bigger photos are scaled down so they fit in memory. */
    private const val MAX_EDGE = 8192

    class UnsupportedException(message: String) : IOException(message)

    fun decode(file: File, maxEdge: Int = MAX_EDGE): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val edge = maxOf(w, h)
                if (edge > maxEdge) decoder.setTargetSize(maxOf(1, w * maxEdge / edge), maxOf(1, h * maxEdge / edge))
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxEdge) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw UnsupportedException("Cannot read image")
        // BitmapFactory ignores EXIF rotation (ImageDecoder applies it).
        val rotation = runCatching {
            when (android.media.ExifInterface(file.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (rotation == 0f) return bmp
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation) }, true)
    }

    fun convert(input: File, output: File, target: ConvertTarget, quality: Int) {
        val bmp = decode(input)
        try {
            write(bmp, output, target, quality)
        } catch (e: Throwable) {
            output.delete()
            throw e
        } finally {
            bmp.recycle()
        }
    }

    fun write(bmp: Bitmap, output: File, target: ConvertTarget, quality: Int) {
        when (target) {
            ConvertTarget.JPG -> stream(output) { flatten(bmp).let { flat -> flat.compress(Bitmap.CompressFormat.JPEG, quality, it); if (flat !== bmp) flat.recycle() } }
            ConvertTarget.PNG -> stream(output) { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            ConvertTarget.WEBP -> stream(output) {
                if (Build.VERSION.SDK_INT >= 30) {
                    bmp.compress(if (quality >= 100) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY, quality, it)
                } else {
                    @Suppress("DEPRECATION")
                    bmp.compress(Bitmap.CompressFormat.WEBP, quality, it)
                }
            }
            ConvertTarget.BMP -> stream(output) { writeBmp(bmp, it) }
            ConvertTarget.HEIC -> writeHeic(bmp, output, quality)
            else -> error("not an image format: $target")
        }
    }

    /** JPG has no transparency: transparent parts become white instead of black. */
    private fun flatten(bmp: Bitmap): Bitmap {
        if (!bmp.hasAlpha()) return bmp
        val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
        return out
    }

    private fun stream(output: File, write: (OutputStream) -> Unit) {
        BufferedOutputStream(FileOutputStream(output), 256 * 1024).use(write)
    }

    /** 24-bit uncompressed BMP, rows bottom-up and padded to 4 bytes. */
    internal fun writeBmp(bmp: Bitmap, out: OutputStream) {
        val w = bmp.width
        val h = bmp.height
        val rowSize = (w * 3 + 3) / 4 * 4
        val dataSize = rowSize * h
        val header = java.nio.ByteBuffer.allocate(54).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put('B'.code.toByte()); put('M'.code.toByte())
            putInt(54 + dataSize); putInt(0); putInt(54)
            putInt(40); putInt(w); putInt(h); putShort(1); putShort(24); putInt(0); putInt(dataSize)
            putInt(2835); putInt(2835); putInt(0); putInt(0)
        }
        out.write(header.array())
        val pixels = IntArray(w)
        val row = ByteArray(rowSize)
        for (y in h - 1 downTo 0) {
            bmp.getPixels(pixels, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val c = pixels[x]
                val a = Color.alpha(c)
                // Transparent pixels on white, like JPG.
                fun ch(v: Int) = (v * a + 255 * (255 - a)) / 255
                row[x * 3] = ch(Color.blue(c)).toByte()
                row[x * 3 + 1] = ch(Color.green(c)).toByte()
                row[x * 3 + 2] = ch(Color.red(c)).toByte()
            }
            out.write(row)
        }
    }

    private fun writeHeic(bmp: Bitmap, output: File, quality: Int) {
        if (Build.VERSION.SDK_INT < 28) throw UnsupportedException("HEIC needs Android 9")
        val src = if (bmp.config == Bitmap.Config.ARGB_8888) bmp else bmp.copy(Bitmap.Config.ARGB_8888, false)
        try {
            heif(src, output, quality)
        } catch (e: UnsupportedException) {
            throw e
        } catch (e: Exception) {
            output.delete()
            // No HEVC encoder on this phone (or it refused the size).
            throw UnsupportedException("HEIC: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            if (src !== bmp) src.recycle()
        }
    }

    @androidx.annotation.RequiresApi(28)
    private fun heif(src: Bitmap, output: File, quality: Int) {
            val writer = androidx.heifwriter.HeifWriter.Builder(output.path, src.width, src.height, androidx.heifwriter.HeifWriter.INPUT_MODE_BITMAP)
                .setQuality(quality.coerceIn(1, 100))
                .setMaxImages(1)
                .build()
            writer.use {
                it.start()
                it.addBitmap(src)
                it.stop(60_000)
            }
    }

    /** Puts every image on its own A4 page (portrait or landscape to match the image). */
    fun toPdf(inputs: List<File>, output: File, onEach: (Int) -> Unit) {
        val doc = PdfDocument()
        try {
            inputs.forEachIndexed { i, f ->
                val bmp = decode(f, maxEdge = 2480)
                try {
                    val landscape = bmp.width > bmp.height
                    val pw = if (landscape) 842 else 595
                    val ph = if (landscape) 595 else 842
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, i + 1).create())
                    val margin = 24f
                    val scale = minOf((pw - 2 * margin) / bmp.width, (ph - 2 * margin) / bmp.height)
                    val dw = bmp.width * scale
                    val dh = bmp.height * scale
                    val m = Matrix().apply { postScale(scale, scale); postTranslate((pw - dw) / 2, (ph - dh) / 2) }
                    page.canvas.drawColor(Color.WHITE)
                    page.canvas.drawBitmap(bmp, m, Paint(Paint.FILTER_BITMAP_FLAG))
                    doc.finishPage(page)
                } finally {
                    bmp.recycle()
                }
                onEach(i + 1)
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
