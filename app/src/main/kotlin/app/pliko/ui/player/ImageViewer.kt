package app.pliko.ui.player

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import app.pliko.ui.tv.remoteKeys
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.R
import app.pliko.convert.FFmpeg
import app.pliko.media.MediaKind
import app.pliko.media.MediaRef
import app.pliko.ui.theme.Pliko
import coil.ImageLoader
import coil.compose.AsyncImagePainter
import coil.decode.ImageDecoderDecoder
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Loader for the viewer: animated GIF/WebP and SVG on top of what Android decodes (JPEG, PNG, HEIC, AVIF, DNG...). */
private object ViewerImages {
    @Volatile private var loader: ImageLoader? = null
    fun get(context: Context): ImageLoader = loader ?: synchronized(this) {
        loader ?: ImageLoader.Builder(context.applicationContext)
            .components {
                if (android.os.Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory()) else add(coil.decode.GifDecoder.Factory())
                add(SvgDecoder.Factory())
            }
            .crossfade(true)
            .build().also { loader = it }
    }
}

/** Full-screen photos: swipe between the photos of the folder, pinch or double tap to zoom. */
@Composable
fun ImageViewer(items: List<MediaRef>, startIndex: Int, onClose: () -> Unit) {
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))) { items.size }
    var chrome by remember { mutableStateOf(true) }
    val zoomed = remember { mutableStateMapOf<Int, Boolean>() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Remote: Left/Right = previous/next photo, OK = show/hide the bar, Up = to the bar's buttons.
    var photoFocused by remember { mutableStateOf(false) }
    FullScreenWindow(onClose, immersive = !chrome) {
        val photoFocus = app.pliko.ui.tv.rememberInitialFocus()
        val barFocus = remember { androidx.compose.ui.focus.FocusRequester() }
        Box(Modifier.fillMaxSize().background(Color.Black).testTag("image_viewer")) {
            HorizontalPager(
                state = pager,
                userScrollEnabled = zoomed[pager.currentPage] != true,
                beyondViewportPageCount = 1,
                key = { items[it].key },
                modifier = Modifier.fillMaxSize()
                    .focusRequester(photoFocus)
                    .onFocusChanged { photoFocused = it.isFocused }
                    .remoteKeys(
                        onLeft = {
                            photoFocused.also { if (it && pager.currentPage > 0) scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
                        },
                        onRight = {
                            photoFocused.also { if (it && pager.currentPage < items.size - 1) scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }
                        },
                        onCenter = { photoFocused.also { if (it) chrome = !chrome } },
                        onUp = {
                            photoFocused.also {
                                if (it) {
                                    chrome = true
                                    scope.launch {
                                        kotlinx.coroutines.delay(60)
                                        val r = runCatching { barFocus.requestFocus() }
                                        android.util.Log.i("PlikoTv", "viewer Up -> bar focus: $r")
                                    }
                                }
                            }
                        },
                    )
                    .focusable(),
            ) { page ->
                ZoomableImage(items[page], onTap = { chrome = !chrome }, onZoomed = { zoomed[page] = it })
            }
            AnimatedVisibility(chrome, enter = fadeIn(), exit = fadeOut()) {
                val current = items.getOrNull(pager.currentPage)
                ViewerTopBar(
                    title = current?.name ?: "",
                    counter = if (items.size > 1) "${pager.currentPage + 1} / ${items.size}" else null,
                    onClose = onClose,
                    onOpenWith = { current?.let { openElsewhere(context, it) } },
                    closeFocus = barFocus,
                    onDown = { runCatching { photoFocus.requestFocus() } },
                )
            }
        }
    }
}

@Composable
fun ViewerTopBar(
    title: String,
    counter: String?,
    onClose: () -> Unit,
    onOpenWith: () -> Unit,
    closeFocus: androidx.compose.ui.focus.FocusRequester? = null,
    onDown: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth()
            // Remote: Down goes back to the photo/video (it lies under the bar, so the arrow alone cannot find it).
            .remoteKeys(onDown = onDown?.let { f -> { f(); true } })
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)))
            .statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose, modifier = Modifier.testTag("viewer_close").let { m -> closeFocus?.let { m.focusRequester(it) } ?: m }) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.close), tint = Color.White)
        }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(title, color = Color.White, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("viewer_title"))
            counter?.let { Text(it, color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.testTag("viewer_counter")) }
        }
        IconButton(onClick = onOpenWith, modifier = Modifier.testTag("viewer_open_with")) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.player_open_with), tint = Color.White)
        }
    }
}

/** "Otwórz w innej aplikacji" from a viewer. */
fun openElsewhere(context: Context, ref: MediaRef) {
    val local = ref.localPath
    if (local != null) {
        app.pliko.util.FileIntents.openFile(context, File(local), ref.name, chooser = true)
    } else {
        kotlinx.coroutines.CoroutineScope(Dispatchers.Main.immediate).launch {
            val uri = withContext(Dispatchers.IO) { runCatching { ref.playUri(context) }.getOrNull() } ?: return@launch
            app.pliko.util.FileIntents.openUri(context, uri, ref.name, chooser = true)
        }
    }
}

