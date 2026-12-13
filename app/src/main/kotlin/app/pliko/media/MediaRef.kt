package app.pliko.media

import android.content.Context
import android.net.Uri
import app.pliko.PlikoApplication
import java.io.File
import java.io.InputStream

/**
 * One file for the built-in viewers: a plain local file ([localPath]) or a path on any source
 * (network share, cloud, archive...) that is streamed through Pliko's private 127.0.0.1 server.
 */
data class MediaRef(
    val name: String,
    val sourceId: String,
    val path: String,
    val size: Long = -1,
    /** Set when the file can be read directly from storage. */
    val localPath: String? = null,
) {
    val isRemote: Boolean get() = localPath == null
    val key: String get() = "$sourceId:$path"

    /** A URI players can read; remote files get a stream URL with Range support (seeking, buffering). Call off the main thread. */
    fun playUri(context: Context): Uri {
        localPath?.let { return Uri.fromFile(File(it)) }
        val container = (context.applicationContext as PlikoApplication).container
        val source = container.sources.get(sourceId) ?: throw java.io.IOException("source $sourceId")
        return Uri.parse(container.localServers.streamUrl(source, path))
    }

    /** Raw bytes from the start (for FFmpeg when Android cannot decode the file). */
    fun openInput(context: Context): InputStream {
        localPath?.let { return File(it).inputStream() }
        val container = (context.applicationContext as PlikoApplication).container
        val source = container.sources.get(sourceId) ?: throw java.io.IOException("source $sourceId")
        return source.openInput(path)
    }

    companion object {
        fun local(file: File) = MediaRef(file.name, "local", file.absolutePath, file.length(), file.absolutePath)
    }
}
