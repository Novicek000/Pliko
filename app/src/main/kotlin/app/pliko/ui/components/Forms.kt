package app.pliko.ui.components

import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import app.pliko.ui.tv.arrowsLeaveField
import app.pliko.ui.tv.forRemote
import app.pliko.ui.tv.focusFirstOnTv
import app.pliko.ui.tv.okOpensKeyboard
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.text.KeyboardActions
import app.pliko.ui.LocalNavigator
import app.pliko.ui.browser.TopRow
import app.pliko.ui.theme.Pliko

/** Space between the top bar and a card right below it, the same as between two cards. */
val CARD_GAP = 12.dp

/** Standard sub-screen: back arrow + title, scrolling body. */
@Composable
fun SubScreen(
    title: String,
    actions: @Composable () -> Unit = {},
    scroll: Boolean = true,
    onBack: (() -> Unit)? = null,
    /** Room under the top bar's edge: [CARD_GAP] when the screen starts with a card, less when its first item has its own. */
    topGap: Dp = 6.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val navigator = LocalNavigator.current
    GlassScaffold(
        top = { TopRow(Icons.AutoMirrored.Filled.ArrowBack, { if (onBack != null) onBack() else navigator.pop() }, title, actions = actions) },
    ) { insets ->
        val body = Modifier.fillMaxSize().imePadding()
        Column(
            (if (scroll) body.verticalScroll(rememberScrollState()) else body).navigationBarsPadding().padding(insets).padding(top = topGap).focusFirstOnTv(),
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
                // TV: the row is the button (OK toggles); no second focus stop on the switch.
                onCheckedChange = if (enabled && !app.pliko.ui.tv.LocalTv.current) onChange else null,
                enabled = enabled,
                colors = SwitchDefaults.colors(checkedTrackColor = Pliko.colors.accent, checkedThumbColor = Color.White, disabledCheckedTrackColor = Pliko.colors.accent.copy(alpha = 0.4f), disabledCheckedThumbColor = Color.White),
            )
        },
        showDivider = divider,
    )
}

/**
 * Text field in the Pliko card style: a rounded card like the option groups, with the label inside
 * it, an accent outline while editing, and no Material outline box.
 */
/** Field background inside a container that already uses the card colour (dialogs). */
val LocalFieldContainer = androidx.compose.runtime.compositionLocalOf<Color?> { null }

@Composable
fun PlikoTextField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    isError: Boolean = false,
    supporting: String? = null,
    placeholder: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    container: Color = LocalFieldContainer.current ?: Pliko.colors.card,
    suffix: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions(keyboardType = keyboardType),
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    trailing: (@Composable () -> Unit)? = null,
) {
    FieldFrame(label, isError, supporting, container, trailing, modifier) { interaction, style ->
        Box {
            if (value.isEmpty() && placeholder != null) Text(placeholder, style = style, color = Pliko.colors.textSecondary.copy(alpha = 0.6f))
            BasicTextField(
                value = value, onValueChange = onChange, singleLine = singleLine, textStyle = style,
                cursorBrush = SolidColor(Pliko.colors.accent), keyboardOptions = keyboardOptions.forRemote(), keyboardActions = keyboardActions,
                visualTransformation = visualTransformation, interactionSource = interaction,
                modifier = Modifier.fillMaxWidth().okOpensKeyboard().let { if (singleLine) it.arrowsLeaveField() else it },
                decorationBox = { inner -> Suffixed(suffix, style) { inner() } },
            )
        }
    }
}

/** Same as the other [PlikoTextField], for a value with a selection (rename dialogs). */
@Composable
fun PlikoTextField(
    value: TextFieldValue,
    onChange: (TextFieldValue) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    supporting: String? = null,
    container: Color = Pliko.colors.search,
    suffix: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    FieldFrame(label, isError, supporting, container, null, modifier) { interaction, style ->
        BasicTextField(
            value = value, onValueChange = onChange, singleLine = true, textStyle = style,
            cursorBrush = SolidColor(Pliko.colors.accent), keyboardOptions = keyboardOptions.forRemote(), keyboardActions = keyboardActions,
            interactionSource = interaction, modifier = Modifier.fillMaxWidth().okOpensKeyboard().arrowsLeaveField(),
            decorationBox = { inner -> Suffixed(suffix, style) { inner() } },
        )
    }
}

@Composable
private fun Suffixed(suffix: String?, style: TextStyle, inner: @Composable () -> Unit) {
    if (suffix == null) { inner(); return }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { inner() }
        Text(suffix, style = style, color = Pliko.colors.textSecondary)
    }
}

@Composable
private fun FieldFrame(
    label: String,
    isError: Boolean,
    supporting: String?,
    container: Color,
    trailing: (@Composable () -> Unit)?,
    modifier: Modifier,
    field: @Composable (MutableInteractionSource, TextStyle) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val tv = app.pliko.ui.tv.LocalTv.current
    val trailingFocus = remember { FocusRequester() }
    val error = Color(0xFFE5484D)
    val outline by animateColorAsState(
        when {
            isError -> error
            focused -> Pliko.colors.accent
            else -> Color.Transparent
        },
        label = "field-outline",
    )
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(shape).background(container).border(1.5.dp, outline, shape)
                .padding(start = 20.dp, end = if (trailing != null) 6.dp else 20.dp, top = 10.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall,
                    color = when { isError -> error; focused -> Pliko.colors.accent; else -> Pliko.colors.textSecondary },
                )
                // TV: the field keeps Left/Right for the cursor, so Right jumps to the button beside it (e.g. "show password").
                val toTrailing = if (trailing != null && tv) {
                    Modifier.onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) { runCatching { trailingFocus.requestFocus() }; true } else false
                    }
                } else Modifier
                Box(Modifier.padding(top = 2.dp).then(toTrailing)) {
                    field(interaction, MaterialTheme.typography.bodyLarge.copy(color = Pliko.colors.text))
                }
            }
            if (trailing != null) Box(Modifier.focusRequester(trailingFocus).focusGroup()) { trailing() }
        }
        if (supporting != null) {
            Text(
                supporting,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) error else Pliko.colors.textSecondary,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp),
            )
        }
    }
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
    PlikoTextField(
        value = value,
        onChange = onChange,
        label = label,
        keyboardType = if (number) KeyboardType.Number else KeyboardType.Text,
        singleLine = singleLine,
        isError = isError,
        supporting = supporting,
        placeholder = placeholder,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 5.dp),
    )
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Pliko.colors.accent, contentColor = Pliko.colors.onAccent),
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).height(52.dp),
    ) { Text(text) }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Pliko.colors.card, contentColor = Pliko.colors.accent, disabledContainerColor = Pliko.colors.card, disabledContentColor = Pliko.colors.textSecondary),
        elevation = null,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).height(52.dp),
    ) { Text(text) }
}

/** Single choice as pills across the whole width. */
@Composable
fun <T> ChipChoice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) =
    EqualPills(options, selected, onSelect, modifier.padding(horizontal = 16.dp, vertical = 6.dp))

/** One row of chips that scrolls sideways when they don't fit: tabs in a top bar. */
@Composable
fun <T> ChipTabs(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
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
