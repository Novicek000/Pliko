package app.pliko.ui.player

import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.SurfaceView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import app.pliko.R
import app.pliko.media.MediaEngine
import app.pliko.media.MediaRef
import app.pliko.ui.theme.Pliko
import kotlinx.coroutines.delay

/**
 * Full-screen video: plays local files and streams from network shares and clouds with a large
 * buffer (the lighter part of the seek bar is what is already loaded). Formats the phone cannot
 * decode are converted by FFmpeg while playing.
 */
@Composable
fun VideoPlayer(items: List<MediaRef>, startIndex: Int, onClose: () -> Unit) {
    val context = LocalContext.current
    val engine = remember { MediaEngine(context, video = true) }
    val player = engine.player
    val ui = rememberPlaybackUi(player)
    var failed by remember { mutableStateOf<MediaRef?>(null) }
    var aspect by remember { mutableFloatStateOf(16f / 9f) }
    var chrome by remember { mutableStateOf(true) }
    var interactions by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf<Long?>(null) }
    val activity = context as? Activity
    var landscape by remember { mutableStateOf(false) }
    // Subtitles and audio tracks (buttons at the top right open the list).
    val tracks = remember(engine) { VideoTracks(context, engine) }
    var picker by remember { mutableStateOf(TrackPicker.NONE) }
    val subtitlesFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val audioFocus = remember { androidx.compose.ui.focus.FocusRequester() }

    DisposableEffect(engine) {
        engine.onFailed = { ref, _ -> failed = ref }
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }

            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) { failed = null }
        }
        engine.exo.addListener(listener)
        engine.exo.addListener(tracks.listener)
        val before = activity?.requestedOrientation
        onDispose {
            engine.exo.removeListener(listener)
            engine.exo.removeListener(tracks.listener)
            engine.release()
            if (before != null) activity?.requestedOrientation = before
        }
    }
    LaunchedEffect(items, startIndex) { engine.setQueue(items, startIndex) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { engine.exo.pause() }
    LaunchedEffect(ui.index, items) { tracks.load(items.getOrNull(ui.index)) }
    LaunchedEffect(tracks) {
        while (true) {
            tracks.poll()
            delay(400)
        }
    }
    // Subtitles Pliko draws itself follow the position closely.
    var subtitleClock by remember { mutableStateOf(0L) }
    LaunchedEffect(tracks.ownCues.isNotEmpty()) {
        while (tracks.ownCues.isNotEmpty()) {
            subtitleClock = player.currentPosition
            delay(100)
        }
    }
    // Controls hide themselves while the video plays (not while the subtitle / audio list is open).
    LaunchedEffect(chrome, ui.playing, interactions, dragging, picker) {
        if (chrome && ui.playing && dragging == null && picker == TrackPicker.NONE) {
            delay(3500)
            chrome = false
        }
    }
    fun touch() { interactions++ }

    // Double tap left / right: 10 s back / forward, more taps in a row add 10 s each.
    var seekSide by remember { mutableIntStateOf(0) }
    var seekShownSide by remember { mutableIntStateOf(1) }
    var seekSeconds by remember { mutableIntStateOf(0) }
    var seekTap by remember { mutableIntStateOf(0) }
    var seekAt by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(seekTap) {
        if (seekTap == 0) return@LaunchedEffect
        delay(SEEK_SERIES_MS)
        seekSide = 0
        seekSeconds = 0
    }
    fun seekBy(side: Int, at: Offset) {
        if (side != seekSide) seekSeconds = 0
        seekSide = side
        seekShownSide = side
        seekSeconds += 10
        seekAt = at
        seekTap++
        chrome = false
        if (side < 0) player.seekBack() else player.seekForward()
    }
    // Vertical swipes: brightness on the left half, volume on the right.
    var levelKind by remember { mutableStateOf(LevelKind.VOLUME) }
    var level by remember { mutableFloatStateOf(0f) }
    var levelShown by remember { mutableStateOf(false) }
    var levelReleased by remember { mutableIntStateOf(0) }
    // Pinch with two fingers: spread to fill the whole screen (edges cut off), pinch to fit the video again.
    var fill by remember { mutableStateOf(false) }
    var zoomHint by remember { mutableIntStateOf(0) }
    var zoomShown by remember { mutableStateOf(false) }
    LaunchedEffect(zoomHint) {
        if (zoomHint == 0) return@LaunchedEffect
        zoomShown = true
        delay(1200)
        zoomShown = false
    }
    var boxSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    // Double taps, swipes and the pinch work only with the picture held sideways; upright a tap just shows or
    // hides the controls. Turning the phone ends whatever a gesture was showing.
    val gestures = boxSize.width > boxSize.height
    LaunchedEffect(gestures) {
        if (gestures) return@LaunchedEffect
        seekSide = 0
        seekSeconds = 0
        levelShown = false
        zoomShown = false
    }
    val fillFraction by androidx.compose.animation.core.animateFloatAsState(
        if (fill && gestures) 1f else 0f, androidx.compose.animation.core.tween(220), label = "fill",
    )
    LaunchedEffect(levelReleased) {
        if (levelReleased == 0) return@LaunchedEffect
        delay(700)
        levelShown = false
    }

    // Remote (Android TV): with the controls hidden, Left/Right jump 10 s, OK plays/pauses and shows the
    // controls, Up/Down show them; media keys work always. While the controls are shown the arrows move
    // between the buttons and every key press keeps them on screen.
    val tv = app.pliko.ui.tv.LocalTv.current
    val rootFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val playFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var playFocused by remember { mutableStateOf(false) }
    fun togglePlay() {
        when {
            ui.ended -> { player.seekTo(ui.index, 0); player.play() }
            player.playWhenReady -> player.pause()
            else -> player.play()
        }
    }
    fun keySeek(side: Int) = seekBy(side, Offset(boxSize.width * (if (side < 0) 0.2f else 0.8f), boxSize.height / 2f))

    FullScreenWindow(onClose, immersive = !chrome) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        // Swiping brightness to the bottom switches to automatic brightness (phone only, not on TV).
        val levels = remember(window) { VideoLevels(context, window, allowAuto = !tv) }
        DisposableEffect(levels) { onDispose { levels.release() } }
        LaunchedEffect(chrome) {
            delay(60)
            // Retried: right after the video opens the window may not take focus yet, and the remote's focus
            // then ended up on the buttons at the top.
            if (chrome) app.pliko.ui.tv.requestUntilFocused(playFocus, tries = 30) { playFocused }
            else runCatching { rootFocus.requestFocus() }
        }
        // TV: Back first hides the controls; with the controls hidden, Back closes the video.
        androidx.activity.compose.BackHandler(enabled = tv && chrome && picker == TrackPicker.NONE) { chrome = false }
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .onSizeChanged { boxSize = it }
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    touch()
                    val hidden = !chrome
                    when (e.key) {
                        Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> { togglePlay(); true }
                        Key.MediaFastForward -> { keySeek(1); true }
                        Key.MediaRewind -> { keySeek(-1); true }
                        Key.DirectionLeft -> if (hidden) { keySeek(-1); true } else false
                        Key.DirectionRight -> if (hidden) { keySeek(1); true } else false
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (hidden) { togglePlay(); chrome = true; true } else false
                        Key.DirectionUp, Key.DirectionDown -> if (hidden) { chrome = true; true } else false
                        else -> false
                    }
                }
                .focusRequester(rootFocus)
                .focusable()
                .pointerInput(gestures) {
                    if (!gestures) return@pointerInput
                    // Runs before the tap and swipe gestures (initial pass): once two fingers touch, they
                    // belong to the pinch, so no seek, play / pause, brightness or volume change happens.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var start = 0f
                        var pinched = false
                        var decided = false
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val down = event.changes.filter { it.pressed }
                            if (down.size >= 2) {
                                val distance = (down[0].position - down[1].position).getDistance()
                                if (!pinched) { pinched = true; start = distance }
                                else if (!decided && start > 0f) {
                                    val ratio = distance / start
                                    if (ratio > 1.12f || ratio < 0.89f) {
                                        decided = true
                                        fill = ratio > 1f
                                        zoomHint++
                                        chrome = false
                                    }
                                }
                            }
                            // After a pinch, lifting the fingers one by one is not a tap either.
                            if (pinched) event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(gestures) {
                    if (!gestures) {
                        // A plain tap only: moving the finger or adding a second one does nothing.
                        awaitEachGesture {
                            val start = awaitFirstDown().position
                            var tap = true
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.size > 1 || event.changes.any {
                                        it.isConsumed || (it.position - start).getDistance() > viewConfiguration.touchSlop
                                    }
                                ) tap = false
                            } while (event.changes.any { it.pressed })
                            if (tap) chrome = !chrome
                        }
                        return@pointerInput
                    }
                    fun side(o: Offset) = when {
                        o.x < size.width * 0.4f -> -1
                        o.x > size.width * 0.6f -> 1
                        else -> 0
                    }
                    detectTapGestures(
                        onTap = { o ->
                            // While a double-tap series runs, single taps on the same side keep seeking.
                            if (seekSide != 0 && side(o) == seekSide) seekBy(seekSide, o) else chrome = !chrome
                        },
                        onDoubleTap = { o ->
                            when (val s = side(o)) {
                                0 -> if (player.isPlaying) player.pause() else player.play()
                                else -> {
                                    if (seekSide == s) seekBy(s, o)
                                    seekBy(s, o)
                                }
                            }
                        },
                    )
                }
                .pointerInput(levels, gestures) {
                    if (!gestures) return@pointerInput
                    var active: LevelKind? = null
                    detectVerticalDragGestures(
                        onDragStart = { o ->
                            // Leave the top and bottom edges to the system bars gestures.
                            val edge = 48.dp.toPx()
                            active = if (o.y < edge || o.y > size.height - edge) null
                            else if (o.x < size.width / 2f) LevelKind.BRIGHTNESS else LevelKind.VOLUME
                            active?.let {
                                levelKind = it
                                level = levels.read(it)
                                levelShown = true
                                chrome = false
                            }
                        },
                        onDragEnd = { if (active != null) levelReleased++; active = null },
                        onDragCancel = { if (active != null) levelReleased++; active = null },
                        onVerticalDrag = { change, dy ->
                            val kind = active ?: return@detectVerticalDragGestures
                            change.consume()
                            // Two thirds of the screen height go from 0 to 100 %.
                            level = (level - dy / (size.height * 0.66f)).coerceIn(0f, 1f)
                            levels.set(kind, level)
                        },
                    )
                }
                .testTag("video_player"),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { ctx -> SurfaceView(ctx).also { engine.exo.setVideoSurfaceView(it) } },
                modifier = videoSize(boxSize, aspect.coerceIn(0.2f, 5f), fillFraction).testTag("video_surface"),
            )
            ZoomHint(zoomShown, fill, Modifier.align(Alignment.TopCenter))
            if (ui.buffering && failed == null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.testTag("video_buffering")) {
                    app.pliko.ui.update.PlikoProgress(null, Modifier.width(150.dp).height(10.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(
                        stringResource(if (engine.isConverting) R.string.player_converting else R.string.player_buffering),
                        color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp,
                    )
                }
            }
            failed?.let { ref ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(32.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
                        .background(Pliko.colors.cardSolid).padding(22.dp).testTag("video_error"),
                ) {
                    Text(stringResource(R.string.player_cannot_play, ref.name), color = Pliko.colors.text, fontSize = 15.sp)
                    Spacer(Modifier.height(14.dp))
                    app.pliko.ui.components.DialogButton(onClick = { openElsewhere(context, ref) }, primary = true, modifier = Modifier.width(240.dp)) {
                        Text(stringResource(R.string.player_open_with))
                    }
                }
            }
            SubtitleOverlay(
                lines = if (tracks.ownCues.isNotEmpty()) {
                    app.pliko.core.media.Subtitles.at(tracks.ownCues, subtitleClock - tracks.ownOffset).map { it.text }
                } else tracks.nativeCues.mapNotNull { c -> c.text?.toString()?.takeIf { it.isNotBlank() } },
                pictures = if (tracks.ownCues.isNotEmpty()) emptyList() else tracks.nativeCues.filter { it.bitmap != null },
                lifted = chrome,
                box = boxSize,
            )
            SeekHint(seekSide != 0, seekShownSide, seekSeconds, seekTap, seekAt)
            LevelIndicator(levelShown, levelKind, level, auto = levelKind == LevelKind.BRIGHTNESS && level <= 0f && !tv)
            AnimatedVisibility(chrome, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
                    val current = items.getOrNull(ui.index)
                    Box(Modifier.align(Alignment.TopCenter)) {
                        ViewerTopBar(
                            title = current?.name ?: "",
                            counter = if (items.size > 1) "${ui.index + 1} / ${items.size}" else null,
                            onClose = onClose,
                            onOpenWith = { current?.let { engine.exo.pause(); openElsewhere(context, it) } },
                            actions = {
                                if (tracks.hasSubtitles) PlikoIconButton(
                                    onClick = { touch(); picker = TrackPicker.SUBTITLES },
                                    modifier = Modifier.focusRequester(subtitlesFocus).testTag("video_subtitles"),
                                ) { Icon(Icons.Default.Subtitles, stringResource(R.string.player_subtitles), tint = Color.White) }
                                if (tracks.hasAudioChoice) PlikoIconButton(
                                    onClick = { touch(); picker = TrackPicker.AUDIO },
                                    modifier = Modifier.focusRequester(audioFocus).testTag("video_audio"),
                                ) { Icon(Icons.Default.Audiotrack, stringResource(R.string.player_audio_track), tint = Color.White) }
                            },
                        )
                    }
                    // Middle: 10 s back, play / pause, 10 s forward (and previous / next video).
                    Row(
                        Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        if (items.size > 1) RoundControl(Icons.Default.SkipPrevious, R.string.player_previous, enabled = ui.index > 0) { touch(); player.seekToPreviousMediaItem() }
                        RoundControl(Icons.Default.Replay10, R.string.player_back10) { touch(); player.seekBack() }
                        Box(
                            Modifier.size(68.dp).focusRequester(playFocus).onFocusChanged { playFocused = it.isFocused }.clip(CircleShape).background(Pliko.colors.accent)
                                .clickable {
                                    touch()
                                    togglePlay()
                                }
                                .testTag("video_play"),
                            contentAlignment = Alignment.Center,
                        ) {
                            val icon = when {
                                ui.ended -> Icons.Default.Replay
                                ui.wantsPlay -> Icons.Default.Pause
                                else -> Icons.Default.PlayArrow
                            }
                            Icon(icon, stringResource(if (ui.wantsPlay && !ui.ended) R.string.player_pause else R.string.player_play), tint = Pliko.colors.onAccent, modifier = Modifier.size(38.dp))
                        }
                        RoundControl(Icons.Default.Forward10, R.string.player_forward10) { touch(); player.seekForward() }
                        if (items.size > 1) RoundControl(Icons.Default.SkipNext, R.string.player_next, enabled = ui.index < items.size - 1) { touch(); player.seekToNextMediaItem() }
                    }
                    // Bottom: times, seek bar with the buffered part, rotation.
                    Column(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                            .navigationBarsPadding().padding(start = 16.dp, end = 8.dp, top = 24.dp, bottom = 10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val tnum = TextStyle(fontFeatureSettings = "tnum")
                            Text(formatTime(dragging ?: ui.position), color = Color.White, fontSize = 13.sp, style = tnum, modifier = Modifier.testTag("video_position"))
                            Text(
                                " / " + (if (ui.duration > 0) formatTime(ui.duration) else "–:––"),
                                color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, style = tnum,
                            )
                            Spacer(Modifier.weight(1f))
                            // A TV does not rotate.
                            if (!tv) PlikoIconButton(onClick = {
                                touch()
                                landscape = !landscape
                                activity?.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }, modifier = Modifier.testTag("video_rotate")) {
                                Icon(Icons.Default.ScreenRotation, stringResource(R.string.player_rotate), tint = Color.White)
                            }
                        }
                        SeekBar(
                            ui.position, ui.duration, ui.buffered, Pliko.colors.accent, Color.White.copy(alpha = 0.25f), Color.White,
                            onSeek = { touch(); player.seekTo(it) }, onDragging = { dragging = it },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
            }
            if (picker != TrackPicker.NONE) {
                val subtitles = picker == TrackPicker.SUBTITLES
                androidx.activity.compose.BackHandler { picker = TrackPicker.NONE }
                TrackPanel(
                    title = stringResource(if (subtitles) R.string.player_subtitles else R.string.player_audio_track),
                    options = if (subtitles) tracks.subtitleOptions() else tracks.audioOptions(),
                    onPick = { tracks.select(it); picker = TrackPicker.NONE },
                    onDismiss = { picker = TrackPicker.NONE },
                )
                DisposableEffect(subtitles) {
                    onDispose { runCatching { (if (subtitles) subtitlesFocus else audioFocus).requestFocus() } }
                }
            }
        }
    }
}

