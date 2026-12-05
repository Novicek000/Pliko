package app.pliko.core.cache

import app.pliko.core.cache.CacheCleaner.Companion.DAY
import app.pliko.core.cache.CacheCleaner.Companion.HOUR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CacheCleanerTest {
    private val now = 1_800_000_000_000L

    private fun file(dir: File, path: String, ageMs: Long, size: Int = 10): File =
        File(dir, path).apply { parentFile.mkdirs(); writeBytes(ByteArray(size)); setLastModified(now - ageMs) }

    @Test
    fun deletesOldFilesKeepsNewAndSkipped() {
        val dir = Files.createTempDirectory("cache").toFile()
        val old = file(dir, "open/abc/doc.txt", 4 * DAY)
        val fresh = file(dir, "open/def/new.txt", 2 * DAY)
        val image = file(dir, "image_cache/x", 30 * DAY)
        val vault = file(dir, "vault-open/secret.jpg", 2 * HOUR)
        val vaultNew = file(dir, "vault-open/now.jpg", 10 * 60 * 1000)
        val r = CacheCleaner().clean(listOf(dir), now)
        assertFalse(old.exists())
        assertFalse(File(dir, "open/abc").exists()) // empty folder removed
        assertTrue(fresh.exists())
        assertTrue(image.exists())
        assertFalse(vault.exists())
        assertTrue(vaultNew.exists())
        assertEquals(2, r.deletedFiles)
        assertTrue(dir.exists())
    }

    @Test
    fun trimsToSizeOldestFirstButNeverNewFiles() {
        val dir = Files.createTempDirectory("cache").toFile()
        val a = file(dir, "upload/a", 2 * DAY, 600)
        val b = file(dir, "upload/b", 1 * DAY, 600)
        val c = file(dir, "upload/c", 10 * 60 * 1000, 600)
        val r = CacheCleaner(maxTotalBytes = 1000).clean(listOf(dir), now)
        assertFalse(a.exists())
        assertFalse(b.exists())
        assertTrue(c.exists())
        assertEquals(600, r.remainingBytes)
    }
}
