package app.pliko.ui.player

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import app.pliko.R
import app.pliko.media.MusicPlayer
import app.pliko.ui.theme.Pliko

/**
 * The music player over every screen: a small card at the bottom with the screen dimmed behind it
 * (like the progress card of extracting), and after "W tle" a slim bar above the bottom tabs. The
 * media notification keeps the music going outside Pliko.
 */
@Composable
fun BoxScope.MusicHost(barBottomPadding: androidx.compose.ui.unit.Dp) {
    val active by MusicPlayer.active.collectAsState()
    val expanded by MusicPlayer.expanded.collectAsState()
    val context = LocalContext.current
    val player = if (active) MusicPlayer.engine(context).player else null
    val ui = rememberPlaybackUi(player)

    // Dimmed screen behind the card; a tap on it sends the player to the background.
    AnimatedVisibility(
        visible = active && expanded,
        enter = fadeIn(), exit = fadeOut(),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f))
                // A tap, not a clickable: the remote must not be able to focus the empty dim area.
                .pointerInput(Unit) { detectTapGestures { MusicPlayer.sendToBackground() } }
                .testTag("music_scrim"),
        )
    }
    BackHandler(enabled = active && expanded) { MusicPlayer.sendToBackground() }
    AnimatedVisibility(
        visible = active && expanded,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        player?.let { MusicCard(it, ui) }
    }
    AnimatedVisibility(
        visible = active && !expanded,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = barBottomPadding),
    ) {
        player?.let { MusicBar(it, ui) }
    }
}

