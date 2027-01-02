package app.pliko.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.system.Os
import android.webkit.MimeTypeMap
import app.pliko.core.fs.FileNames

/** What another app handed over with "Share": files, or only a text or a link, which is saved as a text file. */
class SharedItems(val uris: List<Uri>, val text: String?, val title: String?, val mimeType: String?) {

    /** The shared things as files to copy. Asks their apps for names and sizes, so not on the main thread. */
    fun files(context: Context): PickedFiles {
        if (uris.isEmpty() && text != null) return PickedFiles(context, emptyList(), text = textName() to text)
        return PickedFiles(context, uris.filterNot { isPrivate(context, it) }, fixName = { name, uri -> fileName(context, name, uri) })
    }

    private fun textName(): String {
        val link = text?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let { Uri.parse(it).host }
        val first = title?.trim()?.ifBlank { null } ?: link ?: text.orEmpty().trim().lineSequence().first()
        return clean(first).take(60).trim().ifEmpty { "Pliko" } + ".txt"
    }

    /** Some apps leave out the extension ("Umowa"), which nothing would open later. */
    private fun fileName(context: Context, name: String, uri: Uri): String {
        val safe = clean(name).ifEmpty { "Pliko" }
        if (EXTENSION.containsMatchIn(safe)) return safe
        val extension = listOfNotNull(runCatching { context.contentResolver.getType(uri) }.getOrNull(), mimeType)
            .filter { it != "application/octet-stream" }
            .firstNotNullOfOrNull { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: return safe
        return "$safe.$extension"
    }

    private fun clean(name: String) = name.map { if (it in FileNames.ILLEGAL_CHARS || it.code < 32) '_' else it }.joinToString("").trim()

    /**
     * Pliko can read its own settings, keys and vault, so another app could "share" those by their address and have
     * them copied to the phone's storage. The real place of the opened file counts, not what the address says.
     */
    private fun isPrivate(context: Context, uri: Uri): Boolean {
        val own = uri.authority.orEmpty().substringAfterLast('@').startsWith(context.packageName)
        if (uri.scheme == "content" && !own) return false
        val path = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")!!.use { Os.readlink("/proc/self/fd/${it.fd}") }
        }.getOrNull() ?: return true
        // Files from a network drive or the cloud that were opened in another app from Pliko.
        if ("/${context.packageName}/cache/open/" in path) return false
        return !path.startsWith("/storage/") && !path.startsWith("/data/media/") && !path.startsWith("/mnt/")
    }

    companion object {
        /** The entry of the share sheet (an alias of MainActivity). */
        private const val ALIAS = "app.pliko.SaveAs"
        private val EXTENSION = Regex("""\.(?=[0-9]*[A-Za-z])[A-Za-z0-9]{1,10}$""")

        fun component(context: Context) = ComponentName(context.packageName, ALIAS)

        fun isShare(intent: Intent?) = intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_SEND_MULTIPLE

        @Suppress("DEPRECATION")
        fun from(intent: Intent): SharedItems {
            val extra = runCatching {
                if (intent.action == Intent.ACTION_SEND_MULTIPLE) intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.toList()
                else listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            }.getOrNull().orEmpty()
            val clip = runCatching { intent.clipData?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } } }.getOrNull().orEmpty()
            return runCatching {
                SharedItems(
                    uris = extra.filterNotNull().ifEmpty { clip }.distinct(),
                    text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.ifBlank { null },
                    title = intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: intent.getStringExtra(Intent.EXTRA_TITLE),
                    mimeType = intent.type,
                )
            }.getOrElse { SharedItems(emptyList(), null, null, null) }
        }
    }
}
