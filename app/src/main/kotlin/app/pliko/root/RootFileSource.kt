package app.pliko.root

import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.FileSourceException
import app.pliko.core.fs.PathUtils
import app.pliko.core.fs.StreamUtils
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/** Runs commands through `su`. */
object RootShell {
    @Volatile private var cached: Boolean? = null
    @Volatile private var failedAt = 0L
    @Volatile private var suPath: String? = null

    /** Why the last [available] check failed, shown to the user. */
    @Volatile var lastError: String? = null
        private set

    fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** Last known answer of [available], without asking (null = not checked yet or retry due). */
    val known: Boolean? get() = cached?.takeIf { it || System.currentTimeMillis() - failedAt < RETRY_MS }

    private val candidates = listOf("su", "/system/bin/su", "/system/xbin/su", "/sbin/su", "/debug_ramdisk/su", "/data/adb/ksu/bin/su", "/data/adb/ap/bin/su")

    private fun su(): String = suPath ?: "su"

    /**
     * True when `su` works. The first call waits up to a minute, so the root manager's prompt can be
     * answered. A refusal is remembered only briefly, so allowing root later works without a restart.
     */
    @Synchronized
    fun available(force: Boolean = false): Boolean {
        if (!force) known?.let { return it }
        var error: String? = null
        for (c in candidates) {
            val r = runCatching { runWith(c, "id", timeoutSec = 60) }
            val out = r.getOrNull()
            if (out != null && out.second.contains("uid=0")) {
                suPath = c; cached = true; lastError = null
                return true
            }
            error = r.exceptionOrNull()?.let { if (it is java.io.IOException) null else it.message }
                ?: out?.takeIf { it.first != 0 || it.second.isNotBlank() }?.let { "su ($c): ${it.third.ifBlank { "kod ${it.first}" }}" }
                ?: error
            // An existing su that answered (even "denied") is the one to use; don't try other paths.
            if (out != null) break
        }
        cached = false; failedAt = System.currentTimeMillis(); lastError = error ?: "su nie znaleziono"
        return false
    }

    /** Returns (exit code, stdout, stderr). */
    private fun runWith(su: String, command: String, timeoutSec: Long): Triple<Int, String, String> {
        val p = ProcessBuilder(su, "-c", command).redirectErrorStream(false).start()
        val out = StringBuilder()
        val err = StringBuilder()
        val reader = Thread { out.append(p.inputStream.bufferedReader().readText()) }.apply { start() }
        val errReader = Thread { runCatching { err.append(p.errorStream.bufferedReader().readText()) } }.apply { start() }
        if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            p.destroy()
            throw FileSourceException("Root command timed out")
        }
        reader.join(5000); errReader.join(2000)
        return Triple(p.exitValue(), out.toString(), err.toString().trim())
    }

    /** Returns (exit code, stdout). */
    fun run(command: String, timeoutSec: Long = 60): Pair<Int, String> =
        runWith(su(), command, timeoutSec).let { it.first to it.second }

    /** Like [run] with stderr, for error messages. */
    fun runFull(command: String, timeoutSec: Long = 60): Triple<Int, String, String> = runWith(su(), command, timeoutSec)

    fun check(command: String, error: String) {
        val (code, _, err) = runWith(su(), command, 60)
        if (code != 0) throw FileSourceException(if (err.isBlank()) error else "$error: ${err.lineSequence().first()}")
    }

    fun process(command: String): Process = ProcessBuilder(su(), "-c", command).start()

    private const val RETRY_MS = 10_000L
}

/** Full file system access as root ("System (Root)"). */
class RootFileSource(override val id: String = "root") : FileSource {
    private val q = RootShell::quote

    private fun parse(line: String): FileEntry? {
        // size|mtime|rawmode(hex)|path
        val parts = line.split('|', limit = 4)
        if (parts.size < 4) return null
        val mode = parts[2].toIntOrNull(16) ?: return null
        val dir = (mode and 0xF000) == 0x4000
        val path = PathUtils.normalize(parts[3])
        return FileEntry(PathUtils.name(path).ifEmpty { "/" }, path, dir, if (dir) 0 else parts[0].toLongOrNull() ?: 0, (parts[1].toLongOrNull() ?: 0) * 1000)
    }

