package app.pliko.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import app.pliko.data.Category
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** A place that can be browsed: a source plus the folder treated as its top. */
data class Location(val sourceId: String, val rootPath: String, val label: String, val startPath: String = rootPath)

sealed interface Screen {
    data object Home : Screen
    data class Browser(
        val rootPath: String,
        val rootLabel: String,
        val startPath: String = rootPath,
        val startSearch: Boolean = false,
        val sourceId: String = "local",
        /** For archives: the archive file, so "extract all" knows where it lives. */
        val archive: ArchiveOrigin? = null,
        /** Path of an archive to open right away (from "Open with Pliko"). */
        val autoOpen: String? = null,
        /** Opened from the home screen's "Split view": both panes start at the home screen. */
        val split: Boolean = false,
    ) : Screen
    data class CategoryList(val category: Category) : Screen
    data class TagFiles(val tagId: String) : Screen
    data object Settings : Screen
    /** One section of Settings; [target] is the title of the option to point at (a string resource id). */
    data class SettingsPage(val section: app.pliko.ui.settings.SettingsSection, val target: Int? = null) : Screen
    data object Language : Screen
    data object Network : Screen
    data class ServerEdit(val id: String?) : Screen
    data object Cloud : Screen
    data object CloudKeys : Screen
    data object Trash : Screen
    data object Vault : Screen
    data object WebAccess : Screen
    data object NetworkDrive : Screen
    data object Sync : Screen
    data class SyncEdit(val id: String?) : Screen
    data object StorageAnalysis : Screen
    /** [save] is set for "Zapisz jako…": the file to save, shown with its name. */
    data class FolderPicker(val title: String, val requestId: Long, val save: app.pliko.ui.picker.SaveTarget? = null) : Screen
    data class TextEditor(val sourceId: String, val path: String, val name: String) : Screen
    data object WhatsNew : Screen
    /** The hidden mini game (20 taps on the home logo). */
    data object Game : Screen
    /** Swipe-to-clean for photos or, with [videos], for videos. */
    data class PhotoCleaner(val videos: Boolean = false) : Screen
    /** A memory card or USB drive: details, eject, format. [key] is StorageVolumeInfo.key. */
    data class Volume(val key: String, val label: String) : Screen
}

/** Where an opened archive came from. */
data class ArchiveOrigin(val sourceId: String, val path: String)

open class Navigator {
    val stack = mutableStateListOf<Screen>(Screen.Home)
    /** Selected bottom tab on the home screen, kept while other screens are open. */
    var homeTab by mutableIntStateOf(0)
    val current: Screen get() = stack.last()

    /**
     * Objects that live as long as a stack entry (not just while it is on screen), so a folder
     * browser keeps its place and running jobs when another screen is pushed on top of it.
     */
    private val retained = HashMap<Int, MutableMap<String, Any>>()

    open fun push(screen: Screen) {
        clearRetained(stack.size)
        stack.add(screen)
    }

    open fun pop(): Boolean {
        if (stack.size <= 1) return false
        paneRequest?.let { if (stack.size <= it.first + 1) paneRequest = null }
        clearRetained(stack.lastIndex)
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** Back to the home screen, closing everything above it. */
    fun popToHome() {
        while (stack.size > 1) pop()
    }

    /** The main home screen with its first tab, also from inside a split-view pane. */
    open fun goHome() {
        popToHome()
        homeTab = 0
    }

    /** When set, the next screen change is a soft cross-fade instead of the chosen animation style (used once). */
    var crossFadeNext by mutableStateOf(false)

    /** The home logo plays its build-up animation once per app start. */
    var homeLogoPlayed = false

    protected fun clearRetained(depth: Int) {
        retained.remove(depth)?.values?.forEach { v -> if (v is AutoCloseable) runCatching { v.close() } }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> retain(depth: Int, key: String, create: () -> T): T =
        retained.getOrPut(depth) { HashMap() }.getOrPut(key, create) as T

    // ---- Folder picker results (used by sync setup and "extract to...")
    private val pickCallbacks = HashMap<Long, (Location) -> Unit>()
    private var nextRequest = 1L

    fun pickFolder(title: String, save: app.pliko.ui.picker.SaveTarget? = null, onPicked: (Location) -> Unit) {
        val id = nextRequest++
        pickCallbacks[id] = onPicked
        push(Screen.FolderPicker(title, id, save))
    }

    // ---- A split-view pane choosing Sieć / Chmura: the server picked there opens in that pane.
    private var paneRequest: Pair<Int, (Location) -> Unit>? = null

    /** Opens [screen] (network or cloud list) so that picking a location fills the pane instead of opening a new screen. */
    fun pushForPane(screen: Screen, onPicked: (Location) -> Unit) {
        paneRequest = stack.size to onPicked
        push(screen)
    }

    /**
     * Opens a browser location: inside the split pane that asked for it (see [pushForPane]),
     * otherwise as a new screen.
     */
    open fun openLocation(b: Screen.Browser) {
        val req = paneRequest
        paneRequest = null
        if (req != null && stack.size == req.first + 1 && b.archive == null) {
            pop()
            req.second(Location(b.sourceId, b.rootPath, b.rootLabel, b.startPath))
        } else {
            push(b)
        }
    }

    fun deliverPick(requestId: Long, location: Location) {
        pop()
        pickCallbacks.remove(requestId)?.invoke(location)
    }
}

/**
 * Navigation inside one split-view pane: every screen opened from the pane (Sieć, Chmura,
 * Ustawienia, the editor...) shows inside that pane instead of over the whole split view.
 * stack[0] stands for the pane's own content (its folder or its home screen); a folder chosen in
 * any of those screens opens in the pane through [onLocation].
 */
class PaneNavigator(private val main: Navigator, private val onLocation: (Screen.Browser) -> Unit) : Navigator() {
    /** True while a screen is shown inside the pane. */
    val showing: Boolean get() = stack.size > 1

    override fun push(screen: Screen) {
        when {
            // Archives (ZIP, 7z, RAR, TAR, ISO...) open inside the pane like a folder.
            screen is Screen.Browser && screen.archive != null -> super.push(screen)
            // A new split view and an archive handed over by another app stay full screen.
            screen is Screen.Browser && (screen.split || screen.autoOpen != null) -> main.push(screen)
            screen is Screen.Browser -> { closeAll(); onLocation(screen) }
            screen == Screen.Home -> closeAll()
            else -> super.push(screen)
        }
    }

    override fun openLocation(b: Screen.Browser) = push(b)

    override fun goHome() = main.goHome()

    /** Back to the pane's own content. */
    fun closeAll() {
        while (stack.size > 1) super.pop()
    }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No navigator") }

/** Stack position of the screen being composed (set by MainActivity). */
val LocalScreenDepth = staticCompositionLocalOf { 0 }

/** Like remember, but survives while the screen stays on the back stack. */
@Composable
fun <T : Any> rememberRetained(key: String, create: () -> T): T {
    val navigator = LocalNavigator.current
    val depth = LocalScreenDepth.current
    return remember(depth, key) { navigator.retain(depth, key, create) }
}

/** A coroutine scope that lives as long as the screen's back stack entry. */
class RetainedScope : AutoCloseable {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    override fun close() = scope.cancel()
}

@Composable
fun rememberRetainedScope(): CoroutineScope = rememberRetained("scope") { RetainedScope() }.scope

/** Runs [action] when the screen's entry leaves the back stack. */
class OnRemoved(private val action: () -> Unit) : AutoCloseable {
    override fun close() = action()
}
