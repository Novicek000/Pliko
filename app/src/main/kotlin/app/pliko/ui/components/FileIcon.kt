package app.pliko.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.TextSnippet
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.FileKind
import app.pliko.core.fs.FileTypes
import app.pliko.ui.theme.CategoryColors
import app.pliko.ui.theme.Pliko
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import java.io.File
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import app.pliko.core.fs.DocumentKind

/**
 * Greyed-out version of a colour for hidden files and folders: mostly grey, with a hint of the
 * original hue so a blue or orange accent still shows through.
 */
fun Color.muted(): Color {
    val grey = 0.299f * red + 0.587f * green + 0.114f * blue
    val g = Color(grey, grey, grey, alpha)
    return lerp(this, g, 0.6f).let { lerp(it, Color(0xFF9AA0A6), 0.15f) }
}

@Composable
fun FileIcon(entry: FileEntry, size: Dp = 48.dp, modifier: Modifier = Modifier, thumbCorner: Dp = size * 0.18f) {
    val kind = FileTypes.kindOf(entry)
    when (kind) {
        FileKind.FOLDER -> {
            val badge: (@Composable () -> Unit)? = when (entry.name.lowercase()) {
                "download", "downloads" -> { { SmallBadge(Icons.Default.Download, CategoryColors.downloads, size) } }
                "documents" -> { { SmallBadge(Icons.Default.Description, CategoryColors.documents, size) } }
                else -> null
            }
            FolderGlyph(if (entry.isHidden) Pliko.colors.accent.muted() else Pliko.colors.accent, modifier.size(size), badge)
        }
        FileKind.IMAGE, FileKind.VIDEO -> {
            val context = LocalContext.current
            // Big gallery tiles need sharper thumbnails than the 256 px used for list icons.
            val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(context).data(File(entry.path)).size(if (px > 256) ((px + 127) / 128) * 128 else 256).crossfade(true).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = modifier.size(size).clip(RoundedCornerShape(thumbCorner))
                    .then(if (entry.isHidden) Modifier.graphicsLayer { alpha = 0.5f } else Modifier),
                loading = { KindTile(kind, size, muted = entry.isHidden) },
                error = { KindTile(kind, size, muted = entry.isHidden) },
            )
        }
        FileKind.APK -> ApkIcon(entry, size, modifier)
        else -> KindTile(kind, size, modifier, muted = entry.isHidden, extension = entry.extension)
    }
}

/** Icons read from APK files, keyed by path and modification time. */
private val apkIcons = android.util.LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(64)
private val noApkIcon = java.util.Collections.synchronizedSet(HashSet<String>())

/** An APK shows the icon of the app inside it (like the system installer); the generic tile until it loads. */
@Composable
private fun ApkIcon(entry: FileEntry, size: Dp, modifier: Modifier) {
    val context = LocalContext.current
    val key = entry.path + "@" + entry.lastModified
    val icon by androidx.compose.runtime.produceState(apkIcons.get(key), key) {
        if (value != null || key in noApkIcon) return@produceState
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val file = File(entry.path)
                if (!file.canRead()) return@runCatching null
                val pm = context.packageManager
                val info = pm.getPackageArchiveInfo(entry.path, 0) ?: return@runCatching null
                val app = info.applicationInfo ?: return@runCatching null
                app.sourceDir = entry.path
                app.publicSourceDir = entry.path
                val drawable = app.loadIcon(pm)
                val px = 144
                val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bmp)
                drawable.setBounds(0, 0, px, px)
                drawable.draw(canvas)
                bmp.asImageBitmap()
            }.getOrNull()
        }?.also { apkIcons.put(key, it) } ?: run { noApkIcon += key; null }
    }
    val bmp = icon
    if (bmp == null) {
        KindTile(FileKind.APK, size, modifier, muted = entry.isHidden)
    } else {
        androidx.compose.foundation.Image(
            bmp, null,
            modifier = modifier.size(size).then(if (entry.isHidden) Modifier.graphicsLayer { alpha = 0.5f } else Modifier)
                .testTag("apk_icon"),
        )
    }
}

