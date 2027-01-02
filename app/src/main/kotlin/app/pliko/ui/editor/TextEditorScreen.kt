package app.pliko.ui.editor

import app.pliko.ui.theme.screenBackground
import app.pliko.ui.components.PlikoMenu
import app.pliko.ui.tv.forRemote
import app.pliko.ui.tv.okOpensKeyboard
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import app.pliko.ui.components.PlikoIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.core.fs.FileSource
import app.pliko.core.text.MarkdownLite
import app.pliko.core.text.TextFiles
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.rememberRetained
import app.pliko.ui.theme.Pliko
import app.pliko.util.MainToast
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Files up to this size are editable; bigger ones open as a read-only preview. */
private const val EDIT_LIMIT = 1L * 1024 * 1024
/** At most this much of a file is loaded. */
private const val READ_LIMIT = 8L * 1024 * 1024

private sealed interface Loaded {
    data object Loading : Loaded
    data class Error(val message: String) : Loaded
    data class Ok(val decoded: TextFiles.Decoded, val truncated: Boolean, val big: Boolean) : Loaded
}

/** Everything the editor keeps while the screen is on the stack (survives rotation). */
private class EditorState {
    var loaded by mutableStateOf<Loaded>(Loaded.Loading)
    var value by mutableStateOf(TextFieldValue(""))
    var saved by mutableStateOf("")
    /** Files open in view mode; "Edytuj" switches to editing. */
    var editing by mutableStateOf(false)
    var preview by mutableStateOf(false)
    var wrap by mutableStateOf(true)
    var fontSize by mutableStateOf(15)
    val undo = ArrayDeque<TextFieldValue>()
}

private fun readText(source: FileSource, path: String): Loaded = try {
    val size = source.stat(path)?.size ?: 0L
    val bytes = source.openInput(path).use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (total < READ_LIMIT) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), READ_LIMIT - total).toInt())
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        out.toByteArray()
    }
    val truncated = size > bytes.size
    Loaded.Ok(TextFiles.decode(bytes), truncated, truncated || bytes.size > EDIT_LIMIT)
} catch (e: Exception) {
    Loaded.Error(e.message ?: e.javaClass.simpleName)
}