/** Converts an image Android cannot decode (TIFF, PSD, TGA, ...) to BMP with FFmpeg. */
private suspend fun convertImage(context: Context, ref: MediaRef): File? = withContext(Dispatchers.IO) {
    if (!FFmpeg.available(context)) return@withContext null
    runCatching {
        val dir = File(context.cacheDir, "viewer/" + Integer.toHexString(ref.key.hashCode())).also { it.mkdirs() }
        val out = File(dir, "image.bmp")
        if (out.length() > 0) return@runCatching out
        val input = ref.localPath?.let { File(it) } ?: File(dir, "source." + ref.name.substringAfterLast('.', "bin")).also { f ->
            if (f.length() == 0L) ref.openInput(context).use { i -> f.outputStream().use { i.copyTo(it) } }
        }
        val codec = MediaKind.ffmpegImageCodec(ref.name)
        val args = (if (codec != null) listOf("-f", "image2", "-c:v", codec) else emptyList()) +
            listOf("-i", FFmpeg.path(input), "-frames:v", "1", "-vf", "scale='min(4096,iw)':-2", "-c:v", "bmp", FFmpeg.path(out))
        FFmpeg.run(context, args)
        out.takeIf { it.length() > 0 }
    }.getOrNull()
}

@Composable
private fun ZoomableImage(ref: MediaRef, onTap: () -> Unit, onZoomed: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var size by remember { mutableStateOf(IntSize.Zero) }
    val scale = remember { Animatable(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    // null = trying Android's decoders; a file = FFmpeg's conversion; failed = nothing could read it.
    var converted by remember { mutableStateOf<File?>(null) }
    var failed by remember { mutableStateOf(false) }
    var converting by remember { mutableStateOf(false) }
    val model by produceState<Any?>(null, ref, converted) {
        value = converted ?: ref.localPath?.let { File(it) } ?: withContext(Dispatchers.IO) { runCatching { ref.playUri(context).toString() }.getOrNull() }
    }
    LaunchedEffect(scale.value > 1.01f) { onZoomed(scale.value > 1.01f) }

    fun clamp(o: Offset, s: Float): Offset {
        val maxX = size.width * (s - 1f) / 2f
        val maxY = size.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { tap ->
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
                    },
                )
            }
            .pointerInput(Unit) {
                // Pinch to zoom; pan only when zoomed, so a plain swipe goes to the next photo.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        val pointers = event.changes.count { it.pressed }
                        if (pointers > 1 || scale.value > 1.01f) {
                            val s = (scale.value * zoom).coerceIn(1f, 8f)
                            scope.launch { scale.snapTo(s) }
                            offset = if (s <= 1.01f) Offset.Zero else clamp(offset + pan, s)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (failed) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp).testTag("image_failed")) {
                Icon(Icons.Default.BrokenImage, null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 12.dp))
                Text(stringResource(R.string.viewer_cannot_show), color = Color.White, fontSize = 15.sp)
                Spacer(Modifier.height(16.dp))
                app.pliko.ui.components.DialogButton(onClick = { openElsewhere(context, ref) }, primary = true, modifier = Modifier.width(240.dp)) {
                    Text(stringResource(R.string.player_open_with))
                }
            }
        } else if (model != null) {
            var loaded by remember(model) { mutableStateOf(false) }
            coil.compose.AsyncImage(
                model = ImageRequest.Builder(context).data(model).size(4096).build(),
                imageLoader = ViewerImages.get(context),
                contentDescription = ref.name,
                contentScale = ContentScale.Fit,
                onState = { st ->
                    when (st) {
                        is AsyncImagePainter.State.Success -> loaded = true
                        is AsyncImagePainter.State.Error -> {
                            // Android cannot decode it (TIFF, PSD, TGA...): let FFmpeg convert it, once.
                            if (converted != null || converting) failed = true
                            else {
                                converting = true
                                scope.launch {
                                    val file = convertImage(context, ref)
                                    converting = false
                                    if (file != null) converted = file else failed = true
                                }
                            }
                        }
                        else -> Unit
                    }
                },
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale.value; scaleY = scale.value
                    translationX = offset.x; translationY = offset.y
                }.testTag(if (loaded) "viewer_image_ready" else "viewer_image"),
            )
            if (!loaded) LoadingBar(ref)
        } else LoadingBar(ref)
    }
}

@Composable
private fun LoadingBar(ref: MediaRef) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (ref.isRemote || MediaKind.ffmpegImageCodec(ref.name) != null) {
            app.pliko.ui.update.PlikoProgress(null, Modifier.width(140.dp).height(10.dp))
        }
    }
}
