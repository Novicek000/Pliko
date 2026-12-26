package app.pliko.ui.browser

import kotlinx.coroutines.ensureActive
import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.pliko.AppContainer
import app.pliko.R
import app.pliko.core.fs.ConflictChoice
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileNames
import app.pliko.core.fs.FileOperations
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.PathUtils
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Clipboard(val source: FileSource, val items: List<FileEntry>, val move: Boolean)

/** Bytes done so far and in total (0 = total unknown). */
data class ByteCount(val done: Long, val total: Long)

data class OperationUi(@StringRes val title: Int, val fraction: Float?, val currentName: String, val remainingMs: Long? = null, val bytes: ByteCount? = null)

/**
 * "Already exists" question. [suggested] is a free name offered for "Zmień nazwę" (null when the
 * operation can't rename, e.g. extracting, which offers "Zachowaj oba" instead).
 */
class ConflictRequest(val name: String, val isDirectory: Boolean, val suggested: String? = null, val targetFolder: String? = null) {
    val answer = CompletableDeferred<ConflictReply>()
}

/** The answer: [all] = apply to the remaining conflicts; [name] = the name typed for a renamed copy. */
data class ConflictReply(val choice: ConflictChoice, val all: Boolean, val name: String? = null)

class PasswordRequest(val name: String, val wrong: Boolean) {
    val answer = CompletableDeferred<String?>()
}

/** A remote file opened from a local cache copy; edits are uploaded back on return. */
private class RemoteEdit(val source: FileSource, val path: String, val file: java.io.File, val modified: Long)

