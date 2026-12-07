package app.pliko.core.archive

import app.pliko.core.fs.ConflictChoice
import app.pliko.core.fs.LocalFileSource
import app.pliko.core.fs.PasswordRequiredException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlin.random.Random

class ArchiveTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalFileSource()
    private val big = Random(1).nextBytes(500_000)

    private fun sampleTree(): File {
        val root = tmp.newFolder("src")
        File(root, "Zdjęcia/2024").mkdirs()
        File(root, "Zdjęcia/2024/foto ą.bin").writeBytes(big)
        File(root, "Zdjęcia/opis.txt").writeText("Opis zażółć gęślą jaźń")
        File(root, "pusty").mkdirs()
        File(root, "notatka.txt").writeText("hello")
        return root
    }

    private fun roundTrip(format: ArchiveFormat, password: String?) {
        val root = sampleTree()
        val out = File(tmp.root, "out." + format.extension)
        val items = listOf(local.stat(File(root, "Zdjęcia").path)!!, local.stat(File(root, "pusty").path)!!, local.stat(File(root, "notatka.txt").path)!!)
        runBlocking { ArchiveTools.create(format, local, items, out, password) }
        assertTrue(out.length() > 0)

        if (password != null) {
            try {
                Archives.open(out, out.name, null).use { r -> r.items.filter { !it.isDirectory }.forEach { r.open(it).use { s -> s.readBytes() } } }
                fail("expected password prompt for $format")
            } catch (e: PasswordRequiredException) {
                assertTrue(!e.wrongPassword)
            }
            try {
                Archives.open(out, out.name, "zle-haslo").use { r -> r.items.filter { !it.isDirectory }.forEach { r.open(it).use { s -> s.readBytes() } } }
                fail("expected wrong password for $format")
            } catch (e: PasswordRequiredException) {
                assertTrue(e.wrongPassword)
            }
        }

        Archives.open(out, out.name, password).use { reader ->
            val src = ArchiveFileSource("a", reader)
            assertEquals(setOf("Zdjęcia", "pusty", "notatka.txt"), src.list("/").map { it.name }.toSet())
            assertArrayEquals(big, src.openInput("/Zdjęcia/2024/foto ą.bin").use { it.readBytes() })
            assertEquals("Opis zażółć gęślą jaźń", src.openInput("/Zdjęcia/opis.txt").use { String(it.readBytes()) })

            val dest = tmp.newFolder("dest-$format")
            runBlocking {
                val r = ArchiveTools.extract(reader, null, local, dest.path, { ConflictChoice.KEEP_BOTH })
                assertTrue(r.failed.toString(), r.failed.isEmpty())
            }
            assertArrayEquals(big, File(dest, "Zdjęcia/2024/foto ą.bin").readBytes())
            assertTrue(File(dest, "pusty").isDirectory)
            // Selected subfolder only, twice -> second lands as "2024 (1)".
            runBlocking {
                ArchiveTools.extract(reader, listOf("/Zdjęcia/2024"), local, dest.path, { ConflictChoice.KEEP_BOTH })
                ArchiveTools.extract(reader, listOf("/Zdjęcia/2024"), local, dest.path, { ConflictChoice.KEEP_BOTH })
            }
            assertArrayEquals(big, File(dest, "2024/foto ą.bin").readBytes())
            assertArrayEquals(big, File(dest, "2024 (1)/foto ą.bin").readBytes())
        }
    }

    @Test fun zip() = roundTrip(ArchiveFormat.ZIP, null)
    @Test fun zipAes() = roundTrip(ArchiveFormat.ZIP, "tajne hasło")
    @Test fun sevenZ() = roundTrip(ArchiveFormat.SEVEN_Z, null)
    @Test fun sevenZAes() = roundTrip(ArchiveFormat.SEVEN_Z, "tajne hasło")
    @Test fun tar() = roundTrip(ArchiveFormat.TAR, null)
    @Test fun tarGz() = roundTrip(ArchiveFormat.TAR_GZ, null)
    @Test fun tarXz() = roundTrip(ArchiveFormat.TAR_XZ, null)
    @Test fun iso() = roundTrip(ArchiveFormat.ISO, null)

    @Test fun isoLongAndDuplicateNames() {
        val root = tmp.newFolder("long")
        val longName = "Bardzo długa nazwa pliku z polskimi znakami ąęśćżźół i spacjami, która ma ponad sześćdziesiąt cztery znaki.txt"
        File(root, longName).writeText("a")
        File(root, "raport-2024-final.txt").writeText("b")
        File(root, "raport-2024-final.TXT").writeText("c")
        val out = File(tmp.root, "long.iso")
        val items = root.listFiles()!!.map { local.stat(it.path)!! }
        runBlocking { ArchiveTools.create(ArchiveFormat.ISO, local, items, out, null) }
        Archives.open(out).use { r ->
            val names = r.items.map { it.path.trim('/') }
            assertEquals(names.toString(), 3, names.toSet().size)
            assertTrue(names.toString(), names.any { it.startsWith("Bardzo długa nazwa") && it.endsWith(".txt") })
            assertTrue(names.toString(), names.any { it.equals("raport-2024-final.txt", ignoreCase = true) })
        }
    }

    @Test fun plainGzip() {
        val f = File(tmp.root, "dane.bin.gz")
        GZIPOutputStream(f.outputStream()).use { it.write(big) }
        Archives.open(f).use { r ->
            assertEquals(listOf("/dane.bin"), r.items.map { it.path })
            assertEquals(big.size.toLong(), r.items.first().size)
            assertArrayEquals(big, r.open(r.items.first()).use { it.readBytes() })
        }
    }

    @Test fun tarballNamedGz() {
        val root = sampleTree()
        val out = File(tmp.root, "backup.tar.gz")
        runBlocking { ArchiveTools.create(ArchiveFormat.TAR_GZ, local, listOf(local.stat(File(root, "notatka.txt").path)!!), out, null) }
        val renamed = File(tmp.root, "backup.gz").also { out.renameTo(it) }
        Archives.open(renamed).use { assertEquals(listOf("/notatka.txt"), it.items.map { i -> i.path }) }
    }

    private fun resource(name: String): File {
        val f = File(tmp.root, name)
        javaClass.getResourceAsStream("/archives/$name")!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        return f
    }

    @Test fun isoJoliet() {
        Archives.open(resource("test.iso")).use { r ->
            val src = ArchiveFileSource("iso", r)
            assertEquals(setOf("Folder", "README.txt"), src.list("/").map { it.name }.toSet())
            assertEquals(listOf("plik zażółć.txt"), src.list("/Folder").map { it.name })
            assertEquals("Zawartosc pliku ISO\n".repeat(200), src.openInput("/Folder/plik zażółć.txt").use { String(it.readBytes()) })
            assertEquals("hello", src.openInput("/README.txt").use { String(it.readBytes()) })
        }
    }

    @Test fun isoRockRidge() {
        Archives.open(resource("rockridge.iso")).use { r ->
            assertEquals(listOf("/long name file.txt"), r.items.map { it.path })
        }
    }

    @Test fun verifyAcceptsEveryCreatedFormat() = runBlocking {
        val root = sampleTree()
        val items = listOf(local.stat(File(root, "Zdjęcia").path)!!, local.stat(File(root, "pusty").path)!!, local.stat(File(root, "notatka.txt").path)!!)
        for (format in ArchiveFormat.entries.filter { it.canCreate }) {
            for (pw in listOfNotNull(null, "hasło".takeIf { format.canEncrypt })) {
                val out = File(tmp.root, "v-${format.name}-${pw != null}." + format.extension)
                ArchiveTools.create(format, local, items, out, pw)
                var last = 0L
                ArchiveTools.verify(out, out.name, pw, local, items) { last = it.doneBytes }
                assertEquals("$format", big.size + "Opis zażółć gęślą jaźń".toByteArray().size + 5L, last)
            }
        }
    }

    @Test fun verifyRejectsBrokenArchive() = runBlocking {
        val root = sampleTree()
        val items = listOf(local.stat(File(root, "Zdjęcia").path)!!, local.stat(File(root, "notatka.txt").path)!!)
        val out = File(tmp.root, "broken.zip")
        ArchiveTools.create(ArchiveFormat.ZIP, local, items, out, null)
        // Damage the middle of the big entry's data.
        val bytes = out.readBytes()
        for (i in bytes.size / 2 until bytes.size / 2 + 64) bytes[i] = (bytes[i].toInt() xor 0x5A).toByte()
        out.writeBytes(bytes)
        try {
            ArchiveTools.verify(out, out.name, null, local, items)
            fail("damaged archive passed the test")
        } catch (e: ArchiveTools.ArchiveTestException) {
        }
        // An extra source file that is not in the archive also fails.
        val good = File(tmp.root, "good.zip")
        ArchiveTools.create(ArchiveFormat.ZIP, local, items, good, null)
        File(root, "nowy.txt").writeText("x")
        try {
            ArchiveTools.verify(good, good.name, null, local, items + local.stat(File(root, "nowy.txt").path)!!)
            fail("missing file passed the test")
        } catch (e: ArchiveTools.ArchiveTestException) {
        }
    }

    @Test fun formatNames() {
        assertEquals(ArchiveFormat.TAR_GZ, Archives.formatForName("a.TAR.GZ"))
        assertEquals(ArchiveFormat.TAR_GZ, Archives.formatForName("a.tgz"))
        assertEquals(ArchiveFormat.RAR, Archives.formatForName("film.rar"))
        assertEquals(ArchiveFormat.ZIP, Archives.formatForName("app.apk"))
        assertEquals(null, Archives.formatForName("photo.jpg"))
    }
}
