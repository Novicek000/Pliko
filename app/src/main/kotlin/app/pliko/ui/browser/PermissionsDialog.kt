package app.pliko.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.R
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.PermissionTarget
import app.pliko.core.fs.Permissions
import app.pliko.ui.theme.Pliko

/** chmod for FTP / SFTP: owner / group / others × read / write / execute, like FileZilla. */
@Composable
fun PermissionsDialog(
    items: List<FileEntry>,
    onConfirm: (mode: Int, recursive: Boolean, target: PermissionTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Pliko.colors
    // Start from the first item's current permissions (when the server reports them).
    val initial = items.firstOrNull { it.permissions >= 0 }?.permissions ?: if (items.any { it.isDirectory }) "755".toInt(8) else "644".toInt(8)
    var mode by remember { mutableIntStateOf(initial) }
    var text by remember { mutableStateOf(Permissions.octal(initial)) }
    var recursive by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf(PermissionTarget.ALL) }
    val hasFolders = items.any { it.isDirectory }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.act_permissions)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("permissions_dialog")) {
                Text(
                    if (items.size == 1) items.first().name else stringResource(R.string.selected_count, items.size),
                    color = colors.textSecondary, fontSize = 14.sp, maxLines = 1,
                )
                Spacer(Modifier.padding(top = 8.dp))
                // Header row: Odczyt / Zapis / Wykonanie
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(92.dp))
                    listOf(R.string.perm_read, R.string.perm_write, R.string.perm_exec).forEach {
                        Text(stringResource(it), color = colors.textSecondary, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
                    }
                }
                listOf(R.string.perm_owner to 6, R.string.perm_group to 3, R.string.perm_others to 0).forEach { (label, shift) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(label), color = colors.text, fontSize = 14.sp, maxLines = 1, modifier = Modifier.width(92.dp))
                        listOf(4, 2, 1).forEach { bit ->
                            val mask = bit shl shift
                            Checkbox(
                                checked = mode and mask != 0,
                                onCheckedChange = { on ->
                                    mode = if (on) mode or mask else mode and mask.inv()
                                    text = Permissions.octal(mode)
                                },
                                colors = CheckboxDefaults.colors(checkedColor = colors.accent, checkmarkColor = colors.onAccent),
                                modifier = Modifier.weight(1f).testTag("perm_${shift}_$bit"),
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    app.pliko.ui.components.PlikoTextField(
                        value = text,
                        onChange = { v ->
                            text = v.filter { it in '0'..'7' }.take(4)
                            Permissions.parse(text)?.let { mode = it }
                        },
                        label = stringResource(R.string.perm_numeric),
                        isError = Permissions.parse(text) == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        container = colors.search,
                        modifier = Modifier.weight(1f).testTag("perm_numeric"),
                    )
                    Text(
                        Permissions.symbolic(mode), color = colors.textSecondary, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
                if (hasFolders) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp).clickable { recursive = !recursive },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = recursive, onCheckedChange = { recursive = it },
                            colors = CheckboxDefaults.colors(checkedColor = colors.accent, checkmarkColor = colors.onAccent),
                            modifier = Modifier.testTag("perm_recursive"),
                        )
                        Text(stringResource(R.string.perm_recursive), color = colors.text)
                    }
                    if (recursive) {
                        listOf(
                            PermissionTarget.ALL to R.string.perm_target_all,
                            PermissionTarget.FILES_ONLY to R.string.perm_target_files,
                            PermissionTarget.FOLDERS_ONLY to R.string.perm_target_folders,
                        ).forEach { (t, label) ->
                            Row(
                                Modifier.fillMaxWidth().padding(start = 16.dp).clickable { target = t },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Start,
                            ) {
                                RadioButton(selected = target == t, onClick = { target = t }, colors = RadioButtonDefaults.colors(selectedColor = colors.accent))
                                Text(stringResource(label), color = colors.text)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(mode, recursive, target) },
                enabled = Permissions.parse(text) != null,
                modifier = Modifier.testTag("perm_apply"),
            ) { Text(stringResource(R.string.perm_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
