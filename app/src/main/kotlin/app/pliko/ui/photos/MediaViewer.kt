package app.pliko.ui.photos

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.pliko.R
import app.pliko.core.fs.FileEntry
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.launch
import java.io.File

/** Full-screen view of one photo (pinch / double-tap zoom, pan) or video (plays with controls). */
@Composable
fun MediaViewer(entry: FileEntry, video: Boolean, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black).testTag("media_viewer")) {
            if (video) VideoPlayer(entry) else ZoomableImage(entry)
            Box(Modifier.fillMaxWidth().statusBarsPadding().background(Color.Black.copy(alpha = 0.35f))) {
                PlikoIconButton(onClick = onClose, modifier = Modifier.padding(4.dp)) {
                    Icon(Icons.Default.Close, stringResource(R.string.close), tint = Color.White)
                }
                Text(
                    entry.name, color = Color.White, fontSize = 15.sp, maxLines = 1,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 60.dp, end = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun ZoomableImage(entry: FileEntry) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var size by remember { mutableStateOf(IntSize.Zero) }
    val scale = remember { Animatable(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    fun clamp(o: Offset, s: Float): Offset {
        val maxX = size.width * (s - 1f) / 2f
        val maxY = size.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { tap ->
                    scope.launch {
                        if (scale.value > 1.05f) {
                            offset = Offset.Zero
                            scale.animateTo(1f)
                        } else {
                            val target = 2.5f
                            val center = Offset(size.width / 2f, size.height / 2f)
                            offset = clamp((center - tap) * (target - 1f), target)
                            scale.animateTo(target)
                        }
                    }
                })
            }
            .pointerInput(Unit) {
                // Pinch to zoom; pan only when zoomed so a plain swipe does nothing odd.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        val pointers = event.changes.count { it.pressed }
                        if (pointers > 1 || scale.value > 1.01f) {
                            val s = (scale.value * zoom).coerceIn(1f, 6f)
                            scope.launch { scale.snapTo(s) }
                            offset = if (s <= 1.01f) Offset.Zero else clamp(offset + pan, s)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context).data(File(entry.path)).size(4096).build(),
            contentDescription = entry.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale.value; scaleY = scale.value
                translationX = offset.x; translationY = offset.y
            },
        )
    }
}

@Composable
private fun VideoPlayer(entry: FileEntry) {
    var view by remember { mutableStateOf<VideoView?>(null) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AndroidView(
        factory = { ctx ->
            VideoView(ctx).apply {
                val controller = MediaController(ctx)
                controller.setAnchorView(this)
                setMediaController(controller)
                setVideoURI(Uri.fromFile(File(entry.path)))
                setOnPreparedListener { mp -> mp.isLooping = false; start(); controller.show(2500) }
                setOnErrorListener { _, _, _ -> true }
                view = this
            }
        },
        modifier = Modifier.fillMaxWidth().testTag("video_player"),
    ) }
    DisposableEffect(Unit) { onDispose { view?.stopPlayback() } }
}
