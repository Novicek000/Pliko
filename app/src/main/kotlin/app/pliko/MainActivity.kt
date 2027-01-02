package app.pliko

import app.pliko.ui.theme.screenBackground
import app.pliko.ui.theme.backdropSource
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
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.pliko.data.GithubRelease
import app.pliko.data.Settings
import app.pliko.data.SharedItems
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
import kotlinx.coroutines.launch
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
import app.pliko.ui.player.MusicHost

class MainActivity : FragmentActivity() {
    /** An archive handed to us with "Open with" (VIEW intent), waiting to be opened. */
    private val pendingView = mutableStateOf<Uri?>(null)
    /** Files handed to us with "Share" → "Zapisz jako…", waiting for a folder. */
    private val pendingSave = mutableStateOf<SharedItems?>(null)
    /** A screen requested by a notification or the Quick Settings tile. */
    private val pendingScreen = mutableStateOf<Screen?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeViewIntent(intent)
    }

    private fun takeViewIntent(intent: Intent?) {
        // Tapping the progress notification brings the operation back from the background.
        if (intent?.getBooleanExtra(EXTRA_SHOW_OPERATION, false) == true) app.pliko.transfer.Transfers.bringToFront()
        // Tapping the music notification opens the player card.
        if (intent?.getBooleanExtra(EXTRA_SHOW_PLAYER, false) == true) app.pliko.media.MusicPlayer.bringToFront()
        when {
            intent?.getStringExtra(EXTRA_SCREEN) == SCREEN_WEB -> pendingScreen.value = Screen.WebAccess
            intent?.getStringExtra(EXTRA_SCREEN) == SCREEN_DRIVE -> pendingScreen.value = Screen.NetworkDrive
            intent?.action == "android.service.quicksettings.action.QS_TILE_PREFERENCES" -> {
                @Suppress("DEPRECATION")
                val tile = intent.getParcelableExtra<android.content.ComponentName>(Intent.EXTRA_COMPONENT_NAME)
                pendingScreen.value = if (tile?.className?.endsWith("NetworkDriveTileService") == true) Screen.NetworkDrive else Screen.WebAccess
            }
        }
        if (intent != null && SharedItems.isShare(intent)) {
            // Opened again from the recent apps list: that share is long over.
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) pendingSave.value = SharedItems.from(intent)
            return
        }
        val data = intent?.data ?: return
        if (intent.action == Intent.ACTION_VIEW && data.scheme != "pliko") pendingView.value = data
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        // The remote's Menu key opens the ⋮ menu of the screen on top (Android TV).
        if (app.pliko.ui.tv.Tv.isMenuKey(keyCode)) {
            if (event.repeatCount == 0) app.pliko.ui.tv.Tv.onMenuKey()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.pliko.i18n.AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) takeViewIntent(intent)
        val freshStart = savedInstanceState == null
        val container = (application as PlikoApplication).container
        // The test menu's glass effect applies from the first frame.
        app.pliko.ui.home.SeasonState.refresh(this)
        setContent {
            val settings by container.settings.flow.collectAsState(initial = null)
            val s = settings
            if (s != null) PlikoTheme(accent = Color(s.accentArgb), mode = s.themeMode, tvChoice = s.tvInterface, blur = s.blur, blurStrength = s.blurStrength) {
                val dark = Pliko.colors.isDark
                DisposableEffect(dark) {
                    val style = if (dark) SystemBarStyle.dark(Color.Transparent.toArgb())
                    else SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb())
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                    onDispose {}
                }
                Startup(s, freshStart) { App(s, pendingView, pendingScreen, pendingSave) }
            }
        }
    }

    companion object {
        /** The app's navigator, for instrumentation tests only. */
        @Volatile var debugNavigator: Navigator? = null
        const val EXTRA_SCREEN = "app.pliko.SCREEN"
        const val EXTRA_SHOW_OPERATION = "app.pliko.SHOW_OPERATION"
        const val EXTRA_SHOW_PLAYER = "app.pliko.SHOW_PLAYER"
        /** How long in the background before Pliko opens on the home screen again (tests shorten it). */
        @Volatile var idleResetMs = app.pliko.core.session.IdleReset.IDLE_MS
        const val SCREEN_WEB = "web_access"
        const val SCREEN_DRIVE = "network_drive"
    }
}

private enum class Phase { INTRO, ONBOARDING, WHATS_NEW, APP }

/**
 * Intro animation (first start, after every update, or every start when enabled in Settings), first setup
 * (file access, notifications) and "What's new" after an update, then the app.
 */
