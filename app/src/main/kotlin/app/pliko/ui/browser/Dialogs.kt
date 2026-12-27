package app.pliko.ui.browser

import app.pliko.ui.theme.glassOr
import app.pliko.ui.tv.plikoClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Icon
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.SkipNext
import app.pliko.R
import app.pliko.core.fs.ConflictChoice
import app.pliko.core.fs.FileEntry
import app.pliko.data.Tag
import app.pliko.ui.tags.tagDisplayName
import app.pliko.ui.theme.Pliko
import app.pliko.util.Format

@Composable
fun NameDialog(
    title: String,
    label: String,
    initial: String,
    isDirectory: Boolean,
    validate: (String) -> Int?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val selectEnd = if (isDirectory || !initial.contains('.') || initial.startsWith(".") && initial.count { it == '.' } == 1) initial.length else initial.lastIndexOf('.')
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, selectEnd))) }
    val error = if (value.text == initial && initial.isNotEmpty()) null else validate(value.text)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { requestFocusSafely(focus) }
    val canConfirm = error == null && value.text.isNotBlank() && value.text != initial
    app.pliko.ui.components.PlikoDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            app.pliko.ui.components.PlikoTextField(
                value = value,
                onChange = { value = it },
                label = label,
                isError = error != null && value.text.isNotEmpty(),
                supporting = if (error != null && value.text.isNotEmpty()) stringResource(error) else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (canConfirm) onConfirm(value.text) }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = { app.pliko.ui.components.DialogButton(primary = true, onClick = { onConfirm(value.text) }, enabled = canConfirm) { Text(stringResource(R.string.save)) } },
        dismissButton = { app.pliko.ui.components.DialogButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun DeleteDialog(items: List<FileEntry>, onConfirm: () -> Unit, onDismiss: () -> Unit, toTrash: Boolean = false) {
    app.pliko.ui.components.PlikoDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (items.size == 1) stringResource(R.string.delete_title_one, items.first().name)
                else stringResource(R.string.delete_title_many, items.size)
            )
        },
        text = { Text(if (toTrash) stringResource(R.string.delete_message_trash, app.pliko.util.Format.afterDays(androidx.compose.ui.platform.LocalContext.current, (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.pliko.PlikoApplication).container.settings.current.trashDays)) else stringResource(R.string.delete_message)) },
        confirmButton = {
            app.pliko.ui.components.DialogButton(primary = true, danger = true, onClick = onConfirm) { Text(stringResource(R.string.delete)) }
        },
        dismissButton = { app.pliko.ui.components.DialogButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun ConflictDialog(request: ConflictRequest) {
    var all by remember(request) { mutableStateOf(false) }
    var renaming by remember(request) { mutableStateOf(false) }
    val colors = Pliko.colors
    fun answer(choice: ConflictChoice, name: String? = null) { request.answer.complete(ConflictReply(choice, all, name)) }
    app.pliko.ui.components.PlikoDialog(
        onDismissRequest = { answer(ConflictChoice.SKIP) },
        title = { Text(stringResource(R.string.conflict_title, request.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("conflict_dialog")) {
                if (request.targetFolder != null) {
                    Text(stringResource(R.string.conflict_in_folder, request.targetFolder), color = colors.textSecondary, fontSize = 15.sp)
                    Spacer(Modifier.height(2.dp))
                }
                ChoiceRow(Icons.Default.SwapHoriz, stringResource(R.string.conflict_replace), Modifier.testTag("conflict_replace")) { answer(ConflictChoice.REPLACE) }
                val suggested = request.suggested
                if (suggested != null) {
                    // "Zmień nazwę": a free name is ready ("zdjęcie (1).jpg") and can be edited before saving.
                    ChoiceRow(Icons.Default.DriveFileRenameOutline, stringResource(R.string.act_rename), Modifier.testTag("conflict_rename"), highlighted = renaming) {
                        if (all) answer(ConflictChoice.KEEP_BOTH) else renaming = !renaming
                    }
                    androidx.compose.animation.AnimatedVisibility(renaming && !all) {
                        val selectEnd = if (request.isDirectory || !suggested.contains('.')) suggested.length else suggested.lastIndexOf('.')
                        var value by remember(request) { mutableStateOf(TextFieldValue(suggested, TextRange(0, selectEnd))) }
                        val ok = value.text.isNotBlank() && '/' !in value.text && value.text.trim() != request.name
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { requestFocusSafely(focus) }
                        Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                            app.pliko.ui.components.PlikoTextField(
                                value = value,
                                onChange = { value = it },
                                label = stringResource(if (request.isDirectory) R.string.folder_name else R.string.file_name),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { if (ok) answer(ConflictChoice.KEEP_BOTH, value.text.trim()) }),
                                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("conflict_name"),
                            )
                            Spacer(Modifier.height(8.dp))
                            // Same accent tile as "Kopiuj" in the move/copy question.
                            Row(
                                Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                                    .graphicsLayer { alpha = if (ok) 1f else 0.38f }
                                    .background(colors.accent)
                                    .clickable(enabled = ok) { answer(ConflictChoice.KEEP_BOTH, value.text.trim()) }
                                    .padding(horizontal = 16.dp, vertical = 14.dp)
                                    .testTag("conflict_rename_ok"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(Icons.Default.Check, null, tint = colors.onAccent, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(stringResource(R.string.act_rename), color = colors.onAccent, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                            }
                        }
                    }
                } else {
                    ChoiceRow(Icons.Default.ContentCopy, stringResource(R.string.conflict_keep_both), Modifier.testTag("conflict_keep_both")) { answer(ConflictChoice.KEEP_BOTH) }
                }
                ChoiceRow(Icons.Default.SkipNext, stringResource(R.string.conflict_skip), Modifier.testTag("conflict_skip")) { answer(ConflictChoice.SKIP) }
                Spacer(Modifier.height(4.dp))
                app.pliko.ui.components.CheckRow(stringResource(R.string.conflict_apply_all), all, { all = it })
            }
        },
        confirmButton = { app.pliko.ui.components.DialogButton(onClick = { answer(ConflictChoice.SKIP) }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ChoiceRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = Pliko.colors
    Row(
        modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .background(if (highlighted) colors.accent.copy(alpha = 0.16f) else colors.search)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = colors.accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(text, color = colors.text, fontSize = 16.sp)
    }
}

/**
 * Progress of a copy/move/pack/unpack: Pliko card with the comet bar from the update screen.
 * "W tle" hides the dialog so the user can keep working; a small bar (and the notification) shows the progress.
 */
@Composable
fun OperationDialog(op: OperationUi, onCancel: () -> Unit, onBackground: () -> Unit = { app.pliko.transfer.Transfers.sendToBackground() }) {
    val colors = Pliko.colors
    androidx.compose.ui.window.Dialog(onDismissRequest = {}, properties = androidx.compose.ui.window.DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Column(
            Modifier.fillMaxWidth().glassOr(colors.card, 28.dp)
                .padding(horizontal = 22.dp, vertical = 20.dp).testTag("operation_dialog"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(44.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).background(colors.accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(operationIcon(op.title), null, tint = colors.accent, modifier = Modifier.size(24.dp)) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(op.title), color = colors.text, fontSize = 18.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    Text(op.currentName.ifEmpty { " " }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, color = colors.textSecondary, fontSize = 14.sp)
                }
                if (op.fraction != null) {
                    val pct = (op.fraction * 100).toInt().coerceIn(0, 100)
                    Text("$pct%", color = colors.accent, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(18.dp))
            app.pliko.ui.update.PlikoProgress(op.fraction, Modifier.fillMaxWidth().height(14.dp))
            if (op.title == R.string.extracting) {
                // Both lines keep their place from the start, so the card does not grow while unpacking.
                ExtractedText(op.bytes, Modifier.padding(top = 8.dp))
                Box(Modifier.padding(top = 2.dp)) {
                    Text(" ", fontSize = 13.sp)
                    RemainingText(op.remainingMs)
                }
                Spacer(Modifier.height(10.dp))
            } else {
                RemainingText(op.remainingMs, Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(if (op.remainingMs != null) 10.dp else 18.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.Button(
                    onClick = onCancel,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = colors.search, contentColor = colors.text),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) { Text(stringResource(R.string.cancel)) }
                androidx.compose.material3.Button(
                    onClick = onBackground,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                    modifier = Modifier.weight(1f).height(48.dp).testTag("operation_background"),
                ) { Text(stringResource(R.string.op_background)) }
            }
        }
    }
}

/** "Wypakowano 8,52 GB z 11,99 GB"; an empty line until the first bytes are out. */
@Composable
fun ExtractedText(bytes: ByteCount?, modifier: Modifier = Modifier) {
    Text(
        bytes?.let { app.pliko.util.Format.extracted(LocalContext.current, it.done, it.total) } ?: " ",
        color = Pliko.colors.text, fontSize = 14.sp,
        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
        modifier = modifier.testTag("extracted_bytes"),
    )
}

/** "Zostało 2 min 10 s" under a progress bar; nothing until the time is known. */
@Composable
fun RemainingText(remainingMs: Long?, modifier: Modifier = Modifier) {
    val text = app.pliko.util.Format.remaining(LocalContext.current, remainingMs) ?: return
    Text(
        text, color = Pliko.colors.textSecondary, fontSize = 13.sp,
        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
        modifier = modifier.testTag("remaining_time"),
    )
}

private fun operationIcon(@androidx.annotation.StringRes title: Int) = when (title) {
    R.string.extracting -> androidx.compose.material.icons.Icons.Default.Unarchive
    R.string.compressing, R.string.saving_archive -> androidx.compose.material.icons.Icons.Default.Archive
    R.string.testing_archive -> androidx.compose.material.icons.Icons.Default.Verified
    R.string.converting -> androidx.compose.material.icons.Icons.Default.Autorenew
    R.string.changing_permissions -> androidx.compose.material.icons.Icons.Default.Lock
    R.string.deleting -> androidx.compose.material.icons.Icons.Default.Delete
    R.string.downloading -> androidx.compose.material.icons.Icons.Default.Download
    R.string.moving -> androidx.compose.material.icons.Icons.AutoMirrored.Filled.DriveFileMove
    else -> androidx.compose.material.icons.Icons.Default.ContentCopy
}

@Composable
fun DetailsDialog(entry: FileEntry, onDismiss: () -> Unit) {
    val context = LocalContext.current
    app.pliko.ui.components.PlikoDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.act_details)) },
        text = {
            Column {
                Detail(stringResource(R.string.details_name), entry.name)
                Detail(stringResource(R.string.details_location), entry.parentPath ?: "/")
                if (entry.isDirectory) {
                    if (entry.childCount >= 0) Detail(stringResource(R.string.details_items), Format.items(context, entry.childCount))
                } else {
                    Detail(stringResource(R.string.details_size), if (entry.size < 0) Format.size(entry.size) else "${Format.size(entry.size)} (${"%,d".format(entry.size)} B)")
                }
                Detail(stringResource(R.string.details_date), Format.dateTime(entry.lastModified))
            }
        },
        confirmButton = { app.pliko.ui.components.DialogButton(primary = true, onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

@Composable
private fun Detail(label: String, value: String) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(label, color = Pliko.colors.textSecondary)
        Text(value)
    }
}

@Composable
fun TagPickerDialog(tags: List<Tag>, onPick: (Tag) -> Unit, onCreate: () -> Unit, onDismiss: () -> Unit) {
    app.pliko.ui.components.PlikoDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_to_tag)) },
        text = {
            Column {
                tags.forEach { t ->
                    Text(
                        tagDisplayName(t),
                        modifier = Modifier.fillMaxWidth().clickable { onPick(t) }.padding(vertical = 14.dp),
                    )
                }
                Text(
                    "+ " + stringResource(R.string.new_tag),
                    color = Pliko.colors.accent,
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onCreate).padding(vertical = 14.dp),
                )
            }
        },
        confirmButton = { app.pliko.ui.components.DialogButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Dialog content is attached a frame or two after composition, so a plain
 * requestFocus() in LaunchedEffect can throw. Retry for a short while instead.
 */
suspend fun requestFocusSafely(focus: FocusRequester) {
    repeat(20) {
        if (runCatching { focus.requestFocus() }.isSuccess) return
        kotlinx.coroutines.delay(25)
    }
}

/** Small floating cards of the operations sent to the background, one above the other, over every screen. */
@Composable
fun BackgroundOperationBar(modifier: Modifier = Modifier) {
    val bars by app.pliko.transfer.Transfers.bars.collectAsState()
    // A card that is on its way out stays in the list until it has slid away.
    val shown = remember { androidx.compose.runtime.mutableStateListOf<Long>() }
    LaunchedEffect(bars.map { it.id }) {
        bars.forEach { if (it.id !in shown) shown += it.id }
        if (shown.size > bars.size) {
            kotlinx.coroutines.delay(1_000)
            shown.retainAll(bars.map { it.id })
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (id in shown) androidx.compose.runtime.key(id) { OperationBar(id, bars.firstOrNull { it.id == id }) }
    }
}

/**
 * One operation in the background: comet bar, name; a tap brings the full dialog back (cancel lives
 * there), a swipe to the left hides it.
 */
@Composable
private fun OperationBar(id: Long, s: app.pliko.transfer.TransferState?) {
    val visible = remember { androidx.compose.animation.core.MutableTransitionState(false) }
    visible.targetState = s != null
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val swipe = remember { androidx.compose.animation.core.Animatable(0f) }
    val tv = app.pliko.ui.tv.LocalTv.current
    LaunchedEffect(s != null) { if (s != null) swipe.snapTo(0f) }
    androidx.compose.animation.AnimatedVisibility(
        visibleState = visible,
        enter = androidx.compose.animation.slideInVertically { it } + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut(),
    ) {
        val colors = Pliko.colors
        val shown = remember { mutableStateOf(s) }
        if (s != null) shown.value = s
        val st = shown.value ?: return@AnimatedVisibility
        Column(
            Modifier.padding(horizontal = 16.dp).widthIn(max = 520.dp).fillMaxWidth()
                .shadow(10.dp, androidx.compose.foundation.shape.RoundedCornerShape(22.dp))
                .glassOr(colors.card, 22.dp)
                .offset { androidx.compose.ui.unit.IntOffset(swipe.value.roundToInt(), 0) }
                .graphicsLayer { alpha = (1f - kotlin.math.abs(swipe.value) / (size.width.coerceAtLeast(1f) * 0.9f)).coerceIn(0f, 1f) }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val w = size.width.toFloat()
                            scope.launch {
                                if (swipe.value < -w * 0.3f) {
                                    // Swiped left: out of the way, the notification keeps the progress.
                                    swipe.animateTo(-w * 1.2f, androidx.compose.animation.core.tween(180))
                                    app.pliko.transfer.Transfers.hide(id)
                                } else {
                                    swipe.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.6f))
                                }
                            }
                        },
                        onDragCancel = { scope.launch { swipe.animateTo(0f) } },
                    ) { change, dx ->
                        change.consume()
                        // Mostly to the left; a little rubber band to the right.
                        scope.launch { swipe.snapTo((swipe.value + dx).coerceAtMost(48f)) }
                    }
                }
                .plikoClickable(
                    onClick = { app.pliko.transfer.Transfers.bringToFront(id) },
                    // Remote (no swipe): hold OK to put the bar away.
                    onLongClick = if (tv) ({ app.pliko.transfer.Transfers.hide(id) }) else null,
                )
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)
                .testTag("background_operation"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(st.title, color = colors.text, fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, maxLines = 1)
                    Text(st.currentName, color = colors.textSecondary, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    st.bytes?.let {
                        Text(
                            app.pliko.util.Format.extracted(LocalContext.current, it.done, it.total), color = colors.textSecondary, fontSize = 13.sp,
                            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"), modifier = Modifier.testTag("background_bytes"),
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    st.fraction?.let { Text("${(it * 100).toInt().coerceIn(0, 100)}%", color = colors.accent, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) }
                    st.remainingMs?.let { Text(app.pliko.util.Format.duration(LocalContext.current, it), color = colors.textSecondary, fontSize = 12.sp, modifier = Modifier.testTag("background_remaining")) }
                }
            }
            app.pliko.ui.update.PlikoProgress(st.fraction, Modifier.padding(top = 6.dp).fillMaxWidth().height(12.dp))
        }
    }
}

/** After dropping dragged files: move them or copy them? */
@Composable
fun DropChoiceDialog(drop: FileDrag.Drop, onDismiss: () -> Unit, canMove: Boolean = true, onChoose: (move: Boolean) -> Unit) {
    val context = LocalContext.current
    val colors = Pliko.colors
    val target = app.pliko.core.fs.PathUtils.name(drop.dir).ifEmpty { drop.dir }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().glassOr(colors.card, 28.dp)
                .padding(horizontal = 22.dp, vertical = 20.dp).testTag("drop_choice"),
        ) {
            Text(stringResource(R.string.drop_title), color = colors.text, fontSize = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.drop_message, Format.items(context, drop.items.size), target),
                color = colors.textSecondary, fontSize = 15.sp,
            )
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // From a read-only archive (RAR, ISO) files can only be copied out: "Przenieś" stays visible but off.
                DropChoice(androidx.compose.material.icons.Icons.AutoMirrored.Filled.DriveFileMove, stringResource(R.string.act_move), canMove, Modifier.weight(1f).testTag("drop_move"), enabled = canMove) { onChoose(true) }
                DropChoice(androidx.compose.material.icons.Icons.Default.ContentCopy, stringResource(R.string.act_copy), !canMove, Modifier.weight(1f).testTag("drop_copy")) { onChoose(false) }
            }
            Spacer(Modifier.height(10.dp))
            app.pliko.ui.components.DialogButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@Composable
private fun DropChoice(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, primary: Boolean, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = Pliko.colors
    Column(
        modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp))
            .graphicsLayer { alpha = if (enabled) 1f else 0.38f }
            .background(if (primary) colors.accent else colors.search)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = if (primary) colors.onAccent else colors.accent, modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, color = if (primary) colors.onAccent else colors.text, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
    }
}

/**
 * The progress dialog of the running file operation, on whatever screen is open, and the questions operations
 * ask ("already exists", an archive's password). Hidden while the operation is in the background (small bar)
 * or swiped away (notification only).
 */
@Composable
fun TransferDialogHost() {
    val front by app.pliko.transfer.Transfers.front.collectAsState()
    val asking by app.pliko.transfer.Transfers.asking.collectAsState()
    OperationQuestions.conflict?.let { ConflictDialog(it) }
    OperationQuestions.password?.let { req -> ArchivePasswordDialog(req) { req.answer.complete(it) } }
    val s = front ?: return
    if (asking) return
    OperationDialog(
        OperationUi(if (s.titleRes != 0) s.titleRes else R.string.copying, s.fraction, s.currentName, s.remainingMs, s.bytes),
        onCancel = { app.pliko.transfer.Transfers.cancel(s.id) },
        onBackground = { app.pliko.transfer.Transfers.sendToBackground(s.id) },
    )
}