@Composable
fun TextEditorScreen(screen: Screen.TextEditor) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val source = remember(screen.sourceId) { container.sources.get(screen.sourceId) }
    val state = rememberRetained("editor") { EditorState() }
    var menu by remember { mutableStateOf(false) }
    var askSave by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    /** The text being saved, and what follows (null = nothing asked for since saving began). */
    var savingText by remember { mutableStateOf<String?>(null) }
    var afterSave by remember { mutableStateOf<(() -> Unit)?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(source, screen.path) {
        if (state.loaded !is Loaded.Loading) return@LaunchedEffect
        val result = if (source == null) Loaded.Error(context.getString(R.string.editor_unavailable))
        else withContext(Dispatchers.IO) { readText(source, screen.path) }
        if (result is Loaded.Ok) {
            state.value = TextFieldValue(result.decoded.text)
            state.saved = result.decoded.text
            state.preview = TextFiles.isMarkdown(screen.name)
            state.editing = false
        }
        state.loaded = result
    }

    val ok = state.loaded as? Loaded.Ok
    val readOnly = source == null || source.readOnly || ok == null || ok.big
    val dirty = ok != null && state.value.text != state.saved
    val mono = TextFiles.monospace(screen.name)

    fun save(then: () -> Unit = {}) {
        val loaded = ok ?: return
        if (source == null) return
        if (saving) {
            // Asked again meanwhile (a big archive takes a while): goes on when this one ends.
            afterSave = then
            return
        }
        saving = true
        val text = state.value.text
        savingText = text
        // On the main thread to the end: leave() must not run while the saved state changes, or Back gets lost.
        scope.launch(Dispatchers.Main.immediate) {
            val result = withContext(Dispatchers.IO) {
                // Saving into an archive writes the whole archive again, also when this screen is left meanwhile.
                container.sources.holdArchive(source.id)
                try {
                    runCatching {
                        val bytes = TextFiles.encode(text, loaded.decoded)
                        source.openOutput(screen.path).use { it.write(bytes) }
                    }
                } finally {
                    container.sources.releaseArchive(source.id)
                }
            }
            // Before savingText goes away: in between, leave() would see unsaved changes that nobody is saving.
            if (result.isSuccess) state.saved = text
            saving = false
            savingText = null
            val next = afterSave
            afterSave = null
            if (result.isSuccess) {
                if (source is app.pliko.core.archive.ArchiveFileSource) app.pliko.ui.browser.FileChanges.bump()
                MainToast.makeText(context, R.string.editor_saved, Toast.LENGTH_SHORT).show()
                // Changed since then: the new text is saved too.
                if (next != null && state.value.text != text) save(next) else (next ?: then)()
            } else {
                MainToast.makeText(context, context.getString(R.string.editor_save_failed, result.exceptionOrNull()?.message ?: ""), Toast.LENGTH_LONG).show()
            }
        }
    }

    fun leave() {
        // Read before state.saved, which is set first when saving ends.
        val beingSaved = savingText
        when {
            // Compared anew: "dirty" is as old as the last frame, and saving may have just ended.
            ok == null || state.value.text == state.saved -> navigator.pop()
            // Just being saved: nothing to ask about.
            beingSaved == state.value.text -> save { navigator.pop() }
            else -> askSave = true
        }
    }
    BackHandler(enabled = dirty || searchOpen) {
        if (searchOpen) searchOpen = false else leave()
    }

    fun findNext(forward: Boolean) {
        if (query.isEmpty()) return
        val text = state.value.text
        val sel = state.value.selection
        val idx = if (forward) {
            text.indexOf(query, sel.max, ignoreCase = true).takeIf { it >= 0 } ?: text.indexOf(query, 0, ignoreCase = true)
        } else {
            text.lastIndexOf(query, (sel.min - 1).coerceAtLeast(0), ignoreCase = true).takeIf { it >= 0 && it < sel.min }
                ?: text.lastIndexOf(query, ignoreCase = true)
        }
        if (idx < 0) {
            MainToast.makeText(context, R.string.editor_not_found, Toast.LENGTH_SHORT).show()
        } else {
            state.preview = false
            state.value = state.value.copy(selection = TextRange(idx, idx + query.length))
        }
    }

    Column(Modifier.fillMaxSize().screenBackground().statusBarsPadding()) {
        if (searchOpen) {
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                PlikoIconButton(onClick = { searchOpen = false }) { Icon(Icons.Default.Close, stringResource(R.string.close), tint = Pliko.colors.text) }
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.editor_find)) },
                    singleLine = true,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Pliko.colors.search, unfocusedContainerColor = Pliko.colors.search,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, cursorColor = Pliko.colors.accent,
                    ),
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default.forRemote(),
                    modifier = Modifier.weight(1f).okOpensKeyboard().testTag("editor_find"),
                )
                PlikoIconButton(onClick = { findNext(false) }) { Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.editor_prev), tint = Pliko.colors.text) }
                PlikoIconButton(onClick = { findNext(true) }) { Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.editor_next), tint = Pliko.colors.text) }
            }
        } else {
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                PlikoIconButton(onClick = { leave() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Pliko.colors.text) }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text((if (dirty) "• " else "") + screen.name, color = Pliko.colors.text, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    ok?.let {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                            val editingNow = !readOnly && state.editing && !state.preview
                            ModeChip(editingNow)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                it.decoded.charset.displayName() + " · " + (if (it.decoded.lineSeparator == "\r\n") "CRLF" else "LF") +
                                    if (readOnly) " · " + stringResource(R.string.editor_read_only) else "",
                                color = Pliko.colors.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (ok != null) {
                    if (state.undo.isNotEmpty() && !readOnly && state.editing && !state.preview) {
                        PlikoIconButton(onClick = { state.undo.removeLastOrNull()?.let { state.value = it } }) {
                            Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.editor_undo), tint = Pliko.colors.text)
                        }
                    }
                    PlikoIconButton(onClick = { searchOpen = true }) { Icon(Icons.Default.Search, stringResource(R.string.search), tint = Pliko.colors.text) }
                    if (dirty) {
                        PlikoIconButton(onClick = { save() }, enabled = !saving) { Icon(Icons.Default.Save, stringResource(R.string.save), tint = Pliko.colors.accent) }
                    } else if (!readOnly) {
                        val editingNow = state.editing && !state.preview
                        PlikoIconButton(onClick = { state.preview = false; state.editing = !editingNow }) {
                            Icon(if (editingNow) Icons.Default.Visibility else Icons.Default.Edit, stringResource(if (editingNow) R.string.editor_view else R.string.editor_edit), tint = Pliko.colors.text)
                        }
                    }
                }
                Box {
                    PlikoIconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more), tint = Pliko.colors.text) }
                    PlikoMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (TextFiles.isMarkdown(screen.name)) {
                            DropdownMenuItem(
                                text = { Text(stringResource(if (state.preview) R.string.editor_source else R.string.editor_preview)) },
                                onClick = { menu = false; state.preview = !state.preview },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(if (state.wrap) R.string.editor_no_wrap else R.string.editor_wrap)) },
                            onClick = { menu = false; state.wrap = !state.wrap },
                        )
                        DropdownMenuItem(text = { Text(stringResource(R.string.editor_font_bigger)) }, onClick = { state.fontSize = (state.fontSize + 2).coerceAtMost(30) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.editor_font_smaller)) }, onClick = { state.fontSize = (state.fontSize - 2).coerceAtLeast(9) })
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.act_open_with)) },
                            onClick = {
                                menu = false
                                if (screen.sourceId == "local") app.pliko.util.FileIntents.openFile(context, java.io.File(screen.path), screen.name, chooser = true)
                            },
                            enabled = screen.sourceId == "local",
                        )
                    }
                }
            }
        }

        val textStyle = TextStyle(
            color = Pliko.colors.text,
            fontSize = state.fontSize.sp,
            lineHeight = (state.fontSize * 1.5f).sp,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
        )
        val editingNow = ok != null && !readOnly && state.editing && !state.preview
        val frame by androidx.compose.animation.animateColorAsState(
            if (editingNow) Pliko.colors.accent else Pliko.colors.divider, label = "frame",
        )
        Box(
            Modifier.weight(1f).fillMaxWidth().imePadding().navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 10.dp),
        ) {
            // The text sits on a rounded "sheet" with its own surface colour, so it no longer melts into the background.
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)).background(Pliko.colors.card)
                    .border(if (editingNow) 2.dp else 1.dp, frame, RoundedCornerShape(20.dp)),
            ) {
                when (val l = state.loaded) {
                    Loaded.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Pliko.colors.accent)
                    is Loaded.Error -> Text(
                        stringResource(R.string.editor_open_failed, l.message),
                        color = Pliko.colors.textSecondary, modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    )
                    is Loaded.Ok -> Column(Modifier.fillMaxSize()) {
                        if (l.big) {
                            Text(
                                stringResource(if (l.truncated) R.string.editor_truncated else R.string.editor_too_big),
                                color = Pliko.colors.textSecondary, fontSize = 13.sp,
                                modifier = Modifier.fillMaxWidth().background(Pliko.colors.accent.copy(alpha = 0.08f)).padding(horizontal = 20.dp, vertical = 8.dp),
                            )
                        }
                        when {
                            state.preview -> MarkdownView(state.value.text, Modifier.fillMaxSize())
                            l.big -> LargeTextView(state.value.text, textStyle, state.wrap)
                            else -> {
                                val horizontal = rememberScrollState()
                                val vertical = rememberScrollState()
                                var layout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
                                val lineStarts = remember(state.value.text) {
                                    val t = state.value.text
                                    buildList { add(0); t.forEachIndexed { i, c -> if (c == '\n') add(i + 1) } }
                                }
                                val numbers = lineStarts.size <= MAX_NUMBERED_LINES
                                val gutterColor = Pliko.colors.accent.copy(alpha = 0.05f)
                                val numberColor = Pliko.colors.textSecondary.copy(alpha = 0.55f)
                                val digits = lineStarts.size.toString().length
                                val gutterDp = (digits * state.fontSize * 0.62f + 22f).dp
                                var viewport by remember { mutableStateOf(0) }
                                // Line numbers are drawn behind the text field from its own layout (no extra
                                // composables or fixed-height boxes, so very long files stay fast and safe).
                                Box(Modifier.fillMaxSize().onSizeChanged { viewport = it.height }.verticalScroll(vertical)) {
                                    Box(Modifier.let { if (state.wrap) it.fillMaxWidth() else it.horizontalScroll(horizontal) }) {
                                        BasicTextField(
                                            value = state.value,
                                            onValueChange = { v ->
                                                if (v.text != state.value.text) {
                                                    state.undo.addLast(state.value)
                                                    if (state.undo.size > 200) state.undo.removeFirst()
                                                }
                                                state.value = v
                                            },
                                            readOnly = !editingNow,
                                            textStyle = textStyle,
                                            cursorBrush = SolidColor(Pliko.colors.accent),
                                            onTextLayout = { layout = it },
                                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false).forRemote(),
                                            modifier = (if (state.wrap) Modifier.fillMaxWidth() else Modifier.widthIn(min = 400.dp)).okOpensKeyboard()
                                                .drawBehind {
                                                    if (!numbers) return@drawBehind
                                                    val gutter = gutterDp.toPx()
                                                    drawRect(gutterColor, size = androidx.compose.ui.geometry.Size(gutter, size.height))
                                                    val l = layout ?: return@drawBehind
                                                    val padTop = 14.dp.toPx()
                                                    val from = vertical.value - 200
                                                    val to = vertical.value + viewport + 200
                                                    val paint = android.graphics.Paint().apply {
                                                        isAntiAlias = true
                                                        color = numberColor.toArgb()
                                                        textSize = (state.fontSize * 0.82f).sp.toPx()
                                                        typeface = android.graphics.Typeface.MONOSPACE
                                                        textAlign = android.graphics.Paint.Align.RIGHT
                                                    }
                                                    val length = l.layoutInput.text.length
                                                    val canvas = drawContext.canvas.nativeCanvas
                                                    for (i in lineStarts.indices) {
                                                        val line = l.getLineForOffset(lineStarts[i].coerceAtMost(length))
                                                        val top = l.getLineTop(line) + padTop
                                                        if (top > to) break
                                                        if (top < from) continue
                                                        canvas.drawText((i + 1).toString(), gutter - 8.dp.toPx(), l.getLineBaseline(line) + padTop, paint)
                                                    }
                                                }
                                                .padding(start = if (numbers) gutterDp + 10.dp else 18.dp, end = 16.dp, top = 14.dp, bottom = 80.dp)
                                                .testTag("editor_text"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                // View mode first: a clear button switches to editing.
                androidx.compose.animation.AnimatedVisibility(
                    visible = ok != null && !readOnly && !editingNow && !dirty,
                    enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(initialScale = 0.8f),
                    exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(targetScale = 0.8f),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                ) {
                    androidx.compose.material3.ExtendedFloatingActionButton(
                        onClick = { state.preview = false; state.editing = true },
                        containerColor = Pliko.colors.accent,
                        contentColor = Pliko.colors.onAccent,
                        icon = { Icon(Icons.Default.Edit, null) },
                        text = { Text(stringResource(R.string.editor_edit)) },
                        modifier = Modifier.testTag("editor_edit_fab"),
                    )
                }
            }
        }
    }

    if (askSave) {
        app.pliko.ui.components.PlikoDialog(
            onDismissRequest = { askSave = false },
            title = { Text(stringResource(R.string.editor_unsaved_title)) },
            text = { Text(stringResource(R.string.editor_unsaved_text)) },
            confirmButton = {
                app.pliko.ui.components.DialogButton(primary = true, onClick = { askSave = false; save { navigator.pop() } }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                app.pliko.ui.components.DialogButton(onClick = { askSave = false; state.value = TextFieldValue(state.saved); navigator.pop() }) {
                    Text(stringResource(R.string.editor_discard))
                }
                app.pliko.ui.components.DialogButton(onClick = { askSave = false }) { Text(stringResource(R.string.cancel)) }
            },
            stacked = true,
        )
    }
}

private const val MAX_NUMBERED_LINES = 50_000

/** "Podgląd" / "Edycja" pill in the title bar, so the current mode is always visible. */
@Composable
private fun ModeChip(editing: Boolean) {
    val colors = Pliko.colors
    Row(
        Modifier.clip(CircleShape).background(if (editing) colors.accent else colors.accent.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (editing) Icons.Default.Edit else Icons.Default.Visibility, null,
            tint = if (editing) colors.onAccent else colors.accent, modifier = Modifier.size(12.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            stringResource(if (editing) R.string.editor_mode_edit else R.string.editor_mode_view),
            color = if (editing) colors.onAccent else colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1,
        )
    }
}

/** Read-only view for big files: one lazy row per line, so it stays fast. */
@Composable
private fun LargeTextView(text: String, style: TextStyle, wrap: Boolean) {
    val lines = remember(text) { text.split('\n') }
    val horizontal = rememberScrollState()
    SelectionContainer {
        LazyColumn(
            Modifier.fillMaxSize().let { if (wrap) it else it.horizontalScroll(horizontal) }
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            itemsIndexed(lines) { i, line ->
                Row {
                    Text(
                        (i + 1).toString(), style = style.copy(color = Pliko.colors.textSecondary.copy(alpha = 0.6f), fontFamily = FontFamily.Monospace),
                        modifier = Modifier.widthIn(min = 44.dp).padding(end = 10.dp),
                    )
                    Text(line, style = style, softWrap = wrap)
                }
            }
        }
    }
}

/** Simple Markdown rendering: headings, lists, quotes, code blocks, **bold**, *italic*, `code`. */
@Composable
private fun MarkdownView(markdown: String, modifier: Modifier) {
    val colors = Pliko.colors
    val blocks = remember(markdown) { MarkdownLite.parse(markdown) }
    SelectionContainer(modifier) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
            for (b in blocks) {
                when (b) {
                    is MarkdownLite.Block.Heading -> Text(
                        inline(b.text, colors.accent), color = colors.text, fontWeight = FontWeight.SemiBold,
                        fontSize = when (b.level) { 1 -> 26.sp; 2 -> 22.sp; 3 -> 19.sp; else -> 17.sp },
                        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
                    )
                    is MarkdownLite.Block.Paragraph -> Text(inline(b.text, colors.accent), color = colors.text, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(vertical = 4.dp))
                    is MarkdownLite.Block.Item -> Row(Modifier.padding(start = (b.indent * 16).dp, top = 2.dp, bottom = 2.dp)) {
                        Text(b.marker, color = colors.accent, fontSize = 15.sp, modifier = Modifier.widthIn(min = 22.dp))
                        Text(inline(b.text, colors.accent), color = colors.text, fontSize = 15.sp, lineHeight = 22.sp)
                    }
                    is MarkdownLite.Block.Quote -> Text(
                        inline(b.text, colors.accent), color = colors.textSecondary, fontStyle = FontStyle.Italic, fontSize = 15.sp,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).background(colors.card, RoundedCornerShape(8.dp)).padding(12.dp),
                    )
                    is MarkdownLite.Block.Code -> Text(
                        b.text, color = colors.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).background(colors.card, RoundedCornerShape(8.dp))
                            .horizontalScroll(rememberScrollState()).padding(12.dp),
                    )
                    MarkdownLite.Block.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(1.dp).background(colors.divider))
                }
            }
        }
    }
}

private fun inline(text: String, accent: Color) = buildAnnotatedString {
    for (span in MarkdownLite.inline(text)) {
        when (span.style) {
            MarkdownLite.Style.BOLD -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(span.text) }
            MarkdownLite.Style.ITALIC -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(span.text) }
            MarkdownLite.Style.CODE -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = accent.copy(alpha = 0.12f))) { append(span.text) }
            MarkdownLite.Style.LINK -> withStyle(SpanStyle(color = accent)) { append(span.text) }
            MarkdownLite.Style.PLAIN -> append(span.text)
        }
    }
}
