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
import app.pliko.R
import app.pliko.core.archive.ArchiveFormat
import app.pliko.core.fs.FileNames
import app.pliko.ui.theme.Pliko

@Composable
fun PasswordField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, numeric: Boolean = false, isError: Boolean = false, supporting: String? = null) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        supportingText = supporting?.let { { Text(it) } },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility, stringResource(R.string.show_password))
            }
        },
        modifier = modifier.fillMaxWidth(),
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
    onConfirm: (name: String, format: ArchiveFormat, password: String?) -> Unit,
    onDismiss: () -> Unit,
) {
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
            Column {
                OutlinedTextField(
                    value = base,
                    onValueChange = { base = it },
                    label = { Text(stringResource(R.string.archive_name)) },
                    suffix = { Text(".${format.extension}") },
                    singleLine = true,
                    isError = nameError != null,
                    supportingText = nameError?.let { { Text(stringResource(it)) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                formats.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().clickable { format = f }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = format == f, onClick = { format = f })
                        Text(f.extension.uppercase() + if (f.canEncrypt) "  " + stringResource(R.string.with_password_support) else "", color = Pliko.colors.text)
                    }
                }
                if (format.canEncrypt) {
                    PasswordField(pw, { pw = it }, stringResource(R.string.password_optional), modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(fileName, format, pw.takeIf { format.canEncrypt && it.isNotEmpty() }) }, enabled = nameError == null) {
                Text(stringResource(R.string.compress))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

enum class ExtractTarget { NEW_FOLDER, HERE, PICK }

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
                    Row(Modifier.fillMaxWidth().clickable { target = t }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = target == t, onClick = { target = t })
                        Text(label, color = Pliko.colors.text)
                    }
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
