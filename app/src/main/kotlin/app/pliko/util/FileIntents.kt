package app.pliko.util

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import app.pliko.R
import app.pliko.core.fs.FileEntry
import java.io.File

object FileIntents {
    fun mimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: when (ext) {
                "apk" -> "application/vnd.android.package-archive"
                "md", "log", "kt", "kts", "toml", "yml", "yaml", "ini", "conf" -> "text/plain"
                else -> "*/*"
            }
    }

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    /** Opens a local file: text files in Pliko's editor, everything else with another app. */
    fun openLocal(context: Context, navigator: app.pliko.ui.Navigator, entry: FileEntry) {
        when {
            app.pliko.core.text.TextFiles.isText(entry.name) -> navigator.push(app.pliko.ui.Screen.TextEditor("local", entry.path, entry.name))
            // Archives (ZIP, 7z, RAR...) open inside Pliko, not in another app.
            app.pliko.ui.browser.opensAsArchive(entry.name) -> {
                val parent = File(entry.path).parentFile
                navigator.push(app.pliko.ui.Screen.Browser(parent?.absolutePath ?: "/", parent?.name ?: "/", autoOpen = entry.path))
            }
            // Photos, videos, music: the built-in viewer/players (Settings → Odtwarzanie).
            app.pliko.media.MediaOpener.openLocal(context, entry) -> Unit
            else -> open(context, entry)
        }
    }

    fun open(context: Context, entry: FileEntry, chooser: Boolean = false) {
        val uri = runCatching { uriFor(context, File(entry.path)) }.getOrElse {
            Toast.makeText(context, R.string.no_app_to_open, Toast.LENGTH_SHORT).show(); return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType(entry.name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(if (chooser) Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.no_app_to_open, Toast.LENGTH_SHORT).show()
        }
    }

    /** Opens a local file that is not addressed by a FileEntry (cache copies of remote files). */
    fun openFile(context: Context, file: File, name: String = file.name, chooser: Boolean = false) {
        val uri = runCatching { uriFor(context, file) }.getOrElse {
            Toast.makeText(context, R.string.no_app_to_open, Toast.LENGTH_SHORT).show(); return
        }
        openUri(context, uri, name, chooser, grant = true)
    }

    /** Opens any URI (e.g. a local streaming URL) with the app for [name]'s type. */
    fun openUri(context: Context, uri: Uri, name: String, chooser: Boolean = false, grant: Boolean = false) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType(name))
            if (grant) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(if (chooser) Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.no_app_to_open, Toast.LENGTH_SHORT).show()
        }
    }

    /** Android's share window, without Pliko's own "Zapisz jako…": these files are in Pliko already. */
    private fun shareWindow(context: Context, intent: Intent): Intent = Intent.createChooser(intent, null)
        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(app.pliko.data.SharedItems.component(context)))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun shareFiles(context: Context, files: List<File>) {
        if (files.isEmpty()) return
        val uris = ArrayList(files.map { uriFor(context, it) })
        val types = files.map { mimeType(it.name) }.distinct()
        val intent = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        intent.type = if (types.size == 1) types.first() else "*/*"
        intent.clipData = ClipData.newRawUri(null, uris.first()).also { clip -> uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(shareWindow(context, intent))
    }

    fun share(context: Context, entries: List<FileEntry>) {
        val files = entries.filter { !it.isDirectory }
        if (files.isEmpty()) return
        val uris = ArrayList(files.map { uriFor(context, File(it.path)) })
        val types = files.map { mimeType(it.name) }.distinct()
        val type = if (types.size == 1) types.first() else "*/*"
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        intent.type = type
        intent.clipData = ClipData.newRawUri(null, uris.first()).also { clip -> uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(shareWindow(context, intent))
    }

    fun installApk(context: Context, file: File) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uriFor(context, file), "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