@androidx.compose.runtime.Composable
private fun Startup(settings: Settings, freshStart: Boolean, content: @androidx.compose.runtime.Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // Decided once, from the settings as they were at start.
    val plan = rememberSaveable {
        val existingUser = settings.lastSeenVersion != null || hasStorageAccess(context)
        val notes = if (settings.lastSeenVersion == null && (settings.onboardingDone || !existingUser)) emptyList<String>()
        else app.pliko.ui.intro.ReleaseNotesRepository.sinceLastSeen(context, settings.lastSeenVersion).map { it.version }
        ArrayList(listOf(
            // The intro also plays once after every update (before "What's new").
            (!settings.onboardingDone || (settings.introEveryLaunch && freshStart) || notes.isNotEmpty()).toString(),
            (!settings.onboardingDone).toString(),
        ) + notes)
    }
    val showIntro = plan[0].toBoolean()
    val needsOnboarding = plan[1].toBoolean()
    val notes = remember { plan.drop(2).mapNotNull { app.pliko.ui.intro.ReleaseNotesRepository.load(context, it) } }
    LaunchedEffect(Unit) {
        // Nothing to announce: remember this version right away.
        if (notes.isEmpty() && settings.lastSeenVersion != BuildConfig.VERSION_NAME) container.settings.setLastSeenVersion(BuildConfig.VERSION_NAME)
    }
    fun next(after: Phase): Phase = when {
        after < Phase.ONBOARDING && needsOnboarding -> Phase.ONBOARDING
        after < Phase.WHATS_NEW && notes.isNotEmpty() -> Phase.WHATS_NEW
        else -> Phase.APP
    }
    var phase by rememberSaveable { mutableStateOf(if (showIntro) Phase.INTRO else next(Phase.INTRO)) }
    AnimatedContent(
        targetState = phase,
        transitionSpec = { fadeIn(androidx.compose.animation.core.tween(250)) togetherWith fadeOut(androidx.compose.animation.core.tween(200)) },
        label = "startup",
    ) { p ->
        when (p) {
            Phase.INTRO -> app.pliko.ui.intro.IntroScreen { phase = next(Phase.INTRO) }
            Phase.ONBOARDING -> app.pliko.ui.intro.OnboardingScreen {
                scope.launch { container.settings.setOnboardingDone(true) }
                phase = next(Phase.ONBOARDING)
            }
            Phase.WHATS_NEW -> app.pliko.ui.intro.WhatsNewScreen(notes, celebrate = true) {
                scope.launch { container.settings.setLastSeenVersion(BuildConfig.VERSION_NAME) }
                phase = Phase.APP
            }
            Phase.APP -> content()
        }
    }
}