@Composable
private fun PlayButton(player: Player, ui: PlaybackUi, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val colors = Pliko.colors
    Box(
        modifier.size(size).clip(CircleShape).background(colors.accent)
            .clickable {
                when {
                    ui.ended -> { player.seekTo(0, 0); player.play() }
                    player.playWhenReady -> { player.pause(); ui.wantsPlay = false }
                    else -> { player.play(); ui.wantsPlay = true }
                }
            }
            .testTag("music_play"),
        contentAlignment = Alignment.Center,
    ) {
        if (ui.buffering) {
            androidx.compose.material3.CircularProgressIndicator(
                color = colors.onAccent, strokeWidth = 2.5.dp, modifier = Modifier.size(size * 0.5f).testTag("music_buffering"),
            )
        } else {
            Icon(
                if (ui.wantsPlay && !ui.ended) Icons.Default.Pause else Icons.Default.PlayArrow,
                stringResource(if (ui.wantsPlay && !ui.ended) R.string.player_pause else R.string.player_play),
                tint = colors.onAccent, modifier = Modifier.size(size * 0.55f),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun MusicCard(player: Player, ui: PlaybackUi) {
    val colors = Pliko.colors
    val context = LocalContext.current
    val failed by MusicPlayer.failed.collectAsState()
    var dragging by remember { mutableStateOf<Long?>(null) }
    Column(
        Modifier.windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 12.dp, vertical = 12.dp).widthIn(max = 560.dp).fillMaxWidth()
            .shadow(16.dp, RoundedCornerShape(28.dp))
            .clip(RoundedCornerShape(28.dp)).background(colors.card)
            .pointerInput(Unit) { detectTapGestures { } }
            // Remote: the focus stays inside the card while it is open (Back sends it to the background).
            .focusProperties { exit = { FocusRequester.Cancel } }
            .focusGroup()
            .padding(start = 20.dp, end = 10.dp, top = 18.dp, bottom = 16.dp)
            .testTag("music_card"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PlayButton(player, ui, 52.dp, Modifier.focusRequester(app.pliko.ui.tv.rememberInitialFocus()))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    ui.title.ifEmpty { " " }, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1200).testTag("music_title"),
                )
                val sub = if (ui.count > 1) stringResource(R.string.player_track_of, ui.index + 1, ui.count) else stringResource(R.string.player_music)
                Text(sub, color = colors.textSecondary, fontSize = 13.sp, maxLines = 1)
            }
            PlikoIconButton(onClick = { MusicPlayer.close(context) }, modifier = Modifier.testTag("music_close")) {
                Icon(Icons.Default.Close, stringResource(R.string.close), tint = colors.text)
            }
        }
        failed?.let { name ->
            Text(
                stringResource(R.string.player_cannot_play, name), color = app.pliko.ui.components.DangerRed, fontSize = 13.sp,
                modifier = Modifier.padding(top = 8.dp, end = 10.dp).testTag("music_error"),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.padding(end = 10.dp)) {
            val tnum = TextStyle(fontFeatureSettings = "tnum")
            Text(formatTime(dragging ?: ui.position), color = colors.textSecondary, fontSize = 13.sp, style = tnum, modifier = Modifier.testTag("music_position"))
            Spacer(Modifier.weight(1f))
            Text(if (ui.duration > 0) formatTime(ui.duration) else "–:––", color = colors.textSecondary, fontSize = 13.sp, style = tnum)
        }
        SeekBar(
            ui.position, ui.duration, ui.buffered, colors.accent, colors.search, colors.card,
            onSeek = { player.seekTo(it) }, onDragging = { dragging = it },
            modifier = Modifier.padding(end = 10.dp),
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 10.dp)) {
            if (ui.count > 1) {
                PlikoIconButton(onClick = { player.seekToPreviousMediaItem() }, enabled = ui.index > 0, modifier = Modifier.testTag("music_prev")) {
                    Icon(Icons.Default.SkipPrevious, stringResource(R.string.player_previous), tint = if (ui.index > 0) colors.text else colors.textSecondary.copy(alpha = 0.4f))
                }
                PlikoIconButton(onClick = { player.seekToNextMediaItem() }, enabled = ui.index < ui.count - 1, modifier = Modifier.testTag("music_next")) {
                    Icon(Icons.Default.SkipNext, stringResource(R.string.player_next), tint = if (ui.index < ui.count - 1) colors.text else colors.textSecondary.copy(alpha = 0.4f))
                }
            }
            Spacer(Modifier.weight(1f))
            androidx.compose.material3.Button(
                onClick = { MusicPlayer.sendToBackground() },
                shape = RoundedCornerShape(16.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = colors.search, contentColor = colors.text),
                elevation = null,
                modifier = Modifier.height(44.dp).testTag("music_background"),
            ) { Text(stringResource(R.string.op_background), fontSize = 15.sp, fontWeight = FontWeight.Medium) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MusicBar(player: Player, ui: PlaybackUi) {
    val colors = Pliko.colors
    val context = LocalContext.current
    Column(
        Modifier.padding(horizontal = 16.dp).widthIn(max = 520.dp).fillMaxWidth()
            .shadow(10.dp, RoundedCornerShape(22.dp))
            .clip(RoundedCornerShape(22.dp)).background(colors.card)
            .clickable { MusicPlayer.bringToFront() }
            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
            .testTag("music_bar"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Start) {
            PlayButton(player, ui, 38.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.MusicNote, null, tint = colors.accent, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        ui.title.ifEmpty { " " }, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500),
                    )
                }
                Spacer(Modifier.height(6.dp))
                val f = if (ui.duration > 0) (ui.position.toFloat() / ui.duration).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.search)) {
                    Box(Modifier.fillMaxWidth(f).height(4.dp).clip(CircleShape).background(colors.accent))
                }
            }
            Text(
                formatTime(ui.position), color = colors.textSecondary, fontSize = 12.sp,
                style = TextStyle(fontFeatureSettings = "tnum"), modifier = Modifier.padding(start = 10.dp),
            )
            PlikoIconButton(onClick = { MusicPlayer.close(context) }, modifier = Modifier.testTag("music_bar_close")) {
                Icon(Icons.Default.Close, stringResource(R.string.close), tint = colors.textSecondary)
            }
        }
    }
}
