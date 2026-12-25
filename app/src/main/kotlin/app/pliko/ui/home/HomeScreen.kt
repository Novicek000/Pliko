package app.pliko.ui.home

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import app.pliko.ui.components.GlassBottomBar
import app.pliko.ui.theme.backdropSource
import app.pliko.ui.theme.rememberBackdrop
import app.pliko.ui.theme.LocalCardBackdrop
import app.pliko.ui.theme.LocalGlass
import app.pliko.ui.theme.GlassMode
import app.pliko.ui.theme.screenBackground
import app.pliko.ui.components.PlikoMenu
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pliko.R
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.theme.Pliko

@Composable
fun HomeScreen() {
    val navigator = LocalNavigator.current
    val tab = navigator.homeTab
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) { SeasonState.refresh(context) }
    // Snow in December, pumpkins at Halloween, eggs at Easter: behind the content.
    val season = activeSeason()
    // Liquid glass cards blur what falls behind them.
    val behind = if (season == app.pliko.core.season.Season.NONE || LocalGlass.current != GlassMode.LIQUID) null else rememberBackdrop()
    val decoration: @Composable () -> Unit = {
        if (behind == null) SeasonalBackground(season)
        else Box(Modifier.fillMaxSize().backdropSource(behind).screenBackground()) { SeasonalBackground(season, onFrame = { behind.invalidate() }) }
    }
    val content: @Composable () -> Unit = {
        androidx.compose.runtime.CompositionLocalProvider(LocalCardBackdrop provides behind) {
            when (tab) {
                0 -> FilesTab()
                1 -> RecentTab()
                else -> TagsTab()
            }
        }
    }
    if (app.pliko.ui.components.Adaptive.landscape() || app.pliko.ui.components.Adaptive.wide()) {
        // Landscape and tablets: tabs in a side rail, content centred at a readable width.
        // With glass bars on, the content runs under the system navigation bar (a tall taskbar on tablets), so the lists
        // need that much more room at their end. Without them the bar is already left out by the activity.
        val bottomInset = if (LocalGlass.current == GlassMode.OFF) 0.dp else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        // The decoration fills the whole screen, also beside the content and behind the rail.
        Box(Modifier.fillMaxSize().screenBackground()) {
            decoration()
            androidx.compose.foundation.layout.Row(Modifier.fillMaxSize()) {
                androidx.compose.material3.NavigationRail(
                    containerColor = Color.Transparent,
                    modifier = Modifier.statusBarsPadding().navigationBarsPadding().testTag("home_rail"),
                ) {
                    Spacer(Modifier.weight(1f))
                    RailItem(tab == 0, Icons.Filled.Folder, Icons.Outlined.Folder, stringResource(R.string.tab_files)) { navigator.homeTab = 0 }
                    RailItem(tab == 1, Icons.Filled.Schedule, Icons.Outlined.Schedule, stringResource(R.string.tab_recent)) { navigator.homeTab = 1 }
                    RailItem(tab == 2, Icons.Filled.Bookmark, Icons.Outlined.BookmarkBorder, stringResource(R.string.tab_tags)) { navigator.homeTab = 2 }
                    Spacer(Modifier.weight(1f))
                }
                Box(Modifier.weight(1f).fillMaxHeight().statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = 840.dp).fillMaxWidth().fillMaxHeight()) {
                        androidx.compose.runtime.CompositionLocalProvider(LocalHomeBarInset provides bottomInset) { content() }
                    }
                }
            }
        }
        return
    }
    val tabs: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize()) {
            decoration()
            content()
        }
    }
    val glass = LocalGlass.current
    if (glass != GlassMode.OFF) {
        GlassHome(glass, tab, { navigator.homeTab = it }, tabs)
        return
    }
    Column(Modifier.fillMaxSize().screenBackground()) {
        Box(Modifier.weight(1f).statusBarsPadding()) { tabs() }
        NavigationBar(containerColor = Pliko.colors.background, tonalElevation = 0.dp) {
            TabItem(tab == 0, Icons.Filled.Folder, Icons.Outlined.Folder, stringResource(R.string.tab_files)) { navigator.homeTab = 0 }
            TabItem(tab == 1, Icons.Filled.Schedule, Icons.Outlined.Schedule, stringResource(R.string.tab_recent)) { navigator.homeTab = 1 }
            TabItem(tab == 2, Icons.Filled.Bookmark, Icons.Outlined.BookmarkBorder, stringResource(R.string.tab_tags)) { navigator.homeTab = 2 }
        }
    }
}

/** Room the glass bottom bar, or the system navigation bar beside the rail, takes over the tabs' content. */
val LocalHomeBarInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

private data class HomeTab(val selectedIcon: ImageVector, val icon: ImageVector, val label: Int)

private val homeTabs = listOf(
    HomeTab(Icons.Filled.Folder, Icons.Outlined.Folder, R.string.tab_files),
    HomeTab(Icons.Filled.Schedule, Icons.Outlined.Schedule, R.string.tab_recent),
    HomeTab(Icons.Filled.Bookmark, Icons.Outlined.BookmarkBorder, R.string.tab_tags),
)

