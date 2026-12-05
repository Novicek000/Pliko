package app.pliko.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.pliko.ui.LocalNavigator
import app.pliko.ui.browser.TopRow
import app.pliko.ui.theme.Pliko

/** Standard sub-screen: back arrow + title, scrolling body. */
@Composable
fun SubScreen(
    title: String,
    actions: @Composable () -> Unit = {},
    scroll: Boolean = true,
    onBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val navigator = LocalNavigator.current
    Column(Modifier.fillMaxSize().background(Pliko.colors.background).statusBarsPadding()) {
        TopRow(Icons.AutoMirrored.Filled.ArrowBack, { if (onBack != null) onBack() else navigator.pop() }, title, actions)
        val body = Modifier.weight(1f).fillMaxWidth().imePadding()
        Column(
            (if (scroll) body.verticalScroll(rememberScrollState()) else body).navigationBarsPadding(),
            content = content,
        )
    }
}

@Composable
fun SwitchListRow(title: String, checked: Boolean, subtitle: String? = null, divider: Boolean = false, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    ListRow(
        title = title,
        subtitle = subtitle,
        onClick = { if (enabled) onChange(!checked) },
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = if (enabled) onChange else null,
                enabled = enabled,
                colors = SwitchDefaults.colors(checkedTrackColor = Pliko.colors.accent, checkedThumbColor = Color.White, disabledCheckedTrackColor = Pliko.colors.accent.copy(alpha = 0.4f), disabledCheckedThumbColor = Color.White),
            )
        },
        showDivider = divider,
    )
}

@Composable
fun FormField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    number: Boolean = false,
    singleLine: Boolean = true,
    isError: Boolean = false,
    supporting: String? = null,
    placeholder: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = singleLine,
        isError = isError,
        supportingText = supporting?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Pliko.colors.accent, focusedLabelColor = Pliko.colors.accent, cursorColor = Pliko.colors.accent),
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
    )
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = Pliko.colors.accent, contentColor = Pliko.colors.onAccent),
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).height(50.dp),
    ) { Text(text) }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).height(50.dp),
    ) { Text(text, color = if (enabled) Pliko.colors.accent else Pliko.colors.textSecondary) }
}

/** Row of selectable chips (single choice). */
@Composable
fun <T> ChipChoice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (value, label) ->
            val sel = value == selected
            Text(
                label,
                color = if (sel) Pliko.colors.onAccent else Pliko.colors.text,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (sel) Pliko.colors.accent else Pliko.colors.search)
                    .clickable { onSelect(value) }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
    }
}

/** Small secondary text paragraph used for explanations on setup screens. */
@Composable
fun HelpText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Pliko.colors.textSecondary,
        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
        modifier = modifier.padding(horizontal = 28.dp, vertical = 8.dp),
    )
}
