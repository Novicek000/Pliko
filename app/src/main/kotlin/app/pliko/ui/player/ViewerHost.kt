package app.pliko.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.pliko.media.MediaOpener
import app.pliko.media.ViewerRequest

/** Shows the photo viewer or the video player when a file is opened (see [MediaOpener]). */
@Composable
fun ViewerHost() {
    val request by MediaOpener.viewer.collectAsState()
    when (val r = request) {
        is ViewerRequest.Images -> ImageViewer(r.items, r.index) { MediaOpener.closeViewer() }
        is ViewerRequest.Video -> VideoPlayer(r.items, r.index) { MediaOpener.closeViewer() }
        null -> Unit
    }
}

/** A black full-screen window over Pliko; [immersive] hides the status and navigation bars. */
@Composable
fun FullScreenWindow(onClose: () -> Unit, immersive: Boolean, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) {
            window?.let {
                it.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                it.setDimAmount(0f)
                it.setWindowAnimations(android.R.style.Animation_Dialog)
                WindowCompat.setDecorFitsSystemWindows(it, false)
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    it.attributes = it.attributes.apply {
                        layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                WindowInsetsControllerCompat(it, it.decorView).isAppearanceLightStatusBars = false
            }
            onDispose {}
        }
        LaunchedEffect(window, immersive) {
            val w = window ?: return@LaunchedEffect
            val c = WindowInsetsControllerCompat(w, w.decorView)
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (immersive) c.hide(WindowInsetsCompat.Type.systemBars()) else c.show(WindowInsetsCompat.Type.systemBars())
        }
        content()
    }
}
