package app.pliko.ui.home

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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
    val tabs: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize()) {
            // Snow in December, pumpkins at Halloween, eggs at Easter: behind the content.
            val settings by (context.applicationContext as app.pliko.PlikoApplication).container.settings.flow
                .collectAsState(initial = app.pliko.data.Settings())
            // The switch in Settings turns them off; a season picked in the test menu still shows.
            if (settings.seasonalThemes || SeasonState.forcedActive) SeasonalBackground(SeasonState.season)
            when (tab) {
                0 -> FilesTab()
                1 -> RecentTab()
                else -> TagsTab()
            }
        }
    }
    if (app.pliko.ui.components.Adaptive.landscape() || app.pliko.ui.components.Adaptive.wide()) {
        // Landscape and tablets: tabs in a side rail, content centred at a readable width.
        androidx.compose.foundation.layout.Row(Modifier.fillMaxSize().background(Pliko.colors.background)) {
            androidx.compose.material3.NavigationRail(
                containerColor = Pliko.colors.background,
                modifier = Modifier.statusBarsPadding().testTag("home_rail"),
            ) {
                Spacer(Modifier.weight(1f))
                RailItem(tab == 0, Icons.Filled.Folder, Icons.Outlined.Folder, stringResource(R.string.tab_files)) { navigator.homeTab = 0 }
                RailItem(tab == 1, Icons.Filled.Schedule, Icons.Outlined.Schedule, stringResource(R.string.tab_recent)) { navigator.homeTab = 1 }
                RailItem(tab == 2, Icons.Filled.Bookmark, Icons.Outlined.BookmarkBorder, stringResource(R.string.tab_tags)) { navigator.homeTab = 2 }
                Spacer(Modifier.weight(1f))
            }
            Box(Modifier.weight(1f).fillMaxHeight().statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = 840.dp).fillMaxWidth().fillMaxHeight()) { tabs() }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().background(Pliko.colors.background)) {
        Box(Modifier.weight(1f).statusBarsPadding()) { tabs() }
        NavigationBar(containerColor = Pliko.colors.background, tonalElevation = 0.dp) {
            TabItem(tab == 0, Icons.Filled.Folder, Icons.Outlined.Folder, stringResource(R.string.tab_files)) { navigator.homeTab = 0 }
            TabItem(tab == 1, Icons.Filled.Schedule, Icons.Outlined.Schedule, stringResource(R.string.tab_recent)) { navigator.homeTab = 1 }
            TabItem(tab == 2, Icons.Filled.Bookmark, Icons.Outlined.BookmarkBorder, stringResource(R.string.tab_tags)) { navigator.homeTab = 2 }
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
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp), containerColor = app.pliko.ui.theme.Pliko.colors.card, modifier = Modifier.padding(horizontal = 6.dp)) {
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
