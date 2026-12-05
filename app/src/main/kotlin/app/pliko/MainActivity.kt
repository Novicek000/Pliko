package app.pliko

import android.os.Bundle
import androidx.activity.ComponentActivity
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                App(s)
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun App(settings: Settings) {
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
        AnimatedContent(
            targetState = navigator.current,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "screen",
        ) { screen ->
            when (screen) {
                Screen.Home -> HomeScreen()
                is Screen.Browser -> BrowserScreen(screen)
                is Screen.CategoryList -> CategoryScreen(screen)
                is Screen.TagFiles -> TagFilesScreen(screen)
                Screen.Settings -> SettingsScreen()
            }
        }
    }
    release?.let { UpdateDialog(it) { release = null } }
}