    override fun list(path: String): List<FileEntry> {
        val dir = PathUtils.normalize(path)
        val (code, out, err) = RootShell.runFull(
            "d=${q(dir)}; cd \"\$d\" && for f in .* *; do [ \"\$f\" = . ] || [ \"\$f\" = .. ] || [ ! -e \"\$f\" -a ! -L \"\$f\" ] || " +
                "stat -L -c '%s|%Y|%f|%n' \"\$d/\$f\" 2>/dev/null || stat -c '%s|%Y|%f|%n' \"\$d/\$f\"; done",
        )
        if (code != 0 && out.isBlank()) throw FileSourceException("Root: " + err.lineSequence().firstOrNull().orEmpty().ifBlank { "brak dostępu do $dir" })
        return out.lineSequence().filter { it.isNotBlank() }.mapNotNull(::parse).toList()
    }

    override fun stat(path: String): FileEntry? {
        val p = PathUtils.normalize(path)
        val (code, out) = RootShell.run("stat -L -c '%s|%Y|%f|%n' ${q(p)} 2>/dev/null")
        if (code != 0) return null
        return out.lineSequence().firstOrNull { it.isNotBlank() }?.let(::parse)
    }

    override fun openInput(path: String): InputStream {
        val p = RootShell.process("cat ${q(PathUtils.normalize(path))}")
        Thread { runCatching { p.errorStream.readBytes() } }.start()
        return StreamUtils.onClose(p.inputStream) { p.destroy() }
    }

    override fun openInput(path: String, offset: Long): InputStream {
        if (offset <= 0) return openInput(path)
        // dd with a 4 KiB block when aligned, byte-wise skip otherwise.
        val cmd = if (offset % 4096 == 0L) "dd if=${q(PathUtils.normalize(path))} bs=4096 skip=${offset / 4096} 2>/dev/null"
        else "tail -c +${offset + 1} ${q(PathUtils.normalize(path))}"
        val p = RootShell.process(cmd)
        Thread { runCatching { p.errorStream.readBytes() } }.start()
        return StreamUtils.onClose(p.inputStream) { p.destroy() }
    }

    override fun openOutput(path: String): OutputStream {
        val p = RootShell.process("cat > ${q(PathUtils.normalize(path))}")
        Thread { runCatching { p.inputStream.readBytes() } }.start()
        Thread { runCatching { p.errorStream.readBytes() } }.start()
        return StreamUtils.onClose(p.outputStream) {
            if (!p.waitFor(60, TimeUnit.SECONDS)) p.destroy()
            if (p.exitValue() != 0) throw FileSourceException("Cannot write ${PathUtils.name(path)} (read-only file system?)")
        }
    }

    override fun createDirectory(path: String): FileEntry {
        RootShell.check("mkdir -p ${q(PathUtils.normalize(path))}", "Cannot create folder")
        return stat(path) ?: throw FileSourceException("Cannot create folder")
    }

    override fun createFile(path: String): FileEntry {
        RootShell.check("touch ${q(PathUtils.normalize(path))}", "Cannot create file")
        return stat(path) ?: throw FileSourceException("Cannot create file")
    }

    override fun delete(path: String) {
        val p = PathUtils.normalize(path)
        if (p == "/") throw FileSourceException("Refusing to delete /")
        RootShell.check("rm -rf ${q(p)}", "Cannot delete ${PathUtils.name(p)}")
    }

    override fun rename(path: String, newName: String): FileEntry {
        val target = PathUtils.join(PathUtils.parent(path) ?: "/", newName)
        RootShell.check("mv -n ${q(PathUtils.normalize(path))} ${q(target)}", "Cannot rename")
        return stat(target) ?: throw FileSourceException("Cannot rename")
    }

    override fun moveWithin(from: String, toDirectory: String, newName: String): Boolean {
        val target = PathUtils.join(toDirectory, newName)
        if (stat(target) != null) return false
        return RootShell.run("mv ${q(PathUtils.normalize(from))} ${q(target)}").first == 0
    }

    override fun setLastModified(path: String, time: Long): Boolean =
        RootShell.run("touch -m -d @${time / 1000} ${q(PathUtils.normalize(path))}").first == 0

    /** Remounts / or /system read-write (needed to edit system files on most devices). */
    fun remountSystemRw(): Boolean =
        RootShell.run("mount -o rw,remount / 2>/dev/null || mount -o rw,remount /system").first == 0
}
