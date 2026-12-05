package app.pliko.core.archive

import app.pliko.core.fs.LocalFileSource
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Writes a sample ISO to $PLIKO_ISO_OUT so external tools can validate it (skipped otherwise). */
class IsoExportTest {
    @Test
    fun export() {
        val out = System.getenv("PLIKO_ISO_OUT") ?: ""
        assumeTrue(out.isNotEmpty())
        val root = Files.createTempDirectory("isoexp").toFile()
        File(root, "Dokumenty/Głęboko/Bardzo").mkdirs()
        File(root, "Dokumenty/Głęboko/Bardzo/plik ż.txt").writeText("zażółć")
        File(root, "Dokumenty/raport końcowy 2024.pdf").writeBytes(ByteArray(5000) { it.toByte() })
        File(root, "pusty.txt").writeText("")
        repeat(60) { File(root, "Dokumenty/plik numer $it z długą nazwą.txt").writeText("x$it") }
        val local = LocalFileSource()
        runBlocking { ArchiveTools.create(ArchiveFormat.ISO, local, root.listFiles()!!.map { local.stat(it.path)!! }, File(out), null) }
    }
}
