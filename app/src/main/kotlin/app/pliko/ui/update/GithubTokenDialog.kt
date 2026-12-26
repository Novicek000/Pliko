package app.pliko.ui.update

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.R
import app.pliko.data.GithubToken
import app.pliko.data.TokenCheck
import app.pliko.data.UpdateChecker
import app.pliko.ui.components.DialogButton
import app.pliko.ui.components.PlikoDialog
import app.pliko.ui.components.PlikoIconButton
import app.pliko.ui.components.PlikoTextField
import app.pliko.ui.theme.Pliko
import app.pliko.util.MainToast
import kotlinx.coroutines.launch

/** GitHub's "new token" form with the name filled in. Reading public releases needs no permissions. */
private const val NEW_TOKEN_URL = "https://github.com/settings/personal-access-tokens/new?name=Pliko&description=Pliko+updates&expires_in=366"
private const val GUIDE_URL =
    "https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/managing-your-personal-access-tokens#creating-a-fine-grained-personal-access-token"

/**
 * Adds, shows or removes the GitHub token for update checks. [limited]: opened because GitHub has just refused a check.
 * [onSaved] runs after a new token was accepted, just before closing.
 */
@Composable
fun GithubTokenDialog(updates: UpdateChecker, limited: Boolean, onSaved: () -> Unit, onDismiss: () -> Unit) {
    val state by updates.token.state.collectAsState()
    if (state == GithubToken.State.ACTIVE) SavedToken(updates, onDismiss)
    else NewToken(updates, limited, rejected = state == GithubToken.State.REJECTED, onSaved, onDismiss)
}

@Composable
private fun SavedToken(updates: UpdateChecker, onDismiss: () -> Unit) {
    val colors = Pliko.colors
    var check by remember { mutableStateOf<TokenCheck?>(null) }
    LaunchedEffect(Unit) { check = updates.checkSavedToken() }
    PlikoDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Key, null, tint = colors.accent) },
        title = { Text(stringResource(R.string.github_token)) },
        text = {
            Column {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.search)
                        .padding(horizontal = 16.dp, vertical = 14.dp).testTag("github_token_status"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val works = check as? TokenCheck.Works
                    Icon(Icons.Default.CheckCircle, null, tint = if (works != null) colors.accent else colors.textSecondary, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(14.dp))
                    // Always two texts, so the card keeps its height when the answer arrives.
                    Column {
                        Text(
                            stringResource(if (works != null) R.string.github_token_works else R.string.github_token_saved),
                            color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                        )
                        Text(
                            when {
                                works != null -> stringResource(R.string.github_token_left, works.left, works.limit)
                                check == null -> stringResource(R.string.update_checking)
                                else -> stringResource(R.string.github_token_no_connection)
                            },
                            fontSize = 14.sp,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.github_token_safe), fontSize = 14.sp)
            }
        },
        dismissButton = {
            DialogButton(onClick = { updates.token.remove(); onDismiss() }, modifier = Modifier.testTag("github_token_remove")) { Text(stringResource(R.string.delete)) }
        },
        confirmButton = { DialogButton(primary = true, onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun NewToken(updates: UpdateChecker, limited: Boolean, rejected: Boolean, onSaved: () -> Unit, onDismiss: () -> Unit) {
    val colors = Pliko.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun save() {
        checking = true
        error = null
        scope.launch {
            when (updates.saveToken(text)) {
                is TokenCheck.Works -> {
                    MainToast.makeText(context, R.string.github_token_saved, Toast.LENGTH_SHORT).show()
                    onSaved()
                    onDismiss()
                }
                TokenCheck.Invalid -> error = context.getString(R.string.github_token_invalid)
                is TokenCheck.Failed -> error = context.getString(R.string.github_token_no_connection)
            }
            checking = false
        }
    }

    PlikoDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Key, null, tint = colors.accent) },
        title = { Text(stringResource(R.string.github_token)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(if (limited) R.string.github_token_limited else R.string.github_token_help))
                Spacer(Modifier.height(14.dp))
                // Both open the browser: GitHub's form for a new token and its instructions.
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.accent.copy(alpha = 0.12f))) {
                    LinkRow(Icons.Default.Add, stringResource(R.string.github_token_create), Modifier.testTag("github_token_create")) { openPage(context, NEW_TOKEN_URL) }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.accent.copy(alpha = 0.18f))
                    LinkRow(Icons.AutoMirrored.Filled.HelpOutline, stringResource(R.string.github_token_guide), Modifier.testTag("github_token_guide")) { openPage(context, GUIDE_URL) }
                }
                Spacer(Modifier.height(10.dp))
                val dead = rejected && text.isEmpty()
                PlikoTextField(
                    value = text,
                    onChange = { text = GithubToken.clean(it); error = null },
                    label = stringResource(R.string.github_token_field),
                    keyboardType = KeyboardType.Password,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    isError = error != null || dead,
                    supporting = error ?: if (dead) stringResource(R.string.github_token_dead) else null,
                    trailing = {
                        if (text.isEmpty()) {
                            PlikoIconButton(onClick = { text = GithubToken.clean(clipboardText(context)); error = null }) {
                                Icon(Icons.Default.ContentPaste, stringResource(R.string.paste), tint = colors.accent)
                            }
                        } else {
                            PlikoIconButton(onClick = { visible = !visible }) {
                                Icon(if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility, stringResource(R.string.show_password), tint = colors.textSecondary)
                            }
                        }
                    },
                    modifier = Modifier.testTag("github_token_field"),
                )
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.github_token_no_permissions) + " " + stringResource(R.string.github_token_safe), fontSize = 13.sp, lineHeight = 18.sp)
            }
        },
        dismissButton = {
            if (rejected) DialogButton(onClick = { updates.token.remove(); onDismiss() }) { Text(stringResource(R.string.delete)) }
            else DialogButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
        confirmButton = {
            DialogButton(primary = true, enabled = text.isNotEmpty() && !checking, onClick = ::save, modifier = Modifier.testTag("github_token_save")) {
                Text(stringResource(if (checking) R.string.update_checking else R.string.save))
            }
        },
    )
}

private fun clipboardText(context: android.content.Context): String =
    context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()

private fun openPage(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: android.content.ActivityNotFoundException) {
        // A TV without a browser: the page can be opened on another device.
        MainToast.makeText(context, url.substringBefore('?').substringBefore('#'), Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun LinkRow(icon: ImageVector, text: String, modifier: Modifier, onClick: () -> Unit) {
    val accent = Pliko.colors.accent
    Row(modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = accent, modifier = Modifier.size(22.dp))
        Text(text, color = accent, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = accent, modifier = Modifier.size(18.dp))
    }
}
