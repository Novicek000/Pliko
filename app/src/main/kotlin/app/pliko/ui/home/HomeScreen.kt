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
import androidx.compose.material3.IconButton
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
    Column(Modifier.fillMaxSize().background(Pliko.colors.background)) {
        Box(Modifier.weight(1f).statusBarsPadding()) {
            when (tab) {
                0 -> FilesTab()
                1 -> RecentTab()
                else -> TagsTab()
            }
        }
        NavigationBar(containerColor = Pliko.colors.background, tonalElevation = 0.dp) {
            TabItem(tab == 0, Icons.Filled.Folder, Icons.Outlined.Folder, stringResource(R.string.tab_files)) { navigator.homeTab = 0 }
            TabItem(tab == 1, Icons.Filled.Schedule, Icons.Outlined.Schedule, stringResource(R.string.tab_recent)) { navigator.homeTab = 1 }
            TabItem(tab == 2, Icons.Filled.Bookmark, Icons.Outlined.BookmarkBorder, stringResource(R.string.tab_tags)) { navigator.homeTab = 2 }
        }
    }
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
    Row(Modifier.fillMaxWidth().height(56.dp).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f))
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more), tint = Pliko.colors.text) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                extra.forEach { (label, action) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                }
                DropdownMenuItem(text = { Text(stringResource(R.string.settings)) }, onClick = { menu = false; navigator.push(Screen.Settings) })
            }
        }
    }
}