/** The home screen with a glass bottom bar the content scrolls under. */
@Composable
private fun GlassHome(mode: GlassMode, tab: Int, onTab: (Int) -> Unit, tabs: @Composable () -> Unit) {
    val backdrop = rememberBackdrop()
    val density = androidx.compose.ui.platform.LocalDensity.current
    var barHeight by remember { mutableStateOf(80.dp) }
    val tv = app.pliko.ui.tv.LocalTv.current
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().backdropSource(backdrop).screenBackground()) {
            androidx.compose.runtime.CompositionLocalProvider(LocalHomeBarInset provides if (tv) 0.dp else barHeight) {
                // A remote must not focus items hidden under the bar, so on a TV the content ends above it.
                Box(Modifier.statusBarsPadding().padding(bottom = if (tv) barHeight else 0.dp)) { tabs() }
            }
        }
        GlassBottomBar(
            backdrop,
            Modifier.align(Alignment.BottomCenter).onSizeChanged { barHeight = with(density) { it.height.toDp() } },
        ) {
            if (mode == GlassMode.LIQUID) LiquidTabs(tab, onTab)
            else NavigationBar(containerColor = Color.Transparent, tonalElevation = 0.dp) {
                homeTabs.forEachIndexed { i, t -> TabItem(tab == i, t.selectedIcon, t.icon, stringResource(t.label)) { onTab(i) } }
            }
        }
    }
}

/** Tabs of the liquid glass capsule: the highlight flows to the chosen tab like a drop, stretching on the way. */
@Composable
private fun LiquidTabs(tab: Int, onTab: (Int) -> Unit) {
    val colors = Pliko.colors
    // The leading edge of the drop moves faster than the trailing one.
    val motion = app.pliko.ui.theme.LocalMotion.current
    var previous by remember { androidx.compose.runtime.mutableIntStateOf(tab) }
    val forward = tab >= previous
    androidx.compose.runtime.LaunchedEffect(tab) { previous = tab }
    fun edge(fast: Boolean): androidx.compose.animation.core.AnimationSpec<Float> =
        if (!motion.enabled) androidx.compose.animation.core.snap()
        else androidx.compose.animation.core.spring(dampingRatio = 0.78f, stiffness = (if (fast) 700f else 260f) * motion.speed)
    val start by androidx.compose.animation.core.animateFloatAsState(tab.toFloat(), edge(!forward), label = "drop_start")
    val end by androidx.compose.animation.core.animateFloatAsState(tab + 1f, edge(forward), label = "drop_end")
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    Row(
        Modifier.fillMaxWidth().height(64.dp).drawBehind {
            val cell = size.width / homeTabs.size
            val gap = 5.dp.toPx()
            val left = if (rtl) size.width - end * cell else start * cell
            val area = androidx.compose.ui.geometry.Size(((end - start) * cell - 2 * gap).coerceAtLeast(1f), size.height - 2 * gap)
            val at = androidx.compose.ui.geometry.Offset(left + gap, gap)
            val round = androidx.compose.ui.geometry.CornerRadius(area.height / 2f)
            drawRoundRect(colors.accent.copy(alpha = if (colors.isDark) 0.30f else 0.18f), at, area, round)
            drawRoundRect(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = if (colors.isDark) 0.35f else 0.9f), Color.White.copy(alpha = 0.1f)), at.y, at.y + area.height,
                ),
                at, area, round, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
            )
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        homeTabs.forEachIndexed { i, t ->
            val selected = i == tab
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(androidx.compose.foundation.shape.CircleShape)
                    .selectable(selected, role = androidx.compose.ui.semantics.Role.Tab) { onTab(i) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            ) {
                Icon(if (selected) t.selectedIcon else t.icon, null, tint = if (selected) colors.accent else colors.text)
                Text(
                    stringResource(t.label), color = if (selected) colors.accent else colors.text, maxLines = 1,
                    style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun RailItem(selected: Boolean, selectedIcon: ImageVector, icon: ImageVector, label: String, onClick: () -> Unit) {
    androidx.compose.material3.NavigationRailItem(
        selected = selected,
        onClick = onClick,
        icon = { Icon(if (selected) selectedIcon else icon, label) },
        label = { Text(label) },
        colors = androidx.compose.material3.NavigationRailItemDefaults.colors(
            selectedIconColor = Pliko.colors.text,
            selectedTextColor = Pliko.colors.text,
            unselectedIconColor = Pliko.colors.textSecondary,
            unselectedTextColor = Pliko.colors.textSecondary,
            indicatorColor = Pliko.colors.accent.copy(alpha = 0.14f),
        ),
    )
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TabItem(
    selected: Boolean,
    selectedIcon: ImageVector,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = { Icon(if (selected) selectedIcon else icon, label) },
        label = { Text(label) },
        colors = NavigationBarItemDefaults.colors(
            selectedIconColor = Pliko.colors.text,
            selectedTextColor = Pliko.colors.text,
            unselectedIconColor = Pliko.colors.textSecondary,
            unselectedTextColor = Pliko.colors.textSecondary,
            indicatorColor = Color.Transparent,
        ),
    )
}

/** The "⋮" row above the big title on every tab. */
@Composable
fun HomeTopActions(extra: List<Pair<String, () -> Unit>> = emptyList()) {
    val navigator = LocalNavigator.current
    var menu by remember { mutableStateOf(false) }
    app.pliko.ui.tv.OnMenuKey { menu = true }
    Row(Modifier.fillMaxWidth().height(56.dp).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f))
        Box {
            PlikoIconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more), tint = Pliko.colors.text) }
            PlikoMenu(expanded = menu, onDismissRequest = { menu = false }) {
                extra.forEach { (label, action) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                }
                val homeLabel = stringResource(R.string.app_name)
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.menu_split_view)) },
                    onClick = { menu = false; navigator.push(Screen.Browser("/", homeLabel, split = true)) },
                )
                DropdownMenuItem(text = { Text(stringResource(R.string.settings)) }, onClick = { menu = false; navigator.push(Screen.Settings) })
            }
        }
    }
}
