package app.pliko.core.vault

import app.pliko.core.trash.Trash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TrashTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun moveRestorePurge() {
        val volume = tmp.newFolder("sdcard")
        val trash = Trash(File(tmp.root, "trash.json"), { volume.absolutePath })
        val f = File(volume, "Docs/a.txt").apply { parentFile.mkdirs(); writeText("x") }
        assertTrue(trash.moveToTrash(f))
        assertFalse(f.exists())
        assertEquals(1, trash.list().size)
        val restored = trash.restore(trash.list().first())!!
        assertEquals(f.absolutePath, restored.absolutePath)
        assertEquals("x", f.readText())

        assertTrue(trash.moveToTrash(f))
        File(volume, "Docs/a.txt").writeText("new")
        val r2 = trash.restore(trash.list().first())!!
        assertEquals("a (1).txt", r2.name)

        val dir = File(volume, "Folder").apply { mkdirs(); File(this, "b").writeText("b") }
        assertTrue(trash.moveToTrash(dir))
        val reloaded = Trash(File(tmp.root, "trash.json"), { volume.absolutePath })
        assertEquals(1, reloaded.list().size)
        assertEquals(30, reloaded.daysLeft(reloaded.list().first()))
        assertEquals(1, reloaded.purgeExpired(System.currentTimeMillis() + 31L * 24 * 3600 * 1000))
        assertTrue(reloaded.list().isEmpty())
        assertFalse(File(volume, Trash.TRASH_DIR).listFiles()!!.any { it.isDirectory })
    }

    @Test fun emptyRightAwayThenDeleteInBackground() {
        val volume = tmp.newFolder("sd2")
        val trash = Trash(File(tmp.root, "trash2.json"), { volume.absolutePath })
        val dir = File(volume, "Big").apply { mkdirs() }
        repeat(250) { File(dir, "f$it").writeText("x") }
        assertTrue(trash.moveToTrash(dir))
        assertTrue(trash.moveToTrash(File(volume, "one.txt").apply { writeText("1") }))
        val pending = trash.detachAll()
        assertTrue(trash.list().isEmpty())
        assertEquals(2, pending.size)
        assertEquals(2, Trash.pendingPurge(listOf(volume.absolutePath)).size)
        val total = Trash.countEntries(pending)
        assertEquals(252, total)
        var last = 0
        Trash.deleteDetached(pending, total) { done, _ -> last = done }
        assertEquals(total, last)
        assertTrue(Trash.pendingPurge(listOf(volume.absolutePath)).isEmpty())
        assertFalse(File(volume, Trash.TRASH_DIR + "/" + Trash.PURGE_DIR).exists())
    }
}
