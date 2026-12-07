package app.pliko.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.testTag
import app.pliko.R
import app.pliko.core.archive.ArchiveFormat
import app.pliko.core.fs.FileNames
import app.pliko.ui.theme.Pliko

@Composable
fun PasswordField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    numeric: Boolean = false,
    isError: Boolean = false,
    supporting: String? = null,
    container: androidx.compose.ui.graphics.Color = Pliko.colors.search,
) {
    var visible by remember { mutableStateOf(false) }
    app.pliko.ui.components.PlikoTextField(
        value = value,
        onChange = onChange,
        label = label,
        isError = isError,
        supporting = supporting,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Password,
        container = container,
        trailing = {
            IconButton(onClick = { visible = !visible }) {
                Icon(if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility, stringResource(R.string.show_password), tint = Pliko.colors.textSecondary)
            }
        },
        modifier = modifier,
    )
}

@Composable
fun ArchivePasswordDialog(request: PasswordRequest, onAnswer: (String?) -> Unit) {
    var pw by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { requestFocusSafely(focus) }
    AlertDialog(
        onDismissRequest = { onAnswer(null) },
        title = { Text(stringResource(R.string.archive_password_title)) },
        text = {
            Column {
                Text(stringResource(R.string.archive_password_message, request.name), color = Pliko.colors.textSecondary)
                PasswordField(
                    pw, { pw = it }, stringResource(R.string.password),
                    modifier = Modifier.padding(top = 12.dp).focusRequester(focus),
                    isError = request.wrong && pw.isEmpty(),
                    supporting = if (request.wrong && pw.isEmpty()) stringResource(R.string.archive_wrong_password) else null,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onAnswer(pw) }, enabled = pw.isNotEmpty()) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = { onAnswer(null) }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun CompressDialog(
    defaultName: String,
    exists: (String) -> Boolean,
    onConfirm: (name: String, format: ArchiveFormat, password: String?, options: CompressOptions) -> Unit,
    onDismiss: () -> Unit,
) {
    var deleteAfter by remember { mutableStateOf(false) }
    var testAfter by remember { mutableStateOf(false) }
    val formats = listOf(ArchiveFormat.ZIP, ArchiveFormat.SEVEN_Z, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_XZ, ArchiveFormat.TAR, ArchiveFormat.ISO)
    var format by remember { mutableStateOf(ArchiveFormat.ZIP) }
    var base by remember { mutableStateOf(defaultName) }
    var pw by remember { mutableStateOf("") }
    val fileName = "${base.trim()}.${format.extension}"
    val nameError = when {
        base.isBlank() -> R.string.name_empty
        FileNames.validate(fileName) != null -> R.string.name_illegal
        exists(fileName) -> R.string.name_exists
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.compress_title)) },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                app.pliko.ui.components.PlikoTextField(
                    value = base,
                    onChange = { base = it },
                    label = stringResource(R.string.archive_name),
                    suffix = ".${format.extension}",
                    isError = nameError != null,
                    supporting = nameError?.let { stringResource(it) },
                    container = Pliko.colors.search,
                )
                Text(
                    stringResource(R.string.archive_format), color = Pliko.colors.textSecondary,
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 6.dp),
                )
                // Formats as rounded tiles, two per row.
                formats.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                        pair.forEach { f ->
                            ChoiceTile(
                                selected = format == f,
                                title = f.extension.uppercase(),
                                subtitle = if (f.canEncrypt) stringResource(R.string.with_password_support) else null,
                                onClick = { format = f },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (format.canEncrypt) {
                    PasswordField(pw, { pw = it }, stringResource(R.string.password_optional), modifier = Modifier.padding(top = 10.dp))
                }
                Spacer(Modifier.height(8.dp))
                OptionCheck(stringResource(R.string.compress_test), testAfter, Modifier.testTag("compress_test")) { testAfter = it }
                OptionCheck(stringResource(R.string.compress_delete_after), deleteAfter, Modifier.testTag("compress_delete")) { deleteAfter = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(fileName, format, pw.takeIf { format.canEncrypt && it.isNotEmpty() }, CompressOptions(deleteAfter, testAfter)) }, enabled = nameError == null, modifier = Modifier.testTag("compress_confirm")) {
                Text(stringResource(R.string.compress))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Extra steps after packing: delete the packed files, read the archive back to test it. */
data class CompressOptions(val deleteSources: Boolean = false, val test: Boolean = false)

@Composable
private fun OptionCheck(text: String, checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Checkbox(
            checked = checked, onCheckedChange = onChange,
            colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = Pliko.colors.accent, checkmarkColor = Pliko.colors.onAccent),
        )
        Text(text, color = Pliko.colors.text)
    }
}

enum class ExtractTarget { NEW_FOLDER, HERE, PICK }

/** Rounded choice in the Pliko card style; the chosen one is tinted with the accent and ticked. */
@Composable
fun ChoiceTile(selected: Boolean, title: String, subtitle: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = Pliko.colors.accent
    val bg by androidx.compose.animation.animateColorAsState(if (selected) accent.copy(alpha = 0.14f) else Pliko.colors.search, label = "tile")
    val border by androidx.compose.animation.animateColorAsState(if (selected) accent else androidx.compose.ui.graphics.Color.Transparent, label = "tile-border")
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
    Row(
        modifier.clip(shape).background(bg).border(1.5.dp, border, shape).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (selected) accent else Pliko.colors.text, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
            if (subtitle != null) Text(subtitle, color = Pliko.colors.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        }
        androidx.compose.animation.AnimatedVisibility(selected) {
            Icon(Icons.Default.Check, null, tint = accent, modifier = Modifier.padding(start = 6.dp).size(18.dp))
        }
    }
}

@Composable
fun ExtractDialog(archiveName: String, folderName: String, onConfirm: (ExtractTarget) -> Unit, onDismiss: () -> Unit) {
    var target by remember { mutableStateOf(ExtractTarget.NEW_FOLDER) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.extract_title, archiveName)) },
        text = {
            Column {
                listOf(
                    ExtractTarget.NEW_FOLDER to stringResource(R.string.extract_to_folder, folderName),
                    ExtractTarget.HERE to stringResource(R.string.extract_here),
                    ExtractTarget.PICK to stringResource(R.string.extract_pick),
                ).forEach { (t, label) ->
                    ChoiceTile(
                        selected = target == t, title = label, subtitle = null, onClick = { target = t },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(target) }) { Text(stringResource(R.string.extract)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** "film.tar.gz" -> "film". */
fun archiveBaseName(name: String): String {
    val lower = name.lowercase()
    val multi = listOf(".tar.gz", ".tar.bz2", ".tar.xz")
    multi.firstOrNull { lower.endsWith(it) }?.let { return name.dropLast(it.length) }
    return name.substringBeforeLast('.').ifEmpty { name }
}