@androidx.compose.runtime.Composable
private fun App(
    settings: Settings,
    pendingView: androidx.compose.runtime.MutableState<Uri?>,
    pendingScreen: androidx.compose.runtime.MutableState<Screen?>,
    pendingSave: androidx.compose.runtime.MutableState<SharedItems?>,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    var granted by remember { mutableStateOf(hasStorageAccess(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = hasStorageAccess(context) }

    // Silent update check every time the app comes to the foreground; the screen shows only when a newer version exists.
    var update by remember { mutableStateOf<UpdateResult.Available?>(null) }
    val updateScope = androidx.compose.runtime.rememberCoroutineScope()
    var updateJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // Silent check once per app launch (not on every return from the background), at most as often as set in Settings.
    LaunchedEffect(Unit) {
        if (settings.autoCheckUpdates && update == null && updateJob?.isActive != true &&
            container.updates.autoCheckDue(intervalHours = settings.updateIntervalHours + app.pliko.update.SilentUpdate.graceHours(container, settings))) {
            updateJob = updateScope.launch {
                val result = container.updates.check()
                if (result !is UpdateResult.Error) container.updates.markAutoChecked()
                (result as? UpdateResult.Available)?.let { if (update == null) update = it }
            }
        }
    }

    if (!granted) {
        PermissionScreen(onGranted = { granted = true })
        return
    }
    val navigator = remember { Navigator() }
    MainActivity.debugNavigator = navigator
    // 2.6: the separate TV app of earlier versions is no longer needed.
    app.pliko.ui.tv.OldTvAppPrompt()
    // Back after an hour in the background with nothing running: start again from the home screen.
    val leftAt = remember { longArrayOf(0L) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { leftAt[0] = android.os.SystemClock.elapsedRealtime() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        val left = leftAt[0]
        leftAt[0] = 0L
        val now = android.os.SystemClock.elapsedRealtime()
        if (app.pliko.core.session.IdleReset.shouldReset(left, app.pliko.transfer.Transfers.lastEndedAt, now, app.pliko.transfer.Transfers.busy, MainActivity.idleResetMs)) {
            navigator.goHome()
        }
    }
    val motion = app.pliko.ui.theme.Motion(settings.animationStyle, settings.animationSpeed, settings.animationsEnabled)
    CompositionLocalProvider(LocalNavigator provides navigator, app.pliko.ui.theme.LocalMotion provides motion) {
        BackHandler(enabled = navigator.stack.size > 1) { navigator.pop() }
        LaunchedEffect(Unit) {
            container.storageMonitor.attached.collect { name ->
                app.pliko.util.MainToast.makeText(context, context.getString(R.string.volume_attached, name), Toast.LENGTH_SHORT).show()
            }
        }
        val requested = pendingScreen.value
        LaunchedEffect(requested) {
            val target = requested ?: return@LaunchedEffect
            pendingScreen.value = null
            if (navigator.current != target) navigator.push(target)
        }
        val viewUri = pendingView.value
        LaunchedEffect(viewUri) {
            val uri = viewUri ?: return@LaunchedEffect
            // Not in this effect: clearing the request ends it, before a big archive is copied.
            updateScope.launch(Dispatchers.Main.immediate) {
                val file = withContext(Dispatchers.IO) { ViewIntents.localFile(context, uri) }
                if (file == null) {
                    app.pliko.util.MainToast.makeText(context, R.string.archive_error_open, android.widget.Toast.LENGTH_LONG).show()
                } else {
                    val dir = file.parentFile?.absolutePath ?: "/"
                    navigator.push(Screen.Browser(dir, file.parentFile?.name ?: "/", autoOpen = file.absolutePath))
                }
            }
            pendingView.value = null
        }
        app.pliko.ui.picker.SaveAsHost(pendingSave, navigator)
        // Glass menus, dialogs and floating bars show the app's content behind them.
        val appBackdrop = app.pliko.ui.theme.rememberBackdrop()
        val glass = app.pliko.ui.theme.LocalGlass.current != app.pliko.ui.theme.GlassMode.OFF
        // Files carried with a finger stay under it on every screen (home, another location, even Settings).
        val fileDrag = remember {
            app.pliko.ui.browser.FileDrag().apply {
                holdSource = { container.sources.holdArchive(it) }
                releaseSource = { container.sources.releaseArchive(it) }
            }
        }
        CompositionLocalProvider(app.pliko.ui.browser.LocalFileDrag provides fileDrag, app.pliko.ui.theme.LocalAppBackdrop provides appBackdrop) {
        app.pliko.ui.browser.FileDragHost(fileDrag, Modifier.fillMaxSize()) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            // In landscape the navigation bar / camera cutout sit at the sides: keep content clear of them.
            modifier = Modifier.fillMaxSize().backdropSource(appBackdrop).screenBackground().windowInsetsPadding(
                WindowInsets.displayCutout.union(WindowInsets.navigationBars).only(
                    // Glass bars reach the bottom edge; the screens keep their content clear of the navigation bar themselves.
                    if (glass) WindowInsetsSides.Horizontal else WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                ),
            ),
            targetState = navigator.stack.lastIndex to navigator.current,
            transitionSpec = {
                if (navigator.crossFadeNext) {
                    navigator.crossFadeNext = false
                    // Split view collapsed into the locations list: the home screen takes over gently.
                    (fadeIn(androidx.compose.animation.core.tween(motion.ms(320))) +
                        androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(motion.ms(320), easing = app.pliko.ui.theme.Motion.Emphasized), initialScale = 0.98f)) togetherWith
                        fadeOut(androidx.compose.animation.core.tween(motion.ms(200)))
                } else motion.screen(forward = targetState.first >= initialState.first)
            },
            contentKey = { it.first to it.second },
            label = "screen",
        ) { (depth, screen) ->
            CompositionLocalProvider(LocalScreenDepth provides depth) {
                ScreenContent(screen)
            }
        }
        // The progress dialog of a running operation, and its small bar once sent to the background ("W tle").
        app.pliko.ui.browser.TransferDialogHost()
        // Music sent to the background sits where the operation bar goes; the operation bar then moves above it.
        val musicActive by app.pliko.media.MusicPlayer.active.collectAsState()
        val musicExpanded by app.pliko.media.MusicPlayer.expanded.collectAsState()
        val musicBar = musicActive && !musicExpanded
        // An operation sent to the background ("W tle") keeps showing its progress here, on every screen.
        app.pliko.ui.browser.BackgroundOperationBar(
            Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = if (musicBar) 148.dp else 76.dp),
        )
        // The built-in music player (card or bar) and the photo / video viewers.
        MusicHost(barBottomPadding = 76.dp)
        app.pliko.ui.player.ViewerHost()
        }
        }
        }
    }
    update?.let { UpdateDialog(it) { update = null } }
    CrashReportDialog()
    // "Wysuwanie…" / "Formatowanie…": over the home screen, where ejecting and formatting lead.
    val volumeJob by container.volumeJobs.busy.collectAsState()
    volumeJob?.let { text ->
        app.pliko.ui.components.PlikoDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(text)) },
            text = { app.pliko.ui.update.PlikoProgress(null, Modifier.fillMaxWidth().height(14.dp)) },
        )
    }
}