/**
 * Size of the picture: fitted inside the screen (black bars), filling it (the edges that do not fit are
 * cut off) or, while switching, in between.
 */
@Composable
private fun videoSize(box: androidx.compose.ui.unit.IntSize, aspect: Float, fill: Float): Modifier {
    if (box.width == 0 || box.height == 0) return Modifier.aspectRatio(aspect)
    val w = box.width.toFloat()
    val h = box.height.toFloat()
    val wider = w / h > aspect
    val fitW = if (wider) h * aspect else w
    val fitH = if (wider) h else w / aspect
    val fillW = if (wider) w else h * aspect
    val fillH = if (wider) w / aspect else h
    val density = androidx.compose.ui.platform.LocalDensity.current
    return with(density) {
        Modifier.requiredSize((fitW + (fillW - fitW) * fill).toDp(), (fitH + (fillH - fitH) * fill).toDp())
    }
}

/** Short note after a pinch: "Fill screen" or "Fit to screen". */
@Composable
private fun ZoomHint(visible: Boolean, fill: Boolean, modifier: Modifier) {
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        Row(
            Modifier.statusBarsPadding().padding(top = 24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f))
                .padding(horizontal = 16.dp, vertical = 9.dp).testTag("video_zoom_hint"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (fill) Icons.Default.ZoomOutMap else Icons.Default.FitScreen, null, tint = Color.White, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(if (fill) R.string.player_zoom_fill else R.string.player_zoom_fit),
                color = Color.White, fontSize = 14.sp, modifier = Modifier.testTag("video_zoom_text"),
            )
        }
    }
}

