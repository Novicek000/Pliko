package app.pliko.core.fs

import java.io.EOFException
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream

object StreamUtils {
    fun skipFully(input: InputStream, count: Long) {
        var left = count
        val scratch = ByteArray(64 * 1024)
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped > 0) {
                left -= skipped
                continue
            }
            val read = input.read(scratch, 0, minOf(scratch.size.toLong(), left).toInt())
            if (read < 0) throw EOFException("Unexpected end of stream")
            left -= read
        }
    }

    /** Wraps a stream so that [onClose] runs exactly once after the stream is closed. */
    fun onClose(input: InputStream, onClose: () -> Unit): InputStream = object : FilterInputStream(input) {
        private var closed = false
        override fun close() {
            if (closed) return
            closed = true
            try {
                super.close()
            } finally {
                onClose()
            }
        }
    }

    fun onClose(output: OutputStream, onClose: () -> Unit): OutputStream = object : FilterOutputStream(output) {
        private var closed = false
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        override fun close() {
            if (closed) return
            closed = true
            try {
                super.close()
            } finally {
                onClose()
            }
        }
    }

    /** An InputStream that reads at most [limit] bytes from [input] (does not close it). */
    fun limit(input: InputStream, limit: Long): InputStream = object : InputStream() {
        var left = limit
        override fun read(): Int {
            if (left <= 0) return -1
            val r = input.read()
            if (r >= 0) left--
            return r
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val r = input.read(b, off, minOf(len.toLong(), left).toInt())
            if (r > 0) left -= r
            return r
        }
    }
}
