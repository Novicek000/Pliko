package app.pliko.core.sync

import app.pliko.core.fs.LocalFileSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SyncEngineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val src = LocalFileSource()
    private val engine = SyncEngine()

    private fun write(f: File, text: String, time: Long) {
        f.parentFile.mkdirs()
        f.writeText(text)
        f.setLastModified(time)
    }

    @Test fun twoWay() = runBlocking {
        val a = tmp.newFolder("phone")
        val b = tmp.newFolder("server")
        write(File(a, "x/one.txt"), "1", 1_000_000)
        write(File(b, "two.txt"), "2", 1_000_000)
        var res = engine.sync(src, a.path, src, b.path, SyncMode.TWO_WAY, null)
        assertEquals("1", File(b, "x/one.txt").readText())
        assertEquals("2", File(a, "two.txt").readText())
        assertTrue(res.stats.errors.isEmpty())

        // Nothing changed -> nothing copied.
        res = engine.sync(src, a.path, src, b.path, SyncMode.TWO_WAY, res.snapshot)
        assertEquals(0, res.stats.uploaded + res.stats.downloaded)

        // Delete on phone, edit on server.
        File(a, "x/one.txt").delete()
        write(File(b, "two.txt"), "2b", 2_000_000)
        res = engine.sync(src, a.path, src, b.path, SyncMode.TWO_WAY, res.snapshot)
        assertFalse(File(b, "x/one.txt").exists())
        assertEquals("2b", File(a, "two.txt").readText())

        // Conflict: both edited, phone newer.
        write(File(a, "two.txt"), "phone", 5_000_000)
        write(File(b, "two.txt"), "server!", 4_000_000)
        res = engine.sync(src, a.path, src, b.path, SyncMode.TWO_WAY, res.snapshot)
        assertEquals(1, res.stats.conflicts)
        assertEquals("phone", File(b, "two.txt").readText())
        assertEquals("server!", File(a, "two (konflikt).txt").readText())
    }

    @Test fun uploadMirror() = runBlocking {
        val a = tmp.newFolder("phone")
        val b = tmp.newFolder("server")
        write(File(a, "p.jpg"), "img", 1_000_000)
        write(File(b, "old.jpg"), "old", 1_000_000)
        var res = engine.sync(src, a.path, src, b.path, SyncMode.UPLOAD, null, deleteExtras = false)
        assertTrue(File(b, "p.jpg").exists())
        assertTrue(File(b, "old.jpg").exists())
        assertFalse(File(a, "old.jpg").exists())
        res = engine.sync(src, a.path, src, b.path, SyncMode.UPLOAD, res.snapshot, deleteExtras = true)
        assertFalse(File(b, "old.jpg").exists())
        write(File(a, "p.jpg"), "img2", 2_000_000)
        res = engine.sync(src, a.path, src, b.path, SyncMode.UPLOAD, res.snapshot)
        assertEquals("img2", File(b, "p.jpg").readText())
        assertEquals(1, res.stats.uploaded)
    }
}
