package app.pliko.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.R
import app.pliko.core.fs.FileEntry
import app.pliko.core.fs.PermissionTarget
import app.pliko.core.fs.Permissions
import app.pliko.ui.components.CheckRow
import app.pliko.ui.components.TogglePill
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

    app.pliko.ui.components.PlikoDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.act_permissions)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("permissions_dialog")) {
                Text(
                    if (items.size == 1) items.first().name else stringResource(R.string.selected_count, items.size),
                    color = colors.textSecondary, fontSize = 14.sp, maxLines = 1,
                )
                listOf(R.string.perm_owner to 6, R.string.perm_group to 3, R.string.perm_others to 0).forEach { (label, shift) ->
                    Text(
                        stringResource(label), color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 2.dp, top = 14.dp, bottom = 6.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(4 to R.string.perm_read, 2 to R.string.perm_write, 1 to R.string.perm_exec).forEach { (bit, name) ->
                            val mask = bit shl shift
                            TogglePill(
                                stringResource(name), mode and mask != 0,
                                onClick = {
                                    mode = mode xor mask
                                    text = Permissions.octal(mode)
                                },
                                modifier = Modifier.weight(1f).testTag("perm_${shift}_$bit"),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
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
                    Spacer(Modifier.height(6.dp))
                    CheckRow(stringResource(R.string.perm_recursive), recursive, { recursive = it }, Modifier.testTag("perm_recursive"))
                    androidx.compose.animation.AnimatedVisibility(recursive) {
                        Column {
                            listOf(
                                PermissionTarget.ALL to R.string.perm_target_all,
                                PermissionTarget.FILES_ONLY to R.string.perm_target_files,
                                PermissionTarget.FOLDERS_ONLY to R.string.perm_target_folders,
                            ).forEach { (t, label) ->
                                CheckRow(stringResource(label), target == t, { target = t }, Modifier.padding(start = 20.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            app.pliko.ui.components.DialogButton(primary = true, 
                onClick = { onConfirm(mode, recursive, target) },
                enabled = Permissions.parse(text) != null,
                modifier = Modifier.testTag("perm_apply"),
            ) { Text(stringResource(R.string.perm_apply)) }
        },
        dismissButton = { app.pliko.ui.components.DialogButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
