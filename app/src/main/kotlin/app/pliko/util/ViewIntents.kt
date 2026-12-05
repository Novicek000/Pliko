package app.pliko.util

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/** Turns a file handed to Pliko by another app into a local file we can browse. */
object ViewIntents {
    fun localFile(context: Context, uri: Uri): File? = runCatching {
        if (uri.scheme == "file") {
            return@runCatching uri.path?.let(::File)?.takeIf { it.canRead() }
        }
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "archiwum.zip"
        val dir = File(context.cacheDir, "opened").also { it.deleteRecursively(); it.mkdirs() }
        val safe = name.replace('/', '_').ifBlank { "archiwum.zip" }
        val out = File(dir, safe)
        context.contentResolver.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it) } }
        out
    }.getOrNull()
}
