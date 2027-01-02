package app.pliko.shizuku

import android.os.ParcelFileDescriptor
import androidx.annotation.Keep
import java.io.DataOutputStream
import java.io.File
import kotlin.system.exitProcess

/**
 * Shizuku user service. Shizuku starts it in its own process as uid 2000 (shell) or 0 (root),
 * which may read and write Android/data and Android/obb.
 */
@Keep
class FileService : IFileService.Stub() {

    override fun destroy() = exitProcess(0)

    override fun exit() = destroy()

    override fun uid(): Int = android.os.Process.myUid()

    override fun exec(script: String): String {
        val p = ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        val code = if (p.waitFor(10, java.util.concurrent.TimeUnit.MINUTES)) p.exitValue() else { p.destroy(); -1 }
        return "$code\n$out"
    }

    @Volatile private var installing: Process? = null

    override fun openInstall(size: Long, userId: Int): ParcelFileDescriptor = startPiped(installCommand(size, userId))

    /** Starts [command] and returns the pipe that feeds its standard input. */
    internal fun startPiped(command: List<String>): ParcelFileDescriptor {
        installing?.destroy()
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        installing = process
        val pipe = ParcelFileDescriptor.createPipe()
        Thread {
            runCatching {
                ParcelFileDescriptor.AutoCloseInputStream(pipe[0]).use { input -> process.outputStream.use { input.copyTo(it, 128 * 1024) } }
            }
        }.start()
        return pipe[1]
    }

    override fun installResult(): String {
        val process = installing ?: return "-1\nnot started"
        val out = process.inputStream.bufferedReader().readText()
        val code = if (process.waitFor(5, java.util.concurrent.TimeUnit.MINUTES)) process.exitValue() else { process.destroy(); -1 }
        installing = null
        return "$code\n$out"
    }

    override fun list(path: String): ParcelFileDescriptor {
        val pipe = ParcelFileDescriptor.createPipe()
        Thread {
            ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { raw ->
                val out = DataOutputStream(raw.buffered())
                val children = File(path).listFiles()
                if (children == null) {
                    out.writeInt(-1)
                } else {
                    out.writeInt(children.size)
                    for (c in children) writeEntry(out, c)
                }
                out.flush()
            }
        }.start()
        return pipe[0]
    }

    private fun writeEntry(out: DataOutputStream, f: File) {
        val dir = f.isDirectory
        out.writeUTF(f.name)
        out.writeBoolean(dir)
        out.writeLong(if (dir) 0 else f.length())
        out.writeLong(f.lastModified())
        out.writeInt(if (dir) (f.list()?.size ?: -1) else -1)
    }

    override fun stat(path: String): String? {
        val f = File(path)
        if (!f.exists()) return null
        val dir = f.isDirectory
        return "${if (dir) 1 else 0}|${if (dir) 0 else f.length()}|${f.lastModified()}|${if (dir) (f.list()?.size ?: -1) else -1}"
    }

    override fun openRead(path: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun openWrite(path: String): ParcelFileDescriptor {
        val f = File(path)
        f.parentFile?.mkdirs()
        return ParcelFileDescriptor.open(
            f,
            ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
        )
    }

    override fun mkdirs(path: String): Boolean = File(path).mkdirs()

    override fun createFile(path: String): Boolean = File(path).createNewFile()

    override fun delete(path: String): Boolean = File(path).let { !it.exists() || it.deleteRecursively() }

    override fun rename(from: String, to: String): Boolean = File(from).renameTo(File(to))

    override fun setLastModified(path: String, time: Long): Boolean = File(path).setLastModified(time)

    companion object {
        /** Replaces an installed app, for one user only, with the APK read from standard input. */
        fun installCommand(size: Long, userId: Int): List<String> =
            listOf("pm", "install", "-r", "--user", userId.toString(), "-S", size.toString())
    }
}
