package app.pliko.core.fs

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileOperationsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val src = LocalFileSource()
    private val ops = FileOperations(bufferSize = 7)

    private fun tree(): Pair<File, File> {
        val a = tmp.newFolder("a")
        File(a, "doc.txt").writeText("hello")
        File(a, "sub").mkdirs()
        File(a, "sub/inner.bin").writeBytes(ByteArray(1000) { it.toByte() })
        val b = tmp.newFolder("b")
        return a to b
    }

    @Test fun copyFolderRecursively() = runTest {
        val (a, b) = tree()
        val res = ops.copy(src, listOf(src.stat(a.path)!!), src, b.path, { ConflictChoice.SKIP })
        assertEquals(1, res.succeeded)
        assertEquals("hello", File(b, "a/doc.txt").readText())
        assertEquals(1000, File(b, "a/sub/inner.bin").length())
        assertTrue(File(a, "doc.txt").exists())
    }

    @Test fun moveDeletesSource() = runTest {
        val (a, b) = tree()
        ops.copy(src, listOf(src.stat(File(a, "doc.txt").path)!!), src, b.path, { ConflictChoice.SKIP }, deleteSource = true)
        assertFalse(File(a, "doc.txt").exists())
        assertEquals("hello", File(b, "doc.txt").readText())
    }

    @Test fun conflictKeepBoth() = runTest {
        val (a, b) = tree()
        File(b, "doc.txt").writeText("old")
        ops.copy(src, listOf(src.stat(File(a, "doc.txt").path)!!), src, b.path, { ConflictChoice.KEEP_BOTH })
        assertEquals("old", File(b, "doc.txt").readText())
        assertEquals("hello", File(b, "doc (1).txt").readText())
    }

    @Test fun conflictRenameToTypedName() = runTest {
        val (a, b) = tree()
        File(b, "doc.txt").writeText("old")
        ops.copy(src, listOf(src.stat(File(a, "doc.txt").path)!!), src, b.path, { ConflictChoice.KEEP_BOTH }, chosenName = { "notatka.txt" })
        assertEquals("old", File(b, "doc.txt").readText())
        assertEquals("hello", File(b, "notatka.txt").readText())
        // A typed name that is taken as well gets a number instead of overwriting.
        ops.copy(src, listOf(src.stat(File(a, "doc.txt").path)!!), src, b.path, { ConflictChoice.KEEP_BOTH }, chosenName = { "notatka.txt" })
        assertEquals("hello", File(b, "notatka (1).txt").readText())
    }

    @Test fun conflictReplaceAndSkip() = runTest {
        val (a, b) = tree()
        File(b, "doc.txt").writeText("old")
        val skip = ops.copy(src, listOf(src.stat(File(a, "doc.txt").path)!!), src, b.path, { ConflictChoice.SKIP })
        assertEquals(1, skip.skipped)
        assertEquals("old", File(b, "doc.txt").readText())
        ops.copy(src, listOf(src.stat(File(a, "doc.txt").path)!!), src, b.path, { ConflictChoice.REPLACE })
        assertEquals("hello", File(b, "doc.txt").readText())
    }

    @Test fun pasteIntoSameFolderMakesCopy() = runTest {
        val (a, _) = tree()
        ops.copy(src, listOf(src.stat(File(a, "doc.txt").path)!!), src, a.path, { error("should not ask") })
        assertEquals("hello", File(a, "doc (1).txt").readText())
    }

    @Test(expected = FileOperations.InvalidTargetException::class)
    fun cannotCopyIntoOwnSubfolder() = runTest {
        val (a, _) = tree()
        ops.copy(src, listOf(src.stat(a.path)!!), src, File(a, "sub").path, { ConflictChoice.SKIP })
    }

    @Test fun progressReachesTotal() = runTest {
        val (a, b) = tree()
        var last: Progress? = null
        ops.copy(src, listOf(src.stat(a.path)!!), src, b.path, { ConflictChoice.SKIP }, onProgress = { last = it })
        assertEquals(1005L, last!!.totalBytes)
        assertEquals(1005L, last!!.doneBytes)
        assertEquals(1, last!!.doneItems)
    }

    @Test fun renameAndDelete() = runTest {
        val (a, _) = tree()
        val renamed = src.rename(File(a, "doc.txt").path, "notatka.txt")
        assertEquals("notatka.txt", renamed.name)
        ops.delete(src, listOf(src.stat(File(a, "sub").path)!!))
        assertFalse(File(a, "sub").exists())
    }

    @Test fun listCountsChildren() {
        val (a, _) = tree()
        val sub = src.list(a.path).first { it.name == "sub" }
        assertEquals(1, sub.childCount)
    }
}
