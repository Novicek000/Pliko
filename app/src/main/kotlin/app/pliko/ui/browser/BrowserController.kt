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
import app.pliko.core.archive.ArchiveEdit
import app.pliko.core.archive.ArchiveFileSource
import app.pliko.core.archive.ArchiveLocation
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
import kotlinx.coroutines.sync.withLock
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
    /** File operations outlive the screen, so "W tle" lets the user keep browsing (even elsewhere). */
    private val opScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate)
    private val edits = mutableListOf<RemoteEdit>()

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun show(text: String) {
        mainHandler.post { app.pliko.util.MainToast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show() }
    }

    private fun toast(@StringRes res: Int, vararg args: Any) = show(context.getString(res, *args))

    /** One running file operation. Several can run at once, also from the same screen. */
    private inner class Op {
        lateinit var job: Job

        /** What the progress dialog, the small bar and the notification show; null = ended. */
        var operation: OperationUi? = null
            set(value) {
                field = value
                if (value == null) app.pliko.transfer.Transfers.finish(this)
                else app.pliko.transfer.Transfers.update(context.applicationContext, context.getString(value.title), value.currentName, value.fraction, value.title, value.bytes, key = this) { job.cancel() }
            }

        /** A toast that is also the operation's result in the notification. */
        fun toast(@StringRes res: Int, vararg args: Any) {
            val text = context.getString(res, *args)
            app.pliko.transfer.Transfers.message(text, this)
            show(text)
        }

        /** Asks what to do with an existing file. */
        suspend fun ask(request: ConflictRequest): ConflictReply = withContext(Dispatchers.Main) { OperationQuestions.ask(request, this@Op) }
    }

    private fun start(block: suspend Op.() -> Unit) {
        val op = Op()
        op.job = opScope.launch(Dispatchers.Main.immediate, kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                op.block()
            } catch (e: OutOfMemoryError) {
                // The operation has cleaned up after itself; the app and the other operations go on.
                toast(R.string.op_failed, e.message ?: "")
            }
        }
        op.job.start()
    }

    /** Every operation ends here: lists everywhere refresh (FileChanges), then the caller's callback. */
    private fun finished(onDone: () -> Unit) {
        FileChanges.bump()
        onDone()
    }

    /**
     * Keeps archive sources open for the whole operation: "W tle" lets the user leave the archive
     * screen, which would otherwise close the archive under the running job ("read failed").
     */
    private inline fun <T> holding(vararg sources: FileSource?, block: () -> T): T {
        // An archive inside another one needs the outer one too: changes are saved into it.
        val ids = sources.flatMap { s -> generateSequence(s) { (it as? ArchiveFileSource)?.location?.origin }.map { it.id } }.filter { it.startsWith("archive:") }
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
        /** The message at the end, when not "Skopiowano" / "Przeniesiono". */
        @StringRes done: Int? = null,
        /** Everything was copied; true = the operation had been sent to the background. */
        onSuccess: ((background: Boolean) -> Unit)? = null,
        onDone: () -> Unit,
    ) {
        if (items.isEmpty()) return
        start {
            holding(from, to) {
                var remembered: ConflictChoice? = null
                // Names typed in "Zmień nazwę", per source path.
                val typedNames = java.util.concurrent.ConcurrentHashMap<String, String>()
                val title = if (move) R.string.moving else R.string.copying
                var succeeded = false
                operation = OperationUi(title, 0f, items.first().name)

                suspend fun copy(from: FileSource, to: FileSource, deleteSource: Boolean) = withContext(Dispatchers.IO) {
                    container.fileOperations.copy(
                        from = from,
                        items = items,
                        to = to,
                        targetDir = targetDir,
                        deleteSource = deleteSource,
                        onConflict = { entry ->
                            remembered ?: run {
                                val suggested = FileNames.uniqueName(entry.name, entry.isDirectory) {
                                    runCatching { to.exists(PathUtils.join(targetDir, it)) }.getOrDefault(false)
                                }
                                val reply = ask(ConflictRequest(entry.name, entry.isDirectory, suggested, PathUtils.name(targetDir).ifEmpty { targetDir }))
                                if (reply.all) remembered = reply.choice
                                reply.name?.let { typedNames[entry.path] = it }
                                reply.choice
                            }
                        },
                        chosenName = { entry -> typedNames[entry.path] },
                        onProgress = { p ->
                            val f = if (p.totalBytes > 0) p.doneBytes.toFloat() / p.totalBytes else null
                            operation = OperationUi(title, f, p.currentName)
                        },
                    )
                }

                try {
                    val fromArchive = from as? ArchiveFileSource
                    val toArchive = to as? ArchiveFileSource
                    if (move && toArchive != null && items.any { holds(from, it, toArchive) }) throw FileOperations.InvalidTargetException("archive into itself")
                    if (fromArchive != null) readable(fromArchive, items.map { it.path }) ?: return@start
                    val result = when {
                        fromArchive == null && toArchive == null -> copy(from, to, move)
                        // Also when the two panes show the same archive, opened twice.
                        toArchive != null && toArchive.editing === fromArchive?.editing -> changeArchive(toArchive) { e -> copy(e, e, move) } ?: return@start
                        else -> {
                            // The originals go only once the copies are safely written.
                            val copied = reading(from, toArchive) {
                                if (toArchive != null) changeArchive(toArchive) { e -> copy(from, e, false) } else copy(from, to, false)
                            } ?: return@start
                            val failed = when {
                                !move || copied.done.isEmpty() -> emptyList()
                                fromArchive != null -> {
                                    changeArchive(fromArchive) { e -> copied.done.forEach { e.delete(it.path) } } ?: return@start
                                    emptyList()
                                }
                                else -> withContext(Dispatchers.IO) { container.fileOperations.delete(from, copied.done).failed }
                            }
                            copied.copy(failed = copied.failed + failed)
                        }
                    }
                    if (move && from.id == "local") {
                        for (item in items) {
                            if (to.id == "local") container.tags.pathChanged(item.path, PathUtils.join(targetDir, item.name))
                            else if (item in result.done) container.tags.pathRemoved(item.path)
                        }
                    }
                    if (result.failed.isEmpty()) {
                        if (done == null || result.succeeded > 0) toast(done ?: if (move) R.string.done_move else R.string.done_copy)
                        succeeded = true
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
                    val background = app.pliko.transfer.Transfers.inBackground(this@start)
                    operation = null
                    finished(onDone)
                    if (succeeded) onSuccess?.invoke(background)
                }
            }
        }
    }

    // ------------------------------------------------------------------ changing archives

    /** True when [item] of [source] is the file of [archive], or a folder (or another archive) it lies in. */
    private fun holds(source: FileSource, item: FileEntry, archive: ArchiveFileSource): Boolean =
        generateSequence(archive) { it.location?.origin as? ArchiveFileSource }
            .any { a -> a.location?.let { it.origin?.id == source.id && PathUtils.isSameOrDescendant(item.path, it.originPath) } == true }

    /**
     * Runs [block], which reads from [source]. An archive must not be written anew meanwhile (the user may delete
     * something in it while it is being unpacked in the background), so changes to it wait until the end.
     */
    private suspend fun <T> reading(source: FileSource, into: ArchiveFileSource? = null, block: suspend () -> T): T {
        val archive = source as? ArchiveFileSource ?: return block()
        // Writing an archive that lies in [source] changes [source] too.
        val inside = generateSequence(into) { it.location?.origin as? ArchiveFileSource }.any { it.editing === archive.editing }
        return if (inside) block() else archive.editing.withLock { block() }
    }

    /** Asks for the password when the files at [paths] need one. Returns null when the user gave up. */
    private suspend fun Op.readable(archive: ArchiveFileSource, paths: List<String>): Unit? =
        withArchivePassword(archive, this) { withContext(Dispatchers.IO) { archive.checkReadable(paths) } }

    /**
     * Makes changes to [archive] with [block] and writes them all at once: like in WinRAR or 7-Zip nothing has to
     * be unpacked and packed by hand. Returns null when the user did not give the password it takes.
     */
    private suspend fun <T> Op.changeArchive(archive: ArchiveFileSource, block: suspend (ArchiveEdit) -> T): T? = archive.editing.withLock {
        val edit = withContext(Dispatchers.IO) { archive.edit() }
        try {
            val result = withContext(Dispatchers.IO) { block(edit) }
            if (edit.changed) {
                operation = OperationUi(R.string.saving_archive, 0f, archive.name)
                withArchivePassword(archive, this) {
                    withContext(Dispatchers.IO) {
                        var shownAt = 0L
                        edit.commit { p ->
                            ensureActive()
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - shownAt >= 100) {
                                shownAt = now
                                operation = OperationUi(R.string.saving_archive, p.fraction, p.currentName)
                            }
                        }
                    }
                } ?: return@withLock null
            }
            result
        } finally {
            edit.close()
        }
    }

    /** One small change (rename, new folder...) of an archive, with progress: a big one takes a while to write. */
    private fun changeArchiveNow(archive: ArchiveFileSource, name: String, onDone: () -> Unit, @StringRes done: Int? = null, change: suspend (ArchiveEdit) -> Unit) = start {
        holding(archive) {
            operation = OperationUi(R.string.saving_archive, 0f, name)
            try {
                changeArchive(archive, change) ?: return@start
                if (done != null) toast(done)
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

    /** Sends a changed archive back to [path] of [source], from where it was opened. */
    private fun publish(source: FileSource, path: String, file: java.io.File) {
        fun write(to: String) { file.inputStream().use { input -> source.openOutput(to).use { input.copyTo(it, 128 * 1024) } } }
        // Servers and USB drives: a broken connection must not leave half an archive in place of the good one.
        if (!source.id.startsWith("net:") && !source.id.startsWith(app.pliko.storage.UsbDrives.PREFIX)) return write(path)
        val dir = PathUtils.parent(path) ?: "/"
        val name = PathUtils.name(path)
        val new = ".pliko-" + java.util.UUID.randomUUID().toString().take(8)
        val old = "$new-old"
        try {
            write(PathUtils.join(dir, new))
            val sent = source.stat(PathUtils.join(dir, new))?.size ?: -1
            if (sent >= 0 && sent != file.length()) throw java.io.IOException("$sent / ${file.length()} B")
            source.rename(path, old)
            try {
                source.rename(PathUtils.join(dir, new), name)
            } catch (e: Exception) {
                source.rename(PathUtils.join(dir, old), name)
                throw e
            }
            runCatching { source.delete(PathUtils.join(dir, old)) }
        } catch (e: Exception) {
            runCatching { source.delete(PathUtils.join(dir, new)) }
            throw e
        }
    }

    /** Runs [onReady] once [entry] can be read, asking for the archive's password first when it has one. */
    fun whenReadable(source: FileSource, entry: FileEntry, onReady: () -> Unit) {
        val archive = source as? ArchiveFileSource ?: return onReady()
        scope.launch(Dispatchers.Main.immediate) {
            try {
                withArchivePassword(archive, archive) { withContext(Dispatchers.IO) { archive.checkReadable(listOf(entry.path)) } } ?: return@launch
                onReady()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(R.string.op_failed, e.message ?: "")
            }
        }
    }

    /** "Dodaj pliki": copies files chosen in the system's file picker into [dir] of [target]. */
    fun addPicked(uris: List<android.net.Uri>, target: FileSource, dir: String, onDone: () -> Unit) {
        scope.launch(Dispatchers.Main.immediate) {
            val picked = app.pliko.data.PickedFiles(context.applicationContext, uris)
            val items = withContext(Dispatchers.IO) { picked.list("/") }
            transfer(items, picked, target, dir, move = false, onDone = onDone)
        }
    }

    /** True when deleting from [source] moves items to "Ostatnio usunięte" instead. */
    fun usesTrash(source: FileSource, items: List<FileEntry>): Boolean =
        source.id == "local" && container.settings.current.trashEnabled &&
            items.none {
                container.localSource.isRestricted(it.path) || it.path.contains("/" + app.pliko.core.trash.Trash.TRASH_DIR) || container.storageMonitor.isOnUsb(it.path)
            }

    /** Deletes [items] (to "Ostatnio usunięte" when [trash]) with progress; runs the work on IO. */
    private suspend fun Op.deleteItems(source: FileSource, items: List<FileEntry>, trash: Boolean): app.pliko.core.fs.OperationResult {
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
        if (source is ArchiveFileSource) {
            changeArchiveNow(source, items.firstOrNull()?.name ?: return, onDone, R.string.done_delete) { e -> items.forEach { e.delete(it.path) } }
            return
        }
        val trash = usesTrash(source, items)
        start {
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
        editCopy(source, entry) { file -> app.pliko.util.FileIntents.openFile(context, file, entry.name, chooser) }
    }

    /** Gives [open] a local copy of [entry]; when it is changed, [syncBackEdits] saves it back. */
    internal fun editCopy(source: FileSource, entry: FileEntry, open: (java.io.File) -> Unit) = withLocalCopy(source, entry) { file ->
        if (!source.readOnly) synchronized(edits) { edits += RemoteEdit(source, entry.path, file, file.lastModified()) }
        open(file)
    }

    /** Saves files that another app changed back to their server, cloud or archive (call when the screen resumes). */
    fun syncBackEdits() {
        val changed = synchronized(edits) {
            val c = edits.filter { it.file.exists() && it.file.lastModified() != it.modified }
            edits.removeAll(c)
            c
        }
        if (changed.isEmpty()) return
        fun watchAgain(e: RemoteEdit, modified: Long) = synchronized(edits) { edits += RemoteEdit(e.source, e.path, e.file, modified) }
        for ((archive, files) in changed.filter { it.source is ArchiveFileSource }.groupBy { it.source as ArchiveFileSource }) {
            val times = files.map { it.file.lastModified() }
            start {
                holding(archive) {
                    operation = OperationUi(R.string.saving_archive, 0f, files.first().file.name)
                    var saved = false
                    try {
                        changeArchive(archive) { a -> files.forEachIndexed { i, e -> a.put(e.path, e.file.length(), times[i]) { e.file.inputStream() } } } ?: return@start
                        saved = true
                        toast(R.string.remote_saved, files.joinToString { it.file.name })
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toast(R.string.op_failed, files.joinToString { it.file.name } + ": " + (e.message ?: ""))
                    } finally {
                        operation = null
                        // Not saved: tried again when the user comes back next time.
                        files.forEachIndexed { i, e -> watchAgain(e, if (saved) times[i] else e.modified) }
                        finished {}
                    }
                }
            }
        }
        val remote = changed.filter { it.source !is ArchiveFileSource }
        if (remote.isEmpty()) return
        scope.launch(Dispatchers.Main.immediate) {
            for (e in remote) {
                val time = e.file.lastModified()
                val ok = withContext(Dispatchers.IO) {
                    runCatching { e.file.inputStream().use { input -> e.source.openOutput(e.path).use { input.copyTo(it) } } }.isSuccess
                }
                if (ok) toast(R.string.remote_saved, e.file.name) else toast(R.string.op_failed, e.file.name)
                watchAgain(e, if (ok) time else e.modified)
            }
        }
    }

    /** Gives a local java.io.File for [entry], downloading it to the cache when needed. */
    fun withLocalCopy(source: FileSource, entry: FileEntry, onReady: (java.io.File) -> Unit) {
        if (isDirectLocal(source, entry.path)) {
            onReady(java.io.File(entry.path))
            return
        }
        // The copy is about to be written again, which must not look like a change made in another app.
        synchronized(edits) { edits.removeAll { it.source === source && it.path == entry.path } }
        start {
            holding(source) {
                operation = OperationUi(R.string.downloading, 0f, entry.name)
                try {
                    val file = reading(source) { withArchivePassword(source, this) { withContext(Dispatchers.IO) {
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
                    } } } ?: return@start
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

    private suspend fun askPassword(name: String, wrong: Boolean, key: Any): String? = OperationQuestions.ask(PasswordRequest(name, wrong), key)

    /** Where the archive [entry] lives and how a changed one gets back there. */
    private fun archiveLocation(source: FileSource, entry: FileEntry, file: java.io.File): ArchiveLocation {
        val direct = isDirectLocal(source, entry.path)
        val writable = if (direct) {
            // An archive handed over by another app is only a copy: changes to it would be lost.
            file.parentFile?.canWrite() == true && !file.canonicalPath.startsWith(context.cacheDir.canonicalPath + "/")
        } else !source.readOnly
        return ArchiveLocation(file, entry.name, writable, source, entry.path, if (direct) null else ({ new -> publish(source, entry.path, new) }))
    }

    /** Opens an archive as a source that can be browsed (and changed, see [ArchiveFileSource]); [onOpened] receives its source id. */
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
                            ArchiveFileSource(id, reader, withContext(Dispatchers.IO) { archiveLocation(source, entry, file) }, password),
                        )
                        onOpened(id)
                        return@launch
                    }
                    val err = result.exceptionOrNull()
                    if (err is app.pliko.core.fs.PasswordRequiredException) {
                        wrong = err.wrongPassword || password != null
                        password = askPassword(entry.name, wrong, this@BrowserController) ?: return@launch
                        continue
                    }
                    toast(R.string.archive_error, err?.message ?: "")
                    return@launch
                }
            }
        }
    }

    /**
     * Runs [block]; when an archive's contents turn out to be encrypted, asks for the password,
     * reopens the archive with it and tries again. Returns null when the user cancels.
     */
    private suspend fun <T> withArchivePassword(source: FileSource, key: Any, block: suspend () -> T): T? {
        var wrong = false
        while (true) {
            try {
                return block()
            } catch (e: app.pliko.core.fs.PasswordRequiredException) {
                val archive = source as? ArchiveFileSource
                if (archive == null || !archive.canAskPassword) throw e
                val pw = askPassword(archive.name, wrong || e.wrongPassword, key) ?: return null
                withContext(Dispatchers.IO) { archive.usePassword(pw) }
                wrong = true
            }
        }
    }

    /** Extracts [selection] (archive paths, null = all) of an opened archive into [targetDir] of [target]. */
    fun extract(archiveSourceId: String, selection: List<String>?, target: FileSource, targetDir: String, onDone: () -> Unit) {
        val archive = container.sources.get(archiveSourceId) as? ArchiveFileSource ?: return
        start {
            holding(archive, target) {
                var remembered: ConflictChoice? = null
                operation = OperationUi(R.string.extracting, 0f, "")
                try {
                    suspend fun unpackTo(target: FileSource) = withArchivePassword(archive, this) { withContext(Dispatchers.IO) {
                        if (target.stat(targetDir) == null) target.createDirectory(targetDir)
                        var shownAt = 0L
                        var latest: app.pliko.core.fs.Progress? = null
                        fun show(p: app.pliko.core.fs.Progress) {
                            operation = OperationUi(R.string.extracting, p.fraction, p.currentName, bytes = ByteCount(p.doneBytes, p.totalBytes))
                        }
                        app.pliko.core.archive.ArchiveTools.extract(
                            archive.reader, selection, target, targetDir,
                            onConflict = { name ->
                                remembered ?: ask(ConflictRequest(name, false)).let { reply ->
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
                    } }
                    val result = reading(archive, target as? ArchiveFileSource) {
                        if (target is ArchiveFileSource) changeArchive(target) { e -> unpackTo(e) } else unpackTo(target)
                    } ?: return@start
                    if (result.failed.isEmpty()) toast(R.string.done_extract) else toast(R.string.op_failed, result.failed.joinToString { it.first })
                } catch (e: app.pliko.core.fs.PasswordRequiredException) {
                    toast(R.string.archive_wrong_password)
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
        start {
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
        start {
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
        start {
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
        start {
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
        if (source is ArchiveFileSource) return changeArchiveNow(source, name.trim(), onDone) { it.createDirectory(PathUtils.join(dir, name.trim())) }
        scope.launch(Dispatchers.Main.immediate) {
            val r = withContext(Dispatchers.IO) { runCatching { source.createDirectory(PathUtils.join(dir, name.trim())) } }
            r.onFailure { toast(R.string.op_failed, it.message ?: "") }
            finished(onDone)
        }
    }

    fun rename(source: FileSource, entry: FileEntry, newName: String, onDone: () -> Unit) {
        if (source is ArchiveFileSource) return changeArchiveNow(source, entry.name, onDone) { it.rename(entry.path, newName.trim()) }
        scope.launch(Dispatchers.Main.immediate) {
            val r = withContext(Dispatchers.IO) { runCatching { source.rename(entry.path, newName.trim()) } }
            r.onSuccess { if (source.id == "local") container.tags.pathChanged(entry.path, it.path) }
            r.onFailure { toast(R.string.op_failed, it.message ?: "") }
            finished(onDone)
        }
    }
}
