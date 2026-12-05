package app.pliko.ui.browser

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

data class OperationUi(@StringRes val title: Int, val fraction: Float?, val currentName: String)

class ConflictRequest(val name: String, val isDirectory: Boolean) {
    val answer = CompletableDeferred<Pair<ConflictChoice, Boolean>>()
}

/** Runs file operations for the browser screen (both panes) and exposes their UI state. */
class BrowserController(
    private val context: Context,
    private val container: AppContainer,
    private val scope: CoroutineScope,
) {
    var clipboard by mutableStateOf<Clipboard?>(null)
    var operation by mutableStateOf<OperationUi?>(null)
        private set
    var conflict by mutableStateOf<ConflictRequest?>(null)
        private set
    private var job: Job? = null

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun toast(@StringRes res: Int, vararg args: Any) {
        val text = context.getString(res, *args)
        mainHandler.post { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    }

    fun cancel() {
        job?.cancel()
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
        job = scope.launch(Dispatchers.Main.immediate) {
            var remembered: ConflictChoice? = null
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
                            remembered ?: withContext(Dispatchers.Main) {
                                val req = ConflictRequest(entry.name, entry.isDirectory)
                                conflict = req
                                val (choice, all) = req.answer.await()
                                conflict = null
                                if (all) remembered = choice
                                choice
                            }
                        },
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
                onDone()
            }
        }
    }

    fun delete(items: List<FileEntry>, source: FileSource, onDone: () -> Unit) {
        job = scope.launch(Dispatchers.Main.immediate) {
            operation = OperationUi(R.string.deleting, null, items.firstOrNull()?.name ?: "")
            try {
                val result = withContext(Dispatchers.IO) { container.fileOperations.delete(source, items) }
                if (result.failed.isEmpty()) toast(R.string.done_delete)
                else toast(R.string.op_failed, result.failed.joinToString { it.first })
            } finally {
                operation = null
                onDone()
            }
        }
    }

    /** Returns an error string resource, or null when the name is fine. */
    fun validateName(name: String, dir: String, source: FileSource, original: String? = null): Int? =
        when (FileNames.validate(name)) {
            FileNames.Problem.EMPTY -> R.string.name_empty
            FileNames.Problem.ILLEGAL_CHAR, FileNames.Problem.DOT_ONLY -> R.string.name_illegal
            FileNames.Problem.TOO_LONG -> R.string.name_too_long
            null -> if (name.trim() != original && name.trim().lowercase() != original?.lowercase() &&
                source.exists(PathUtils.join(dir, name.trim()))) R.string.name_exists else null
        }

    fun createFolder(source: FileSource, dir: String, name: String, onDone: () -> Unit) {
        scope.launch(Dispatchers.Main.immediate) {
            val r = withContext(Dispatchers.IO) { runCatching { source.createDirectory(PathUtils.join(dir, name.trim())) } }
            r.onFailure { toast(R.string.op_failed, it.message ?: "") }
            onDone()
        }
    }

    fun rename(source: FileSource, entry: FileEntry, newName: String, onDone: () -> Unit) {
        scope.launch(Dispatchers.Main.immediate) {
            val r = withContext(Dispatchers.IO) { runCatching { source.rename(entry.path, newName.trim()) } }
            r.onSuccess { if (source.id == "local") container.tags.pathChanged(entry.path, it.path) }
            r.onFailure { toast(R.string.op_failed, it.message ?: "") }
            onDone()
        }
    }
}