/** The content of one [screen]; also used inside a split-view pane (see [app.pliko.ui.PaneNavigator]). */
@androidx.compose.runtime.Composable
fun ScreenContent(screen: Screen) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val navigator = app.pliko.ui.LocalNavigator.current
    when (screen) {
        Screen.Home -> HomeScreen()
        is Screen.Browser -> BrowserScreen(screen)
        is Screen.CategoryList -> CategoryScreen(screen)
        is Screen.TagFiles -> TagFilesScreen(screen)
        Screen.Settings -> app.pliko.ui.components.ReadableWidth { SettingsScreen() }
        is Screen.SettingsPage -> app.pliko.ui.components.ReadableWidth { app.pliko.ui.settings.SettingsSectionScreen(screen.section, screen.target) }
        Screen.Language -> app.pliko.ui.components.ReadableWidth { app.pliko.ui.settings.LanguageScreen() }
        Screen.Network -> app.pliko.ui.components.ReadableWidth { NetworkScreen() }
        is Screen.ServerEdit -> app.pliko.ui.components.ReadableWidth { ServerEditScreen(screen) }
        Screen.Cloud -> app.pliko.ui.components.ReadableWidth { CloudScreen() }
        Screen.CloudKeys -> app.pliko.ui.components.ReadableWidth { CloudKeysScreen() }
        Screen.Trash -> app.pliko.ui.components.ReadableWidth { TrashScreen() }
        Screen.Vault -> app.pliko.ui.components.ReadableWidth { VaultScreen() }
        Screen.WebAccess -> app.pliko.ui.components.ReadableWidth { WebAccessScreen() }
        Screen.NetworkDrive -> app.pliko.ui.components.ReadableWidth { NetworkDriveScreen() }
        Screen.Sync -> app.pliko.ui.components.ReadableWidth { SyncScreen() }
        is Screen.SyncEdit -> app.pliko.ui.components.ReadableWidth { SyncEditScreen(screen) }
        Screen.StorageAnalysis -> app.pliko.ui.components.ReadableWidth { StorageAnalysisScreen() }
        is Screen.FolderPicker -> app.pliko.ui.components.ReadableWidth { FolderPickerScreen(screen) }
        is Screen.TextEditor -> app.pliko.ui.editor.TextEditorScreen(screen)
        is Screen.Volume -> app.pliko.ui.components.ReadableWidth { app.pliko.ui.storage.VolumeScreen(screen) }
        is Screen.PhotoCleaner -> app.pliko.ui.components.ReadableWidth { app.pliko.ui.photos.PhotoCleanerScreen(screen.videos) }
        Screen.Game -> app.pliko.ui.game.FileInvadersScreen()
        Screen.WhatsNew -> {
            val notes = remember { app.pliko.ui.intro.ReleaseNotesRepository.current(context) }
            app.pliko.ui.intro.WhatsNewScreen(notes) { navigator.pop() }
        }
    }
}

/** After a crash: show what happened, with buttons to copy or share the details. */
@androidx.compose.runtime.Composable
private fun CrashReportDialog() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var report by remember { mutableStateOf(app.pliko.util.CrashLog.pending(context)) }
    val text = report ?: return
    fun close() { app.pliko.util.CrashLog.clear(context); report = null }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { close() },
        title = { androidx.compose.material3.Text(context.getString(R.string.crash_title)) },
        text = {
            androidx.compose.foundation.layout.Column {
                androidx.compose.material3.Text(context.getString(R.string.crash_text))
                androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 10.dp))
                androidx.compose.material3.Text(
                    text.lines().take(14).joinToString("\n"),
                    fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    color = app.pliko.ui.theme.Pliko.colors.textSecondary,
                    modifier = Modifier.heightIn(max = 220.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()),
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                context.startActivity(Intent.createChooser(send, context.getString(R.string.crash_share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                close()
            }) { androidx.compose.material3.Text(context.getString(R.string.crash_share)) }
        },
        dismissButton = {
            androidx.compose.foundation.layout.Row {
                androidx.compose.material3.TextButton(onClick = {
                    val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Pliko", text))
                    close()
                }) { androidx.compose.material3.Text(context.getString(R.string.crash_copy)) }
                androidx.compose.material3.TextButton(onClick = { close() }) { androidx.compose.material3.Text(context.getString(R.string.close)) }
            }
        },
    )
}
