package app.pliko

import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.pliko.data.GithubRelease
import app.pliko.data.Settings
import app.pliko.data.UpdateResult
import app.pliko.ui.LocalNavigator
import app.pliko.ui.LocalScreenDepth
import app.pliko.ui.analysis.StorageAnalysisScreen
import app.pliko.ui.cloud.CloudKeysScreen
import app.pliko.ui.cloud.CloudScreen
import app.pliko.ui.network.NetworkScreen
import app.pliko.ui.network.ServerEditScreen
import app.pliko.ui.picker.FolderPickerScreen
import app.pliko.ui.server.NetworkDriveScreen
import app.pliko.ui.server.WebAccessScreen
import app.pliko.ui.sync.SyncEditScreen
import app.pliko.ui.sync.SyncScreen
import app.pliko.ui.trash.TrashScreen
import app.pliko.ui.vault.VaultScreen
import app.pliko.util.ViewIntents
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.pliko.ui.Navigator
import app.pliko.ui.Screen
import app.pliko.ui.browser.BrowserScreen
import app.pliko.ui.category.CategoryScreen
import app.pliko.ui.home.HomeScreen
import app.pliko.ui.permission.PermissionScreen
import app.pliko.ui.permission.hasStorageAccess
import app.pliko.ui.settings.SettingsScreen
import app.pliko.ui.tags.TagFilesScreen
import app.pliko.ui.theme.Pliko
import app.pliko.ui.theme.PlikoTheme
import app.pliko.ui.update.UpdateDialog

class MainActivity : FragmentActivity() {
    /** An archive handed to us with "Open with" (VIEW intent), waiting to be opened. */
    private val pendingView = mutableStateOf<Uri?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeViewIntent(intent)
    }

    private fun takeViewIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (intent.action == Intent.ACTION_VIEW && data.scheme != "pliko") pendingView.value = data
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) takeViewIntent(intent)
        val container = (application as PlikoApplication).container
        setContent {
            val settings by container.settings.flow.collectAsState(initial = null)
            val s = settings
            if (s != null) PlikoTheme(accent = Color(s.accentArgb), mode = s.themeMode) {
                val dark = Pliko.colors.isDark
                DisposableEffect(dark) {
                    val style = if (dark) SystemBarStyle.dark(Color.Transparent.toArgb())
                    else SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb())
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                    onDispose {}
                }
                App(s, pendingView)
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun App(settings: Settings, pendingView: androidx.compose.runtime.MutableState<Uri?>) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    var granted by remember { mutableStateOf(hasStorageAccess(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = hasStorageAccess(context) }

    var checkedUpdates by rememberSaveable { mutableStateOf(false) }
    var release by remember { mutableStateOf<GithubRelease?>(null) }
    LaunchedEffect(settings.autoCheckUpdates) {
        if (settings.autoCheckUpdates && !checkedUpdates) {
            checkedUpdates = true
            (container.updates.check() as? UpdateResult.Available)?.let { release = it.release }
        }
    }

    if (!granted) {
        PermissionScreen(onGranted = { granted = true })
        return
    }
    val navigator = remember { Navigator() }
    CompositionLocalProvider(LocalNavigator provides navigator) {
        BackHandler(enabled = navigator.stack.size > 1) { navigator.pop() }
        val viewUri = pendingView.value
        LaunchedEffect(viewUri) {
            val uri = viewUri ?: return@LaunchedEffect
            pendingView.value = null
            val file = withContext(Dispatchers.IO) { ViewIntents.localFile(context, uri) }
            if (file == null) {
                app.pliko.util.MainToast.makeText(context, R.string.archive_error_open, android.widget.Toast.LENGTH_LONG).show()
            } else {
                val dir = file.parentFile?.absolutePath ?: "/"
                navigator.push(Screen.Browser(dir, file.parentFile?.name ?: "/", autoOpen = file.absolutePath))
            }
        }
        AnimatedContent(
            targetState = navigator.stack.lastIndex to navigator.current,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            contentKey = { it.first to it.second },
            label = "screen",
        ) { (depth, screen) ->
            CompositionLocalProvider(LocalScreenDepth provides depth) {
                when (screen) {
                    Screen.Home -> HomeScreen()
                    is Screen.Browser -> BrowserScreen(screen)
                    is Screen.CategoryList -> CategoryScreen(screen)
                    is Screen.TagFiles -> TagFilesScreen(screen)
                    Screen.Settings -> SettingsScreen()
                    Screen.Network -> NetworkScreen()
                    is Screen.ServerEdit -> ServerEditScreen(screen)
                    Screen.Cloud -> CloudScreen()
                    Screen.CloudKeys -> CloudKeysScreen()
                    Screen.Trash -> TrashScreen()
                    Screen.Vault -> VaultScreen()
                    Screen.WebAccess -> WebAccessScreen()
                    Screen.NetworkDrive -> NetworkDriveScreen()
                    Screen.Sync -> SyncScreen()
                    is Screen.SyncEdit -> SyncEditScreen(screen)
                    Screen.StorageAnalysis -> StorageAnalysisScreen()
                    is Screen.FolderPicker -> FolderPickerScreen(screen)
                }
            }
        }
    }
    release?.let { UpdateDialog(it) { release = null } }
}
