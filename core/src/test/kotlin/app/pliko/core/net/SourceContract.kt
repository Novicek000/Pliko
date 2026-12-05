package app.pliko.core.net

import app.pliko.core.fs.ConflictChoice
import app.pliko.core.fs.FileOperations
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.LocalFileSource
import app.pliko.core.fs.PathUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import kotlin.random.Random

/** Behaviour every writable FileSource must have. [base] is an empty folder inside the source. */
object SourceContract {
    fun run(source: FileSource, base: String, scratch: File) {
        val data = Random(42).nextBytes(300_000)
        val dir = PathUtils.join(base, "Folder ąę")
        source.createDirectory(dir)
        assertTrue(source.stat(dir)!!.isDirectory)

        val file = PathUtils.join(dir, "plik zażółć.bin")
        source.openOutput(file).use { it.write(data) }
        val st = source.stat(file)
        assertNotNull(st)
        assertEquals(data.size.toLong(), st!!.size)
        assertFalse(st.isDirectory)

        assertArrayEquals(data, source.openInput(file).use { it.readBytes() })
        assertArrayEquals(data.copyOfRange(123_456, data.size), source.openInput(file, 123_456).use { it.readBytes() })

        val listing = source.list(dir)
        assertEquals(listOf("plik zażółć.bin"), listing.map { it.name })
        assertEquals(file, listing.first().path)

        source.createFile(PathUtils.join(dir, "empty.txt"))
        assertEquals(0L, source.stat(PathUtils.join(dir, "empty.txt"))!!.size)

        val renamed = source.rename(file, "renamed.bin")
        assertEquals("renamed.bin", renamed.name)
        assertNull(source.stat(file))

        val sub = PathUtils.join(dir, "sub")
        source.createDirectory(sub)
        assertTrue(source.moveWithin(renamed.path, sub, "moved.bin"))
        assertArrayEquals(data, source.openInput(PathUtils.join(sub, "moved.bin")).use { it.readBytes() })

        // Copy across sources (to local and back) with the real FileOperations.
        val local = LocalFileSource("test-local")
        scratch.mkdirs()
        runBlocking {
            val r = FileOperations().copy(source, listOf(source.stat(dir)!!), local, scratch.absolutePath, { ConflictChoice.KEEP_BOTH })
            assertEquals(1, r.succeeded)
        }
        val copied = File(scratch, "Folder ąę/sub/moved.bin")
        assertArrayEquals(data, copied.readBytes())
        runBlocking {
            val r = FileOperations().copy(local, listOf(local.stat(File(scratch, "Folder ąę").absolutePath)!!), source, base, { ConflictChoice.KEEP_BOTH })
            assertEquals(1, r.succeeded)
        }
        assertNotNull(source.stat(PathUtils.join(base, "Folder ąę (1)/sub/moved.bin")))

        source.delete(dir)
        assertNull(source.stat(dir))
        source.delete(PathUtils.join(base, "Folder ąę (1)"))
        assertTrue(source.list(base).isEmpty())
    }
}
