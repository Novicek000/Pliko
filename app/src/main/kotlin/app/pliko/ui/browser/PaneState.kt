package app.pliko.ui.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileSource
import app.pliko.core.fs.PathUtils
import app.pliko.core.fs.SortOrder
import app.pliko.core.fs.Sorting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** State of one browsing pane. Split view simply uses two of these. */
class PaneState(
    val source: FileSource,
    val rootPath: String,
    val rootLabel: String,
    startPath: String,
    private val scope: CoroutineScope,
) {
    var path by mutableStateOf(PathUtils.normalize(startPath))
        private set
    var entries by mutableStateOf<List<FileEntry>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf(false)
        private set

    var sort by mutableStateOf(SortOrder())
    var showHidden by mutableStateOf(false)

    val selection = mutableStateMapOf<String, FileEntry>()
    val selectionMode: Boolean get() = selection.isNotEmpty() || forcedSelectionMode
    var forcedSelectionMode by mutableStateOf(false)

    /** Remembered scroll position per folder, so going back restores it. */
    val scrollMemory = HashMap<String, Pair<Int, Int>>()

    var searchQuery by mutableStateOf<String?>(null)
    var searchResults by mutableStateOf<List<FileEntry>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set
    private var searchJob: Job? = null
    private var loadJob: Job? = null

    private var raw: List<FileEntry> = emptyList()

    val visible: List<FileEntry>
        get() = entries

    fun refresh() {
        loadJob?.cancel()
        val target = path
        loadJob = scope.launch(Dispatchers.Main.immediate) {
            loading = true
            val result = withContext(Dispatchers.IO) { runCatching { source.list(target) } }
            if (target != path) return@launch
            result.onSuccess {
                raw = it
                error = false
            }.onFailure {
                raw = emptyList()
                error = true
            }
            applyView()
            selection.keys.retainAll(entries.map { it.path }.toSet())
            loading = false
        }
    }

    fun applyView() {
        val filtered = if (showHidden) raw else raw.filterNot { it.isHidden }
        entries = Sorting.sort(filtered, sort)
    }

    fun navigateTo(newPath: String) {
        val n = PathUtils.normalize(newPath)
        if (!PathUtils.isSameOrDescendant(rootPath, n)) return
        clearSelection()
        closeSearch()
        path = n
        raw = emptyList()
        entries = emptyList()
        refresh()
    }

    /** Goes one folder up. Returns false at the root of this location. */
    fun up(): Boolean {
        if (PathUtils.normalize(path) == PathUtils.normalize(rootPath)) return false
        navigateTo(PathUtils.parent(path) ?: return false)
        return true
    }

    fun toggle(entry: FileEntry) {
        if (selection.containsKey(entry.path)) selection.remove(entry.path) else selection[entry.path] = entry
    }

    fun selectAll() {
        val list = if (searchQuery != null) searchResults else entries
        if (selection.size == list.size) selection.clear() else list.forEach { selection[it.path] = it }
    }

    fun clearSelection() {
        selection.clear()
        forcedSelectionMode = false
    }

    fun search(query: String) {
        searchQuery = query
        searchJob?.cancel()
        if (query.isBlank()) {
            searchResults = emptyList()
            searching = false
            return
        }
        val base = path
        searchJob = scope.launch(Dispatchers.Main.immediate) {
            searching = true
            val found = mutableListOf<FileEntry>()
            withContext(Dispatchers.IO) {
                val stack = ArrayDeque<String>().apply { add(base) }
                while (stack.isNotEmpty() && found.size < 500) {
                    ensureActive()
                    val dir = stack.removeLast()
                    val children = runCatching { source.list(dir) }.getOrNull() ?: continue
                    for (c in children) {
                        if (!showHidden && c.isHidden) continue
                        if (c.name.contains(query, ignoreCase = true)) found += c
                        if (c.isDirectory) stack.add(c.path)
                    }
                }
            }
            searchResults = Sorting.sort(found, sort)
            searching = false
        }
    }

    fun closeSearch() {
        searchJob?.cancel()
        searchQuery = null
        searchResults = emptyList()
        searching = false
    }
}
