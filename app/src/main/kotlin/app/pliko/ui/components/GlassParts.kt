package app.pliko.ui.components

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.onConsumedWindowInsetsChanged
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MenuDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.pliko.ui.theme.Backdrop
import app.pliko.ui.theme.GlassKind
import app.pliko.ui.theme.GlassMode
import app.pliko.ui.theme.LocalAppBackdrop
import app.pliko.ui.theme.LocalGlass
import app.pliko.ui.theme.Pliko
import app.pliko.ui.theme.backdropSource
import app.pliko.ui.theme.glass
import app.pliko.ui.theme.rememberBackdrop
import app.pliko.ui.theme.screenBackground

/** The app's dropdown menu: rounded card, or glass over the whole screen when an effect is on. */
@Composable
fun PlikoMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = LocalGlass.current != GlassMode.OFF
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        shape = RoundedCornerShape(18.dp),
        containerColor = if (glass) Color.Transparent else Pliko.colors.card,
        tonalElevation = if (glass) 0.dp else MenuDefaults.TonalElevation,
        shadowElevation = if (glass) 0.dp else MenuDefaults.ShadowElevation,
        offset = offset,
        modifier = (if (glass) Modifier.glass(18.dp, GlassKind.PANEL, LocalAppBackdrop.current) else Modifier)
            .padding(horizontal = 6.dp).then(modifier),
        content = content,
    )
}

/**
 * A screen with a top bar and maybe a bottom bar. Normally they are stacked; with an effect on, the content fills
 * the whole screen and scrolls under glass bars. [content] gets the room the bars take: put it inside the scrolling
 * part (contentPadding, or padding after verticalScroll).
 * On a TV the content always stays between the bars: the remote could otherwise focus items hidden under one.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun GlassScaffold(
    top: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    bottom: (@Composable () -> Unit)? = null,
    topEstimate: Dp = 64.dp,
    content: @Composable (PaddingValues) -> Unit,
) {
    if (LocalGlass.current == GlassMode.OFF) {
        Column(modifier.fillMaxSize().background(Pliko.colors.background).statusBarsPadding()) {
            top()
            Box(Modifier.weight(1f)) { content(PaddingValues()) }
            bottom?.invoke()
        }
        return
    }
    val backdrop = rememberBackdrop()
    val density = LocalDensity.current
    // Inside a split-view pane the system bars are taken care of by the screen around it.
    var consumed by remember { mutableStateOf(WindowInsets(0)) }
    val status = WindowInsets.statusBars.exclude(consumed).asPaddingValues().calculateTopPadding()
    val navigation = WindowInsets.navigationBars.exclude(consumed).asPaddingValues().calculateBottomPadding()
    var topHeight by remember { mutableStateOf(status + topEstimate) }
    var bottomHeight by remember { mutableStateOf(0.dp) }
    val insets = PaddingValues(top = topHeight, bottom = if (bottom != null) maxOf(bottomHeight, navigation) else navigation)
    val slide = !app.pliko.ui.tv.LocalTv.current
    Box(modifier.fillMaxSize().onConsumedWindowInsetsChanged { consumed = it }) {
        Box(
            Modifier.fillMaxSize().backdropSource(backdrop).screenBackground()
                // The insets passed on already hold the navigation bar.
                .consumeWindowInsets(WindowInsets.navigationBars)
                .then(if (slide) Modifier else Modifier.padding(insets)),
        ) { content(if (slide) insets else PaddingValues()) }
        GlassTopBar(backdrop, status, Modifier.onSizeChanged { topHeight = with(density) { it.height.toDp() } }, top)
        if (bottom != null) {
            GlassBottomBar(
                backdrop,
                Modifier.align(Alignment.BottomCenter).onSizeChanged { bottomHeight = with(density) { it.height.toDp() } },
            ) { bottom() }
        }
    }
}

@Composable
private fun GlassTopBar(backdrop: Backdrop?, status: Dp, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (LocalGlass.current == GlassMode.LIQUID) {
        // A floating pane; the status bar above it stays readable because the content fades into the wallpaper there.
        Box(modifier.fillMaxWidth().blockTouches()) {
            Box(
                Modifier.fillMaxWidth().height(status + 16.dp)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(0f to Color.Black, 0.6f to Color.Black.copy(alpha = 0.88f), 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                    }
                    .screenBackground(),
            )
            Column(
                Modifier.statusBarsPadding().padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 8.dp).fillMaxWidth()
                    .glass(28.dp, GlassKind.BAR, backdrop),
                content = content,
            )
        }
    } else {
        Column(modifier.fillMaxWidth().blockTouches().glass(0.dp, GlassKind.BAR, backdrop, line = Alignment.Bottom).statusBarsPadding(), content = content)
    }
}

/**
 * A pane of the split view: its [header] is glass over the list too. [insets] is the room taken by the screen's bars
 * over this pane; [content] gets it with the header's height added.
 */
@Composable
fun GlassPane(insets: PaddingValues, header: @Composable ColumnScope.() -> Unit, modifier: Modifier = Modifier, content: @Composable (PaddingValues) -> Unit) {
    if (LocalGlass.current == GlassMode.OFF || app.pliko.ui.tv.LocalTv.current) {
        Column(modifier.fillMaxSize()) {
            header()
            Box(Modifier.weight(1f)) { content(PaddingValues()) }
        }
        return
    }
    val backdrop = rememberBackdrop()
    val density = LocalDensity.current
    var height by remember { mutableStateOf(82.dp) }
    val top = insets.calculateTopPadding()
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().backdropSource(backdrop).screenBackground()) {
            content(PaddingValues(top = top + height, bottom = insets.calculateBottomPadding()))
        }
        val bar = Modifier.padding(top = top).onSizeChanged { height = with(density) { it.height.toDp() } }
        if (LocalGlass.current == GlassMode.LIQUID) {
            Column(
                bar.padding(horizontal = 10.dp, vertical = 4.dp).fillMaxWidth().blockTouches().glass(22.dp, GlassKind.BAR, backdrop),
                content = header,
            )
        } else {
            Column(bar.fillMaxWidth().blockTouches().glass(0.dp, GlassKind.BAR, backdrop, line = Alignment.Bottom), content = header)
        }
    }
}

/** Bottom bar: edge to edge for blur, a floating capsule for liquid glass. */
@Composable
fun GlassBottomBar(backdrop: Backdrop?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (LocalGlass.current == GlassMode.LIQUID) {
        Box(
            modifier.navigationBarsPadding().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 10.dp).fillMaxWidth()
                .blockTouches().glass(30.dp, GlassKind.BAR, backdrop),
        ) { content() }
    } else {
        Box(modifier.fillMaxWidth().blockTouches().glass(0.dp, GlassKind.BAR, backdrop, line = Alignment.Top)) { content() }
    }
}

/** Background of a bar's own row: nothing while the glass bar around it is the background. */
@Composable
fun Modifier.barBackground(color: Color): Modifier = if (LocalGlass.current == GlassMode.OFF) background(color) else this

/** Taps on a bar's empty spots must not reach the list scrolling under it. */
private fun Modifier.blockTouches(): Modifier = pointerInput(Unit) {}
