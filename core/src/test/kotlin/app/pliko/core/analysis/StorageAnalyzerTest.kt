package app.pliko.core.analysis

import app.pliko.core.fs.LocalFileSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StorageAnalyzerTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun sizesAndDuplicates() = runBlocking {
        val root = tmp.newFolder("root")
        val big = ByteArray(200_000) { (it % 251).toByte() }
        File(root, "A").mkdirs(); File(root, "B/C").mkdirs()
        File(root, "A/film.mp4").writeBytes(big)
        File(root, "B/C/kopia.mp4").writeBytes(big)
        File(root, "B/inny.mp4").writeBytes(big.copyOf().also { it[150_000] = 9 })
        File(root, "B/x.txt").writeText("hello")
        val an = StorageAnalyzer()
        val report = an.scan(LocalFileSource(), root.path)
        assertEquals(4, report.fileCount)
        assertEquals(600_005L, report.totalSize)
        assertEquals(listOf("B", "A"), report.topFolders.map { it.name })
        assertEquals(400_005L, report.topFolders.first().size)
        val dups = an.duplicates(LocalFileSource(), report.allFiles)
        assertEquals(1, dups.size)
        assertEquals(setOf("film.mp4", "kopia.mp4"), dups.first().files.map { it.name }.toSet())
        assertEquals(200_000L, dups.first().wasted)
    }
}
