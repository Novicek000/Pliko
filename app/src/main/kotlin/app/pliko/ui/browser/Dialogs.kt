package app.pliko.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                isError = error != null && value.text.isNotEmpty(),
                supportingText = { if (error != null && value.text.isNotEmpty()) Text(stringResource(error)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (canConfirm) onConfirm(value.text) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(value.text) }, enabled = canConfirm) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun DeleteDialog(items: List<FileEntry>, onConfirm: () -> Unit, onDismiss: () -> Unit, toTrash: Boolean = false) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (items.size == 1) stringResource(R.string.delete_title_one, items.first().name)
                else stringResource(R.string.delete_title_many, items.size)
            )
        },
        text = { Text(stringResource(if (toTrash) R.string.delete_message_trash else R.string.delete_message)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.delete), color = androidx.compose.ui.graphics.Color(0xFFE5383B)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun ConflictDialog(request: ConflictRequest) {
    var all by remember(request) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { request.answer.complete(ConflictChoice.SKIP to false) },
        title = { Text(stringResource(R.string.conflict_title, request.name)) },
        text = {
            Column {
                ChoiceRow(stringResource(R.string.conflict_replace)) { request.answer.complete(ConflictChoice.REPLACE to all) }
                ChoiceRow(stringResource(R.string.conflict_keep_both)) { request.answer.complete(ConflictChoice.KEEP_BOTH to all) }
                ChoiceRow(stringResource(R.string.conflict_skip)) { request.answer.complete(ConflictChoice.SKIP to all) }
                Row(Modifier.fillMaxWidth().clickable { all = !all }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = all, onCheckedChange = { all = it })
                    Text(stringResource(R.string.conflict_apply_all))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { request.answer.complete(ConflictChoice.SKIP to false) }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ChoiceRow(text: String, onClick: () -> Unit) {
    Text(
        text,
        color = Pliko.colors.accent,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp),
    )
}

@Composable
fun OperationDialog(op: OperationUi, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(op.title)) },
        text = {
            Column {
                Text(op.currentName, maxLines = 1, color = Pliko.colors.textSecondary)
                Spacer(Modifier.height(12.dp))
                if (op.fraction != null) LinearProgressIndicator(progress = { op.fraction }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun DetailsDialog(entry: FileEntry, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.act_details)) },
        text = {
            Column {
                Detail(stringResource(R.string.details_name), entry.name)
                Detail(stringResource(R.string.details_location), entry.parentPath ?: "/")
                if (entry.isDirectory) {
                    if (entry.childCount >= 0) Detail(stringResource(R.string.details_items), Format.items(context, entry.childCount))
                } else {
                    Detail(stringResource(R.string.details_size), "${Format.size(entry.size)} (${"%,d".format(entry.size)} B)")
                }
                Detail(stringResource(R.string.details_date), Format.dateTime(entry.lastModified))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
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
    AlertDialog(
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
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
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