/** How long after the last tap further taps on the same side still seek. */
private const val SEEK_SERIES_MS = 1100L

@Composable
private fun RoundControl(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(52.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, stringResource(label), tint = if (enabled) Color.White else Color.White.copy(alpha = 0.35f), modifier = Modifier.size(30.dp))
    }
}

private enum class TrackPicker { NONE, SUBTITLES, AUDIO }

/** Subtitles on top of the video: white with a black outline, above the controls while they are shown. */
@Composable
private fun SubtitleOverlay(
    lines: List<String>,
    pictures: List<androidx.media3.common.text.Cue>,
    lifted: Boolean,
    box: androidx.compose.ui.unit.IntSize,
) {
    if (lines.isEmpty() && pictures.isEmpty()) return
    val density = androidx.compose.ui.platform.LocalDensity.current
    val short = minOf(box.width, box.height).takeIf { it > 0 } ?: return
    val size = with(density) { (short * 0.052f).toSp() }
    val bottom by androidx.compose.animation.core.animateDpAsState(if (lifted) 112.dp else 22.dp, label = "subs")
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = bottom, start = 24.dp, end = 24.dp), contentAlignment = Alignment.BottomCenter) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.testTag("video_subtitle_text")) {
            pictures.forEach { cue ->
                val bmp = cue.bitmap ?: return@forEach
                val width = with(density) { (box.width * (if (cue.size > 0f && cue.size <= 1f) cue.size else 0.6f)).toDp() }
                androidx.compose.foundation.Image(
                    bmp.asImageBitmap(), null,
                    modifier = Modifier.width(width).aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1)),
                )
            }
            val text = lines.joinToString("\n")
            if (text.isNotEmpty()) Box {
                val base = TextStyle(fontSize = size, lineHeight = size * 1.18f, textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                Text(text, style = base.copy(color = Color.Black, drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(width = with(density) { (size.toPx() * 0.16f) }, join = androidx.compose.ui.graphics.StrokeJoin.Round)))
                Text(text, style = base.copy(color = Color.White), modifier = Modifier.testTag("video_subtitle"))
            }
        }
    }
}

