package app.pliko.ui.category

import app.pliko.ui.components.GlassScaffold
import app.pliko.ui.tv.focusFirstOnTv
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material.icons.filled.Swipe
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.fs.FileEntry
import app.pliko.data.Category
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.browser.TopRow
import app.pliko.ui.components.EmptyState
import app.pliko.ui.components.FileIcon
import app.pliko.ui.theme.Pliko
import app.pliko.util.FileIntents
import app.pliko.util.Format

@Composable
fun CategoryScreen(screen: Screen.CategoryList) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    var files by remember { mutableStateOf<List<FileEntry>?>(null) }
    var reload by remember { mutableStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { reload++ }
    LaunchedEffect(screen.category, reload) { files = container.media.files(screen.category) }
    val title = stringResource(
        when (screen.category) {
            Category.PHOTOS -> R.string.cat_photos
            Category.VIDEOS -> R.string.cat_videos
            Category.AUDIO -> R.string.cat_audio
            Category.DOCUMENTS -> R.string.cat_documents
            Category.APK -> R.string.cat_apk
            Category.ARCHIVES -> R.string.cat_archives
        }
    )
    val grid = screen.category == Category.PHOTOS || screen.category == Category.VIDEOS
    GlassScaffold(top = {
        TopRow(Icons.AutoMirrored.Filled.ArrowBack, { navigator.pop() }, title, actions = {
            if (grid && !files.isNullOrEmpty()) {
                val videos = screen.category == Category.VIDEOS
                androidx.compose.material3.TextButton(onClick = { navigator.push(Screen.PhotoCleaner(videos)) }) {
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Swipe, null, tint = Pliko.colors.accent)
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 6.dp))
                    Text(stringResource(if (videos) R.string.cleaner_title_videos else R.string.cleaner_title), color = Pliko.colors.accent)
                }
            }
        })
    }) { insets ->
        val list = files
        when {
            list == null -> Column(Modifier.fillMaxSize().padding(insets), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(Modifier.padding(48.dp), color = Pliko.colors.accent)
            }
            list.isEmpty() -> EmptyState(stringResource(R.string.empty_folder), Modifier.padding(insets))
            grid -> LazyVerticalGrid(
                GridCells.Adaptive(110.dp),
                contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp + insets.calculateTopPadding(), bottom = 4.dp + insets.calculateBottomPadding()),
                modifier = Modifier.fillMaxSize().navigationBarsPadding().focusFirstOnTv(),
            ) {
                items(list, key = { it.path }) { e ->
                    Column(Modifier.padding(2.dp).aspectRatio(1f).clickable { FileIntents.openLocal(context, navigator, e) }.semantics { contentDescription = e.name }) {
                        FileIcon(e, 120.dp, Modifier.fillMaxSize())
                    }
                }
            }
            else -> LazyColumn(Modifier.fillMaxSize().navigationBarsPadding().focusFirstOnTv(), contentPadding = insets) {
                items(list, key = { it.path }) { e ->
                    Column(Modifier.fillMaxWidth().clickable { FileIntents.openLocal(context, navigator, e) }) {
                        Row(Modifier.padding(start = 24.dp, end = 16.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            FileIcon(e, 52.dp)
                            Spacer(Modifier.width(20.dp))
                            Column(Modifier.weight(1f)) {
                                Text(e.name, color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(Format.subtitle(context, e), color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        HorizontalDivider(Modifier.padding(start = 96.dp, end = 24.dp), color = Pliko.colors.divider)
                    }
                }
            }
        }
    }
}