@Composable
private fun SmallBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, parent: Dp) {
    Box(
        Modifier.size(parent * 0.38f).clip(RoundedCornerShape(4.dp)).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(parent * 0.28f))
    }
}

@Composable
fun KindTile(kind: FileKind, size: Dp, modifier: Modifier = Modifier, muted: Boolean = false, extension: String = "") {
    val document = if (kind == FileKind.DOCUMENT) FileTypes.documentKind(extension) else null
    if (document != null) {
        DocumentTile(document, extension.lowercase(), size, modifier, muted)
        return
    }
    val (icon, color) = when (kind) {
        FileKind.IMAGE -> Icons.Default.Image to CategoryColors.photos
        FileKind.VIDEO -> Icons.Default.Movie to CategoryColors.videos
        FileKind.AUDIO -> Icons.Default.MusicNote to CategoryColors.audio
        FileKind.DOCUMENT -> Icons.Default.Description to CategoryColors.documents
        FileKind.APK -> Icons.Default.Android to CategoryColors.apk
        FileKind.ARCHIVE -> Icons.Default.FolderZip to CategoryColors.archives
        FileKind.TEXT -> Icons.AutoMirrored.Filled.TextSnippet to Color(0xFF6B7C93)
        else -> Icons.AutoMirrored.Filled.InsertDriveFile to Color(0xFF8E8E93)
    }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        IconTile(icon, if (muted) color.muted() else color, size = size * 0.8f, iconSize = size * 0.46f)
    }
}

/** What a document's tile says: one letter for the Office formats, the short format name for the others. */
internal fun documentLabel(extension: String): String = when (extension) {
    "doc", "docx", "docm", "dot", "dotx" -> "W"
    "xls", "xlsx", "xlsm", "xlsb", "xltx" -> "X"
    "ppt", "pptx", "pptm", "pps", "ppsx" -> "P"
    "numbers" -> "NUM"
    else -> extension.take(5).uppercase()
}

/** A document: the colour tells the sort (red PDF, blue text, green sheet, orange slides, purple book), the label the format. */
@Composable
private fun DocumentTile(document: DocumentKind, extension: String, size: Dp, modifier: Modifier, muted: Boolean) {
    val (icon, color) = when (document) {
        DocumentKind.PDF -> Icons.Default.Description to Color(0xFFE0312F)
        DocumentKind.TEXT -> Icons.AutoMirrored.Filled.Article to Color(0xFF2460C8)
        DocumentKind.SHEET -> Icons.Default.TableChart to Color(0xFF17864A)
        DocumentKind.SLIDES -> Icons.Default.Slideshow to Color(0xFFD9541E)
        DocumentKind.BOOK -> Icons.AutoMirrored.Filled.MenuBook to Color(0xFF8242B8)
    }
    val label = documentLabel(extension)
    val tile = size * 0.8f
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            // The name next to the icon already says it all to a screen reader.
            Modifier.size(tile).clip(RoundedCornerShape(tile * 0.28f)).background(if (muted) color.muted() else color)
                .clearAndSetSemantics { testTag = "document_$label" },
            contentAlignment = Alignment.Center,
        ) {
            if (label.length == 1) TileLabel(label, tile * 0.68f)
            else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(tile * 0.44f))
                TileLabel(label, tile * if (label.length <= 3) 0.34f else 0.27f, Modifier.height(tile * 0.34f))
            }
        }
    }
}

/** White text as tall as the tile needs it, whatever font size is set in the phone. */
@Composable
private fun TileLabel(text: String, textSize: Dp, modifier: Modifier = Modifier) {
    val sp = with(LocalDensity.current) { textSize.toSp() }
    Box(modifier, contentAlignment = Alignment.Center) {
        BasicText(text, style = TextStyle(color = Color.White, fontSize = sp, lineHeight = sp, fontWeight = FontWeight.Bold), maxLines = 1, softWrap = false)
    }
}
