package app.pliko.core.archive

import app.pliko.core.fs.ConflictChoice
import app.pliko.core.fs.FileOperations
import app.pliko.core.fs.LocalFileSource
import app.pliko.core.fs.PasswordRequiredException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Changing files inside archives; results are also checked with 7-Zip, unzip and tar when they are installed. */
class ArchiveEditTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalFileSource()
    private val noise = Random(7).nextBytes(400_000)
    private val editable = listOf(ArchiveFormat.ZIP, ArchiveFormat.SEVEN_Z, ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_XZ)

    private fun sample(format: ArchiveFormat, password: String? = null): File {
        val root = tmp.newFolder()
        File(root, "Zdjęcia/2024").mkdirs()
        File(root, "Zdjęcia/2024/foto ą.bin").writeBytes(noise)
        File(root, "Zdjęcia/opis.txt").writeText("Opis zażółć")
        File(root, "pusty").mkdirs()
        File(root, "notatka.txt").writeText("hello")
        File(root, "zero.txt").writeText("")
        val out = File(root, "paczka." + format.extension)
        runBlocking { ArchiveTools.create(format, local, listOf("Zdjęcia", "pusty", "notatka.txt", "zero.txt").map { local.stat(File(root, it).path)!! }, out, password) }
        return out
    }

    private fun open(f: File, password: String? = null) = ArchiveFileSource("archive:" + f.name, Archives.open(f, f.name, password), ArchiveLocation(f, f.name, true), password)
    private fun ArchiveFileSource.text(path: String) = openInput(path).use { String(it.readBytes()) }
    private fun tree(s: ArchiveFileSource, dir: String = "/"): List<String> = s.list(dir).flatMap { if (it.isDirectory) listOf(it.path + "/") + tree(s, it.path) else listOf(it.path) }.sorted()

    private fun run(vararg cmd: String, dir: File = tmp.root): Pair<Int, String> {
        val p = ProcessBuilder(*cmd).directory(dir).redirectErrorStream(true).also { it.environment()["LC_ALL"] = "C.UTF-8" }.start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor(60, TimeUnit.SECONDS)
        return p.exitValue() to text
    }
    private fun has(tool: String) = System.getenv("PATH").orEmpty().split(':').any { File(it, tool).canExecute() }

    private fun checkWithTools(f: File, password: String?) {
        if (has("7z")) run("7z", "t", "-p" + (password ?: "x"), f.path).let { assertTrue(it.second, it.first == 0) }
        if (f.name.endsWith(".zip") && password == null && has("unzip")) run("unzip", "-t", f.path).let { assertEquals(it.second, 0, it.first) }
        if (".tar" in f.name && has("tar")) run("tar", "-tf", f.path).let { assertEquals(it.second, 0, it.first) }
    }

    private fun editAll(format: ArchiveFormat, password: String?) {
        val f = sample(format, password)
        open(f, password).use2 { a ->
            assertFalse(a.readOnly)
            // One at a time, each written at once.
            a.rename("/notatka.txt", "łąka.txt")
            assertEquals("hello", a.text("/łąka.txt"))
            assertNull(a.stat("/notatka.txt"))
            a.rename("/Zdjęcia", "Obrazy")
            assertArrayEquals(noise, a.openInput("/Obrazy/2024/foto ą.bin").use { it.readBytes() })
            a.openOutput("/Obrazy/opis.txt").use { it.write("zmienione".toByteArray()) }
            assertEquals("zmienione", a.text("/Obrazy/opis.txt"))
            a.delete("/zero.txt")
            a.createDirectory("/nowy")
            assertEquals(listOf("/Obrazy/", "/Obrazy/2024/", "/Obrazy/2024/foto ą.bin", "/Obrazy/opis.txt", "/nowy/", "/pusty/", "/łąka.txt").sorted(), tree(a))
            checkWithTools(f, password)

            // Several at once, copied in from a folder.
            val extra = tmp.newFolder().also { File(it, "dane/pod").mkdirs(); File(it, "dane/pod/a.txt").writeText("aaa"); File(it, "dane/b.bin").writeBytes(noise) }
            val edit = a.edit()
            runBlocking {
                val r = FileOperations().copy(local, listOf(local.stat(File(extra, "dane").path)!!), edit, "/nowy", { ConflictChoice.REPLACE })
                assertEquals(1, r.succeeded)
                assertEquals(1, r.done.size)
            }
            edit.moveWithin("/łąka.txt", "/pusty", "łąka.txt")
            assertNull("not written before commit", a.stat("/nowy/dane"))
            var last = 0f
            edit.commit { p -> p.fraction?.let { last = it } }
            edit.close()
            assertTrue("progress ended at $last", last > 0.95f)
            assertEquals("aaa", a.text("/nowy/dane/pod/a.txt"))
            assertArrayEquals(noise, a.openInput("/nowy/dane/b.bin").use { it.readBytes() })
            assertEquals("hello", a.text("/pusty/łąka.txt"))
            checkWithTools(f, password)

            // Down to nothing and up again.
            a.edit().use { e -> e.list("/").forEach { e.delete(it.path) }; e.commit() }
            assertEquals(emptyList<String>(), tree(a))
        }
        open(f, password).use2 { a ->
            assertEquals(emptyList<String>(), tree(a))
            a.openOutput("/jeden.txt").use { it.write("1".toByteArray()) }
            assertEquals("1", a.text("/jeden.txt"))
        }
        assertEquals("no leftovers", emptyList<String>(), f.parentFile.list()!!.filter { it.startsWith(".pliko") })
    }

    private inline fun ArchiveFileSource.use2(block: (ArchiveFileSource) -> Unit) = try { block(this) } finally { close() }

    @Test fun zip() = editAll(ArchiveFormat.ZIP, null)
    @Test fun zipAes() = editAll(ArchiveFormat.ZIP, "tajne hasło")
    @Test fun sevenZ() = editAll(ArchiveFormat.SEVEN_Z, null)
    @Test fun sevenZAes() = editAll(ArchiveFormat.SEVEN_Z, "tajne hasło")
    @Test fun tar() = editAll(ArchiveFormat.TAR, null)
    @Test fun tarGz() = editAll(ArchiveFormat.TAR_GZ, null)
    @Test fun tarXz() = editAll(ArchiveFormat.TAR_XZ, null)

    @Test fun tarBz2() {
        assumeTrue(has("tar") && has("bzip2"))
        val dir = tmp.newFolder().also { File(it, "a.txt").writeText("a"); File(it, "run.sh").apply { writeText("#!/bin/sh"); setExecutable(true) } }
        assertEquals(0, run("tar", "-cjf", "x.tar.bz2", "a.txt", "run.sh", dir = dir).first)
        val f = File(dir, "x.tar.bz2")
        open(f).use2 { a ->
            a.openOutput("/run.sh").use { it.write("#!/bin/bash".toByteArray()) }
            a.rename("/a.txt", "b.txt")
            assertEquals("a", a.text("/b.txt"))
        }
        assertTrue(run("tar", "-tvf", f.path).second, run("tar", "-tvf", f.path).second.lines().any { it.startsWith("-rwx") && it.endsWith("run.sh") })
    }

    @Test fun wrongOrMissingPassword() {
        for (format in listOf(ArchiveFormat.ZIP, ArchiveFormat.SEVEN_Z)) {
            val f = sample(format, "dobre")
            val before = f.readBytes()
            val a = open(f)
            val e = a.edit()
            e.put("/nowy.txt", 3, 0) { "abc".byteInputStream() }
            try { e.commit(); fail("$format: password expected") } catch (x: PasswordRequiredException) { assertFalse(x.wrongPassword) }
            a.usePassword("zle")
            try { e.commit(); fail("$format: wrong password accepted") } catch (x: PasswordRequiredException) { assertTrue(x.wrongPassword) }
            assertArrayEquals("$format: archive touched", before, f.readBytes())
            a.usePassword("dobre")
            e.commit()
            assertEquals("abc", a.text("/nowy.txt"))
            assertEquals("hello", a.text("/notatka.txt"))
            a.close()
            // The new file is protected too.
            open(f).use2 { b -> try { b.text("/nowy.txt"); fail("$format: added file not encrypted") } catch (_: PasswordRequiredException) {} }
        }
        // Renaming and deleting in a zip needs no password at all.
        val f = sample(ArchiveFormat.ZIP, "dobre")
        open(f).use2 { it.rename("/notatka.txt", "n.txt"); it.delete("/Zdjęcia") }
        open(f, "dobre").use2 { assertEquals("hello", it.text("/n.txt")) }
        checkWithTools(f, "dobre")
    }

    @Test fun failedOrCancelledChangeLeavesArchiveAlone() {
        for (format in editable) {
            val f = sample(format)
            val before = f.readBytes()
            open(f).use2 { a ->
                val e = a.edit()
                e.delete("/notatka.txt")
                e.put("/zle.bin", 10, 0) { throw IOException("disk pulled out") }
                try { e.commit(); fail() } catch (x: IOException) { assertEquals("disk pulled out", x.message) }
                val c = a.edit()
                c.put("/duzy.bin", noise.size.toLong(), 0) { noise.inputStream() }
                try { c.commit { throw kotlinx.coroutines.CancellationException("stop") }; fail() } catch (_: kotlinx.coroutines.CancellationException) {}
                assertEquals("hello", a.text("/notatka.txt"))
            }
            assertArrayEquals(before, f.readBytes())
            assertTrue(f.parentFile.list()!!.none { it.startsWith(".pliko") })
        }
    }

    @Test fun twoViewsOfOneArchiveStayTogether() {
        for (format in listOf(ArchiveFormat.ZIP, ArchiveFormat.SEVEN_Z)) {
            val f = sample(format)
            val a = open(f)
            val b = open(f)
            a.rename("/notatka.txt", "notatkb.txt")
            assertEquals("hello", b.text("/notatkb.txt"))
            b.delete("/notatkb.txt")
            assertNull(a.stat("/notatkb.txt"))
            assertEquals("Opis zażółć", a.text("/Zdjęcia/opis.txt"))
            a.close(); b.close()
        }
    }

    @Test fun lastFileLeavesItsFolder() {
        val f = File(tmp.root, "bezfolderow.zip")
        java.util.zip.ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("a/b/c.txt")); z.write(1); z.closeEntry() }
        open(f).use2 { a ->
            a.delete("/a/b/c.txt")
            assertEquals(listOf("/a/", "/a/b/"), tree(a))
        }
    }

    @Test fun nestedArchive() {
        val inner = sample(ArchiveFormat.SEVEN_Z)
        val outer = File(tmp.root, "zewn.zip")
        runBlocking { ArchiveTools.create(ArchiveFormat.ZIP, local, listOf(local.stat(inner.path)!!), outer, null) }
        val o = open(outer)
        val copy = File(tmp.newFolder(), inner.name).also { t -> o.openInput("/" + inner.name).use { i -> t.outputStream().use { i.copyTo(it) } } }
        val i = ArchiveFileSource("archive:in", Archives.open(copy), ArchiveLocation(copy, copy.name, true, o, "/" + inner.name) { n -> n.inputStream().use { s -> o.openOutput("/" + inner.name).use { s.copyTo(it) } } })
        i.rename("/notatka.txt", "w srodku.txt")
        val again = File(tmp.newFolder(), "again.7z").also { t -> o.openInput("/" + inner.name).use { s -> t.outputStream().use { s.copyTo(it) } } }
        open(again).use2 { assertEquals("hello", it.text("/w srodku.txt")) }
        i.close(); o.close()
    }

    @Test fun zipMadeElsewhere() {
        assumeTrue(has("zip") && has("unzip"))
        val dir = tmp.newFolder().also { File(it, "d").mkdirs(); File(it, "d/run.sh").apply { writeText("echo"); setExecutable(true) }; File(it, "a.txt").writeText("aaa"); File(it, "s.bin").writeBytes(noise) }
        assertEquals(0, run("zip", "-r", "-P", "haslo", "stare.zip", ".", dir = dir).first) // ZipCrypto
        assertEquals(0, run("sh", "-c", "echo komentarz | zip -z -r plain.zip . -x '*.zip'", dir = dir).first)
        assertEquals(0, run("sh", "-c", "(echo '#!/bin/sh'; cat plain.zip) > sfx.zip; zip -A sfx.zip", dir = dir).first)
        assertEquals(0, run("sh", "-c", "cat s.bin | zip -fd stream.zip - a.txt", dir = dir).first) // data descriptors
        for ((name, pw) in listOf("stare.zip" to "haslo", "plain.zip" to null, "sfx.zip" to null, "stream.zip" to null)) {
            val f = File(dir, name)
            // sfx does not start with "PK"; it is still a zip by its name.
            open(f, pw).use2 { a ->
                val first = a.stat("/a.txt")
                assertNotNull(name, first)
                a.rename("/a.txt", "zażółć.txt")
                a.openOutput("/nowy.txt").use { it.write("n".toByteArray()) }
                if (a.stat("/d/run.sh") != null) a.openOutput("/d/run.sh").use { it.write("echo 2".toByteArray()) }
                assertEquals("aaa", a.text("/zażółć.txt"))
                assertEquals("n", a.text("/nowy.txt"))
            }
            if (pw == null && name != "sfx.zip") {
                val out = run("unzip", "-t", f.path)
                assertEquals(name + out.second, 0, out.first)
            }
            assertEquals(name, 0, run("7z", "t", "-p" + (pw ?: ""), f.path).first)
        }
        assertTrue(run("unzip", "-z", File(dir, "plain.zip").path).second.contains("komentarz"))
        val ls = run("unzip", "-Z", File(dir, "plain.zip").path).second
        assertTrue(ls, ls.lines().any { it.startsWith("-rwx") && it.endsWith("d/run.sh") })
    }

    @Test fun sevenZHiddenNamesStayHidden() {
        assumeTrue(has("7z"))
        val dir = tmp.newFolder().also { File(it, "tajny.txt").writeText("sekret"); File(it, "b.bin").writeBytes(noise) }
        assertEquals(0, run("7z", "a", "-phasło", "-mhe=on", "t.7z", "tajny.txt", "b.bin", dir = dir).first)
        val f = File(dir, "t.7z")
        open(f, "hasło").use2 { a ->
            a.rename("/tajny.txt", "bardzo tajny.txt")
            assertEquals("sekret", a.text("/bardzo tajny.txt"))
        }
        try { Archives.open(f).use { it.items }; fail("names visible") } catch (_: PasswordRequiredException) {}
        val ok = run("7z", "t", "-phasło", f.path)
        assertEquals(ok.second, 0, ok.first)
        assertTrue(run("7z", "l", "-phasło", f.path).second.contains("bardzo tajny.txt"))
        assertFalse(run("7z", "l", "-pzle", f.path).second.contains("bardzo tajny.txt"))
        open(f, "hasło").use2 { it.delete("/b.bin"); assertEquals(listOf("/bardzo tajny.txt"), tree(it)) }
    }

    @Test fun tarLinksAndModesSurvive() {
        assumeTrue(has("tar"))
        val dir = tmp.newFolder().also { File(it, "a.sh").apply { writeText("x"); setExecutable(true) } }
        run("sh", "-c", "ln a.sh hard; ln -s a.sh soft; truncate -s 3M rzadki; echo koniec >> rzadki; tar --sparse -czf l.tar.gz a.sh hard soft rzadki", dir = dir)
        val f = File(dir, "l.tar.gz")
        open(f).use2 { it.rename("/a.sh", "b.sh"); assertEquals(3L * 1024 * 1024 + 7, it.stat("/rzadki")!!.size) }
        val out = tmp.newFolder()
        val r = run("tar", "-xzf", f.path, "-C", out.path)
        assertEquals(r.second, 0, r.first)
        assertEquals("x", File(out, "hard").readText())
        assertTrue(File(out, "b.sh").canExecute())
        assertEquals(3L * 1024 * 1024 + 7, File(out, "rzadki").length())
        assertTrue(File(out, "rzadki").readText().endsWith("koniec\n"))
        assertTrue(java.nio.file.Files.isSymbolicLink(File(out, "soft").toPath()))
    }

    /** Offsets above 4 GB need the zip64 fields. The big entry is a hole in the file, so the test needs little space. */
    @Test fun zipOver4Gb() {
        assumeTrue(has("7z") && tmp.root.usableSpace > 12L * 1024 * 1024 * 1024 && System.getenv("PLIKO_BIG_TESTS") != null)
        val dir = tmp.newFolder()
        run("sh", "-c", "echo x > a.txt; truncate -s 4400M big.bin; echo y > z.txt; zip -0 b.zip a.txt big.bin z.txt; rm big.bin", dir = dir)
        val f = File(dir, "b.zip")
        open(f).use2 { a ->
            a.rename("/z.txt", "zz.txt")
            a.openOutput("/n.txt").use { it.write("n".toByteArray()) }
            assertEquals("y\n", a.text("/zz.txt"))
        }
        assertEquals(0, run("7z", "t", f.path).first)
        open(f).use2 { it.delete("/big.bin"); assertEquals("n", it.text("/n.txt")) }
        assertEquals(0, run("unzip", "-t", f.path).first)
    }

    @Test fun readOnlyFormats() {
        val iso = File(tmp.root, "x.iso")
        val a = File(tmp.root, "a.txt").apply { writeText("a") }
        runBlocking { ArchiveTools.create(ArchiveFormat.ISO, local, listOf(local.stat(a.path)!!), iso, null) }
        open(iso).use2 { assertTrue(it.readOnly) }
        val zip = sample(ArchiveFormat.ZIP)
        ArchiveFileSource("archive:ro", Archives.open(zip), ArchiveLocation(zip, zip.name, false)).use2 { assertTrue(it.readOnly) }
    }
}