/** Runs file operations for the browser screen (both panes) and exposes their UI state. */
class BrowserController(
    private val context: Context,
    private val container: AppContainer,
    private val scope: CoroutineScope,
) {
    /** Shared by every browser screen and pane (see [FileClipboard]). */
    var clipboard: Clipboard?
        get() = FileClipboard.current
        set(value) = FileClipboard.set(container.sources, value)
    private var operationState by mutableStateOf<OperationUi?>(null)
    var operation: OperationUi?
        get() = operationState
        private set(value) {
            operationState = value
            // Mirror progress into the notification (TransferService).
            if (value != null) app.pliko.transfer.Transfers.update(context.applicationContext, context.getString(value.title), value.currentName, value.fraction, value.title, value.bytes) { cancel() }
            else app.pliko.transfer.Transfers.finish()
        }
    private var conflictState by mutableStateOf<ConflictRequest?>(null)
    /** A pending "already exists" question. The progress dialog steps aside while it is open. */
    var conflict: ConflictRequest?
        get() = conflictState
        private set(value) {
            conflictState = value
            app.pliko.transfer.Transfers.setAsking(value != null)
        }
    var passwordRequest by mutableStateOf<PasswordRequest?>(null)
        private set
    private var job: Job? = null
    /** File operations outlive the screen, so "W tle" lets the user keep browsing (even elsewhere). */
    private val opScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate)
    private val edits = mutableListOf<RemoteEdit>()

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun toast(@StringRes res: Int, vararg args: Any) {
        val text = context.getString(res, *args)
        app.pliko.transfer.Transfers.message(text)
        mainHandler.post { app.pliko.util.MainToast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show() }
    }

    /** Every operation ends here: lists everywhere refresh (FileChanges), then the caller's callback. */
    private fun finished(onDone: () -> Unit) {
        FileChanges.bump()
        onDone()
    }

    fun cancel() {
        job?.cancel()
    }

    /**
     * Keeps archive sources open for the whole operation: "W tle" lets the user leave the archive
     * screen, which would otherwise close the archive under the running job ("read failed").
     */
    private inline fun <T> holding(vararg sources: FileSource?, block: () -> T): T {
        val ids = sources.mapNotNull { it?.id }.filter { it.startsWith("archive:") }
        ids.forEach { container.sources.holdArchive(it) }
        try {
            return block()
        } finally {
            ids.forEach { container.sources.releaseArchive(it) }
        }
    }

    fun transfer(
        items: List<FileEntry>,
        from: FileSource,
        to: FileSource,
        targetDir: String,
        move: Boolean,
        onDone: () -> Unit,
    ) {
        if (items.isEmpty()) return
        job = opScope.launch(Dispatchers.Main.immediate) {
            holding(from) {
                var remembered: ConflictChoice? = null
                // Names typed in "Zmień nazwę", per source path.
                val typedNames = java.util.concurrent.ConcurrentHashMap<String, String>()
                val title = if (move) R.string.moving else R.string.copying
                operation = OperationUi(title, 0f, items.first().name)
                try {
                    val result = withContext(Dispatchers.IO) {
                        container.fileOperations.copy(
                            from = from,
                            items = items,
                            to = to,
                            targetDir = targetDir,
                            deleteSource = move,
                            onConflict = { entry ->
                                remembered ?: run {
                                    val suggested = app.pliko.core.fs.FileNames.uniqueName(entry.name, entry.isDirectory) {
                                        runCatching { to.exists(PathUtils.join(targetDir, it)) }.getOrDefault(false)
                                    }
                                    withContext(Dispatchers.Main) {
                                        val req = ConflictRequest(entry.name, entry.isDirectory, suggested, PathUtils.name(targetDir).ifEmpty { targetDir })
                                        conflict = req
                                        val reply = req.answer.await()
                                        conflict = null
                                        if (reply.all) remembered = reply.choice
                                        reply.name?.let { typedNames[entry.path] = it }
                                        reply.choice
                                    }
                                }
                            },
                            chosenName = { entry -> typedNames[entry.path] },
                            onProgress = { p ->
                                val f = if (p.totalBytes > 0) p.doneBytes.toFloat() / p.totalBytes else null
                                operation = OperationUi(title, f, p.currentName)
                            },
                        )
                    }
                    if (move && from.id == "local") {
                        for (item in items) {
                            container.tags.pathChanged(item.path, PathUtils.join(targetDir, item.name))
                        }
                    }
                    if (result.failed.isEmpty()) {
                        toast(if (move) R.string.done_move else R.string.done_copy)
                    } else {
                        toast(R.string.op_failed, result.failed.joinToString { it.first })
                    }
                } catch (e: FileOperations.InvalidTargetException) {
                    toast(R.string.op_invalid_target)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(R.string.op_failed, e.message ?: "")
                } finally {
                    operation = null
                    conflict = null
                    finished(onDone)
                }
            }
        }
    }

    /** True when deleting from [source] moves items to "Ostatnio usunięte" instead. */
    fun usesTrash(source: FileSource, items: List<FileEntry>): Boolean =
        source.id == "local" && container.settings.current.trashEnabled &&
            items.none { container.localSource.isRestricted(it.path) || it.path.contains("/" + app.pliko.core.trash.Trash.TRASH_DIR) }

    /** Deletes [items] (to "Ostatnio usunięte" when [trash]) with progress; runs the work on IO. */
    private suspend fun deleteItems(source: FileSource, items: List<FileEntry>, trash: Boolean): app.pliko.core.fs.OperationResult {
        operation = OperationUi(R.string.deleting, 0f, items.firstOrNull()?.name ?: "")
        val total = items.size.coerceAtLeast(1)
        val result = withContext(Dispatchers.IO) {
            if (trash) {
                val rest = items.filterIndexed { i, it ->
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    operation = OperationUi(R.string.deleting, i.toFloat() / total, it.name)
                    !container.trash.moveToTrash(it.path)
                }
                container.fileOperations.delete(source, rest)
            } else {
                container.fileOperations.delete(source, items) { i, e -> operation = OperationUi(R.string.deleting, i.toFloat() / total, e.name) }
            }
        }
        operation = OperationUi(R.string.deleting, 1f, items.lastOrNull()?.name ?: "")
        if (source.id == "local") items.forEach { container.tags.pathRemoved(it.path) }
        return result
    }

    fun delete(items: List<FileEntry>, source: FileSource, onDone: () -> Unit) {
        val trash = usesTrash(source, items)
        job = opScope.launch(Dispatchers.Main.immediate) {
            try {
                val result = deleteItems(source, items, trash)
                if (result.failed.isEmpty()) toast(if (trash) R.string.done_trash else R.string.done_delete)
                else toast(R.string.op_failed, result.failed.joinToString { it.first })
            } finally {
                operation = null
                finished(onDone)
            }
        }
    }

    // ------------------------------------------------------------------ opening files

    private fun isDirectLocal(source: FileSource, path: String) =
        source.id == "local" && !container.localSource.isRestricted(path) && java.io.File(path).canRead()

    /** Opens a file with another app. Remote media is streamed, other remote files are cached. */
    fun openFile(source: FileSource, entry: FileEntry, chooser: Boolean = false, siblings: List<FileEntry> = listOf(entry)) {
        // Photos, videos and music: Pliko's own viewer/players unless another app is chosen in Settings.
        if (!chooser) {
            fun ref(e: FileEntry) = app.pliko.media.MediaRef(
                e.name, source.id, e.path, e.size, e.path.takeIf { isDirectLocal(source, it) },
            )
            val kind = app.pliko.media.MediaKind.of(entry.name)
            if (kind != null && app.pliko.media.MediaOpener.open(context, ref(entry), siblings.filter { !it.isDirectory && app.pliko.media.MediaKind.of(it.name) == kind }.map(::ref))) return
        }
        if (isDirectLocal(source, entry.path)) {
            app.pliko.util.FileIntents.open(context, entry, chooser)
            return
        }
        if (app.pliko.core.fs.MimeTypes.isMedia(entry.name)) {
            scope.launch(Dispatchers.Main.immediate) {
                val url = withContext(Dispatchers.IO) { runCatching { container.localServers.streamUrl(source, entry.path) }.getOrNull() }
                if (url == null) toast(R.string.op_failed, "stream") else app.pliko.util.FileIntents.openUri(context, android.net.Uri.parse(url), entry.name, chooser)
            }
            return
        }
        withLocalCopy(source, entry) { file ->
            app.pliko.util.FileIntents.openFile(context, file, entry.name, chooser)
            if (!source.readOnly) synchronized(edits) { edits += RemoteEdit(source, entry.path, file, file.lastModified()) }
        }
    }

    /** Uploads cached remote files that another app changed (call when the screen resumes). */
    fun syncBackEdits() {
        val changed = synchronized(edits) {
            val c = edits.filter { it.file.exists() && it.file.lastModified() != it.modified }
            edits.removeAll(c)
            c
        }
        if (changed.isEmpty()) return
        scope.launch(Dispatchers.Main.immediate) {
            for (e in changed) {
                val ok = withContext(Dispatchers.IO) {
                    runCatching { e.file.inputStream().use { input -> e.source.openOutput(e.path).use { input.copyTo(it) } } }.isSuccess
                }
                if (ok) {
                    toast(R.string.remote_saved, e.file.name)
                    synchronized(edits) { edits += RemoteEdit(e.source, e.path, e.file, e.file.lastModified()) }
                } else {
                    toast(R.string.op_failed, e.file.name)
                }
            }
        }
    }

    /** Gives a local java.io.File for [entry], downloading it to the cache when needed. */
    fun withLocalCopy(source: FileSource, entry: FileEntry, onReady: (java.io.File) -> Unit) {
        if (isDirectLocal(source, entry.path)) {
            onReady(java.io.File(entry.path))
            return
        }
        job = opScope.launch(Dispatchers.Main.immediate) {
            holding(source) {
                operation = OperationUi(R.string.downloading, 0f, entry.name)
                try {
                    val file = withArchivePassword(source) { withContext(Dispatchers.IO) {
                        val dir = java.io.File(context.cacheDir, "open/" + Integer.toHexString((source.id + entry.path).hashCode()))
                        dir.mkdirs()
                        val target = java.io.File(dir, entry.name)
                        val total = entry.size.coerceAtLeast(1)
                        var done = 0L
                        source.openInput(entry.path).use { input ->
                            target.outputStream().use { out ->
                                val buf = ByteArray(128 * 1024)
                                while (true) {
                                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    operation = OperationUi(R.string.downloading, if (entry.size < 0) null else (done.toFloat() / total).coerceAtMost(1f), entry.name)
                                }
                            }
                        }
                        target
                    } } ?: return@launch
                    operation = null
                    onReady(file)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(R.string.op_failed, e.message ?: "")
                } finally {
                    operation = null
                }
            }
        }
    }

    // ------------------------------------------------------------------ archives

    private suspend fun askPassword(name: String, wrong: Boolean): String? {
        val req = PasswordRequest(name, wrong)
        passwordRequest = req
        return try {
            req.answer.await()
        } finally {
            passwordRequest = null
        }
    }

    fun answerPassword(value: String?) {
        passwordRequest?.answer?.complete(value)
    }

    /** Opens an archive as a browsable read-only source; [onOpened] receives its source id. */
    fun openArchive(source: FileSource, entry: FileEntry, onOpened: (String) -> Unit) {
        withLocalCopy(source, entry) { file ->
            scope.launch(Dispatchers.Main.immediate) {
                var password: String? = null
                var wrong = false
                while (true) {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            val reader = app.pliko.core.archive.Archives.open(file, entry.name, password)
                            reader.items // forces listing so encrypted headers fail here
                            reader
                        }
                    }
                    val reader = result.getOrNull()
                    if (reader != null) {
                        val id = container.sources.newArchiveId()
                        container.sources.registerArchive(
                            app.pliko.core.archive.ArchiveFileSource(id, reader) { pw -> app.pliko.core.archive.Archives.open(file, entry.name, pw) },
                        )
                        archiveNames[id] = entry.name
                        archivePasswords[id] = password
                        onOpened(id)
                        return@launch
                    }
                    val err = result.exceptionOrNull()
                    if (err is app.pliko.core.fs.PasswordRequiredException) {
                        wrong = err.wrongPassword || password != null
                        password = askPassword(entry.name, wrong) ?: return@launch
                        continue
                    }
                    toast(R.string.archive_error, err?.message ?: "")
                    return@launch
                }
            }
        }
    }

    private val archivePasswords = HashMap<String, String?>()
    private val archiveNames = HashMap<String, String>()

    /**
     * Runs [block]; when an archive's contents turn out to be encrypted, asks for the password,
     * reopens the archive with it and tries again. Returns null when the user cancels.
     */
    private suspend fun <T> withArchivePassword(source: FileSource, block: suspend () -> T): T? {
        var wrong = false
        while (true) {
            try {
                return block()
            } catch (e: app.pliko.core.fs.PasswordRequiredException) {
                val archive = source as? app.pliko.core.archive.ArchiveFileSource
                if (archive == null || !archive.canAskPassword) throw e
                val pw = askPassword(archiveNames[archive.id] ?: archive.id, wrong) ?: return null
                withContext(Dispatchers.IO) { archive.usePassword(pw) }
                archivePasswords[archive.id] = pw
                wrong = true
            }
        }
    }

    /** Extracts [selection] (archive paths, null = all) of an opened archive into [targetDir] of [target]. */
    fun extract(archiveSourceId: String, selection: List<String>?, target: FileSource, targetDir: String, onDone: () -> Unit) {
        val archive = container.sources.get(archiveSourceId) as? app.pliko.core.archive.ArchiveFileSource ?: return
        job = opScope.launch(Dispatchers.Main.immediate) {
            holding(archive) {
                var remembered: ConflictChoice? = null
                operation = OperationUi(R.string.extracting, 0f, "")
                try {
                    val result = withArchivePassword(archive) { withContext(Dispatchers.IO) {
                        if (target.stat(targetDir) == null) target.createDirectory(targetDir)
                        var shownAt = 0L
                        var latest: app.pliko.core.fs.Progress? = null
                        fun show(p: app.pliko.core.fs.Progress) {
                            operation = OperationUi(R.string.extracting, p.fraction, p.currentName, bytes = ByteCount(p.doneBytes, p.totalBytes))
                        }
                        app.pliko.core.archive.ArchiveTools.extract(
                            archive.reader, selection, target, targetDir,
                            onConflict = { name ->
                                remembered ?: withContext(Dispatchers.Main) {
                                    val req = ConflictRequest(name, false)
                                    conflict = req
                                    val reply = req.answer.await()
                                    conflict = null
                                    if (reply.all) remembered = reply.choice
                                    reply.choice
                                }
                            },
                            onProgress = { p ->
                                // Every 128 KB would redraw the counter in every frame: unreadable, and it slows the unpacking.
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (now - shownAt >= 100) { shownAt = now; show(p) }
                                latest = p
                            },
                        ).also { latest?.let(::show) }
                    } } ?: return@launch
                    if (result.failed.isEmpty()) toast(R.string.done_extract) else toast(R.string.op_failed, result.failed.joinToString { it.first })
                } catch (e: app.pliko.core.fs.PasswordRequiredException) {
                    toast(R.string.archive_wrong_password)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(R.string.op_failed, e.message ?: "")
                } finally {
                    operation = null
                    conflict = null
                    finished(onDone)
                }
            }
        }
    }

    /** Extracts a not-yet-opened archive file (from the normal file list). */
    fun extractFile(source: FileSource, entry: FileEntry, target: FileSource, targetDir: String, onDone: () -> Unit) {
        openArchive(source, entry) { id ->
            extract(id, null, target, targetDir) {
                container.sources.closeArchive(id)
                finished(onDone)
            }
        }
    }

    fun compress(
        source: FileSource,
        items: List<FileEntry>,
        targetDir: String,
        name: String,
        format: app.pliko.core.archive.ArchiveFormat,
        password: String?,
        options: CompressOptions = CompressOptions(),
        onDone: () -> Unit,
    ) {
        job = opScope.launch(Dispatchers.Main.immediate) {
            holding(source) {
                operation = OperationUi(R.string.compressing, 0f, name)
                val tmp = java.io.File(context.cacheDir, "compress/" + System.nanoTime() + "/" + name)
                try {
                    withContext(Dispatchers.IO) {
                        tmp.parentFile!!.mkdirs()
                        val directTarget = isDirectLocal(source, targetDir) && java.io.File(targetDir).canWrite()
                        val out = if (directTarget) java.io.File(targetDir, name) else tmp
                        app.pliko.core.archive.ArchiveTools.create(format, source, items, out, password) { p ->
                            operation = OperationUi(R.string.compressing, if (p.totalBytes > 0) p.doneBytes.toFloat() / p.totalBytes else null, p.currentName)
                        }
                        if (options.test) {
                            operation = OperationUi(R.string.testing_archive, 0f, name)
                            app.pliko.core.archive.ArchiveTools.verify(out, name, password, source, items) { p ->
                                operation = OperationUi(R.string.testing_archive, if (p.totalBytes > 0) p.doneBytes.toFloat() / p.totalBytes else null, p.currentName)
                            }
                        }
                        if (!directTarget) {
                            tmp.inputStream().use { input -> source.openOutput(app.pliko.core.fs.PathUtils.join(targetDir, name)).use { input.copyTo(it, 128 * 1024) } }
                        }
                    }
                    if (options.deleteSources) {
                        val trash = usesTrash(source, items)
                        val result = deleteItems(source, items, trash)
                        if (result.failed.isNotEmpty()) toast(R.string.op_failed, result.failed.joinToString { it.first })
                        else toast(if (trash) R.string.done_compress_trash else R.string.done_compress_deleted, name)
                    } else {
                        toast(if (options.test) R.string.done_compress_tested else R.string.done_compress, name)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: app.pliko.core.archive.ArchiveTools.ArchiveTestException) {
                    // The broken archive is not kept, and nothing was deleted.
                    if (isDirectLocal(source, targetDir)) java.io.File(targetDir, name).delete()
                    toast(R.string.archive_test_failed, e.message ?: "")
                } catch (e: Exception) {
                    toast(R.string.op_failed, e.message ?: "")
                } finally {
                    tmp.parentFile?.deleteRecursively()
                    operation = null
                    finished(onDone)
                }
            }
        }
    }

    // ------------------------------------------------------------------ permissions

    /** chmod on FTP / SFTP, optionally into folders. */
    fun setPermissions(
        source: FileSource,
        items: List<FileEntry>,
        mode: Int,
        recursive: Boolean,
        target: app.pliko.core.fs.PermissionTarget,
        onDone: () -> Unit,
    ) {
        job = opScope.launch(Dispatchers.Main.immediate) {
            operation = OperationUi(R.string.changing_permissions, null, items.firstOrNull()?.name ?: "")
            try {
                val failed = withContext(Dispatchers.IO) {
                    app.pliko.core.fs.Permissions.apply(source, items, mode, recursive, target) { name, done ->
                        // Total is unknown when going into folders; without that, a plain fraction.
                        operation = OperationUi(R.string.changing_permissions, if (recursive) null else done.toFloat() / items.size, name)
                    }
                }
                if (failed.isEmpty()) toast(R.string.done_permissions, app.pliko.core.fs.Permissions.octal(mode))
                else toast(R.string.op_failed, failed.take(5).joinToString { "${it.first}: ${it.second}" })
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(R.string.op_failed, e.message ?: "")
            } finally {
                operation = null
                finished(onDone)
            }
        }
    }

    // ------------------------------------------------------------------ convert

    /** Converts [items] of [source] to [target]; results go next to them in [targetDir]. */
    fun convert(
        source: FileSource,
        items: List<FileEntry>,
        targetDir: String,
        target: app.pliko.convert.ConvertTarget,
        options: app.pliko.convert.ConvertOptions,
        onDone: () -> Unit,
    ) {
        job = opScope.launch(Dispatchers.Main.immediate) {
            holding(source) {
                operation = OperationUi(R.string.converting, 0f, items.firstOrNull()?.name ?: "")
                val work = java.io.File(context.cacheDir, "convert/" + System.nanoTime())
                try {
                    val result = withContext(Dispatchers.IO) {
                        work.mkdirs()
                        val directOut = isDirectLocal(source, targetDir) && java.io.File(targetDir).canWrite()
                        val outDir = if (directOut) java.io.File(targetDir) else java.io.File(work, "out").apply { mkdirs() }
                        // Remote files are converted from a local copy.
                        val inputs = items.mapIndexed { i, e ->
                            val file = if (isDirectLocal(source, e.path)) java.io.File(e.path) else {
                                operation = OperationUi(R.string.downloading, i.toFloat() / items.size, e.name)
                                java.io.File(work, "in$i-" + e.name).also { f -> source.openInput(e.path).use { input -> f.outputStream().use { input.copyTo(it, 128 * 1024) } } }
                            }
                            app.pliko.convert.Converter.Input(file, e.name)
                        }
                        val r = app.pliko.convert.Converter.run(
                            context, inputs, target, options, outDir,
                            taken = { name -> !directOut && source.stat(app.pliko.core.fs.PathUtils.join(targetDir, name)) != null },
                        ) { name, f -> operation = OperationUi(R.string.converting, f, name) }
                        if (!directOut) {
                            fun upload(f: java.io.File, dir: String) {
                                val path = app.pliko.core.fs.PathUtils.join(dir, f.name)
                                if (f.isDirectory) {
                                    source.createDirectory(path)
                                    f.listFiles()?.sortedBy { it.name }?.forEach { upload(it, path) }
                                } else {
                                    f.inputStream().use { input -> source.openOutput(path).use { input.copyTo(it, 128 * 1024) } }
                                }
                            }
                            r.created.forEach { upload(it, targetDir) }
                        }
                        r
                    }
                    when {
                        result.failed.isNotEmpty() -> toast(R.string.convert_failed, result.failed.joinToString { "${it.first}: ${it.second}" })
                        result.created.size == 1 -> toast(R.string.done_compress, result.created.first().name)
                        else -> toast(R.string.done_convert_many, result.created.size)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(R.string.op_failed, e.message ?: "")
                } finally {
                    work.deleteRecursively()
                    operation = null
                    finished(onDone)
                }
            }
        }
    }

    // ------------------------------------------------------------------ vault

    fun moveToVault(source: FileSource, items: List<FileEntry>, onDone: () -> Unit) {
        val files = items.filter { !it.isDirectory }
        job = opScope.launch(Dispatchers.Main.immediate) {
            operation = OperationUi(R.string.moving_to_vault, 0f, files.firstOrNull()?.name ?: "")
            var failed = 0
            try {
                val total = files.sumOf { it.size.coerceAtLeast(0) }.coerceAtLeast(1)
                var done = 0L
                withContext(Dispatchers.IO) {
                    for (f in files) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        try {
                            source.openInput(f.path).use { input ->
                                container.vault.vault.add(f.name, f.path, f.lastModified, input) { n ->
                                    done += n
                                    operation = OperationUi(R.string.moving_to_vault, done.toFloat() / total, f.name)
                                }
                            }
                            source.delete(f.path)
                            if (source.id == "local") container.tags.pathRemoved(f.path)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            failed++
                        }
                    }
                }
                container.vault.lock() // the vault stays locked outside its own screen
                if (failed == 0) toast(R.string.done_vault) else toast(R.string.op_failed, failed.toString())
            } finally {
                operation = null
                finished(onDone)
            }
        }
    }

    /** Returns an error string resource, or null when the name is fine. */
    fun validateName(name: String, dir: String, source: FileSource, original: String? = null, known: List<FileEntry> = emptyList()): Int? =
        when (FileNames.validate(name)) {
            FileNames.Problem.EMPTY -> R.string.name_empty
            FileNames.Problem.ILLEGAL_CHAR, FileNames.Problem.DOT_ONLY -> R.string.name_illegal
            FileNames.Problem.TOO_LONG -> R.string.name_too_long
            null -> if (name.trim() != original && name.trim().lowercase() != original?.lowercase() &&
                nameTaken(name.trim(), dir, source, known)) R.string.name_exists else null
        }

    // Called while typing (main thread): only local storage is asked directly, other sources
    // (network, cloud, root shell) are checked against the listing already on screen.
    private fun nameTaken(name: String, dir: String, source: FileSource, known: List<FileEntry>): Boolean =
        if (source.id == "local" && !container.localSource.isRestricted(dir)) source.exists(PathUtils.join(dir, name))
        else known.any { it.name.equals(name, ignoreCase = true) }

    fun createFolder(source: FileSource, dir: String, name: String, onDone: () -> Unit) {
        scope.launch(Dispatchers.Main.immediate) {
            val r = withContext(Dispatchers.IO) { runCatching { source.createDirectory(PathUtils.join(dir, name.trim())) } }
            r.onFailure { toast(R.string.op_failed, it.message ?: "") }
            finished(onDone)
        }
    }

    fun rename(source: FileSource, entry: FileEntry, newName: String, onDone: () -> Unit) {
        scope.launch(Dispatchers.Main.immediate) {
            val r = withContext(Dispatchers.IO) { runCatching { source.rename(entry.path, newName.trim()) } }
            r.onSuccess { if (source.id == "local") container.tags.pathChanged(entry.path, it.path) }
            r.onFailure { toast(R.string.op_failed, it.message ?: "") }
            finished(onDone)
        }
    }
}