/** List of subtitles or audio tracks sliding in from the right; tapping outside closes it. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun TrackPanel(title: String, options: List<TrackOption>, onPick: (TrackOption) -> Unit, onDismiss: () -> Unit) {
    val first = remember { androidx.compose.ui.focus.FocusRequester() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
    ) {
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(340.dp)
                .background(Color(0xF2181A1F))
                .pointerInput(Unit) { detectTapGestures { } }
                .focusProperties { exit = { androidx.compose.ui.focus.FocusRequester.Cancel } }
                .focusGroup()
                .statusBarsPadding().navigationBarsPadding().padding(vertical = 12.dp)
                .testTag("track_panel"),
        ) {
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                val focusIndex = options.indexOfFirst { it.selected }.coerceAtLeast(0)
                options.forEachIndexed { i, o ->
                    Row(
                        Modifier.fillMaxWidth()
                            .let { if (i == focusIndex) it.focusRequester(first) else it }
                            .clickable(enabled = o.enabled) { onPick(o) }
                            .semantics { selected = o.selected }
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                            .testTag("track_option"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (o.selected) Icons.Default.RadioButtonChecked else Icons.Default.RadioButtonUnchecked, null,
                            tint = if (o.selected) Pliko.colors.accent else Color.White.copy(alpha = if (o.enabled) 0.7f else 0.3f),
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(o.title, color = Color.White.copy(alpha = if (o.enabled) 1f else 0.4f), fontSize = 16.sp)
                            o.detail?.let { Text(it, color = Color.White.copy(alpha = if (o.enabled) 0.6f else 0.3f), fontSize = 13.sp) }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        delay(60)
        runCatching { first.requestFocus() }
    }
}
