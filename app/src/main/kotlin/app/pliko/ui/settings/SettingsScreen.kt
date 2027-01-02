package app.pliko.ui.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.pliko.BuildConfig
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.ui.browser.TopRow
import app.pliko.ui.components.CARD_GAP
import app.pliko.ui.components.CardGroup
import app.pliko.ui.components.GlassScaffold
import app.pliko.ui.components.HelpText
import app.pliko.ui.components.ListRow
import app.pliko.ui.components.PlikoIconButton
import app.pliko.ui.rememberRetained
import app.pliko.ui.theme.Pliko
import app.pliko.ui.tv.arrowsLeaveField
import app.pliko.ui.tv.focusFirstOnTv
import app.pliko.ui.tv.forRemote
import app.pliko.ui.tv.okOpensKeyboard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.Normalizer

/** One option the search can find: its title is also its id ([Modifier.option]). */
internal class SettingsOption(@StringRes val title: Int, @StringRes val description: Int? = null, /** Row to show, when it isn't the option's own. */ @StringRes val row: Int = title)

/** The parts of Settings, in the order of the list. */
enum class SettingsSection(
    internal val icon: ImageVector,
    internal val color: Color,
    @StringRes internal val title: Int,
    @StringRes internal val summary: Int,
) {
    APPEARANCE(Icons.Default.Palette, Color(0xFF8E4FE8), R.string.appearance, R.string.settings_appearance_desc),
    ANIMATIONS(Icons.Default.Animation, Color(0xFFE0457B), R.string.anim_section, R.string.settings_animations_desc),
    FILES(Icons.Default.Folder, Color(0xFF1A6EF5), R.string.files_section, R.string.settings_files_desc),
    PLAYERS(Icons.Default.PlayCircle, Color(0xFFF26B1D), R.string.players_section, R.string.settings_players_desc),
    ACCESS(Icons.Default.AdminPanelSettings, Color(0xFFE5383B), R.string.advanced_access, R.string.settings_access_desc),
    BATTERY(Icons.Default.BatteryChargingFull, Color(0xFF2EB84F), R.string.battery_section, R.string.settings_battery_desc),
    UPDATES(Icons.Default.SystemUpdate, Color(0xFF0A9DD9), R.string.updates, R.string.settings_updates_desc),
    ABOUT(Icons.Default.Info, Color(0xFF7A8794), R.string.about, R.string.settings_about_desc);

    internal val options: List<SettingsOption>
        get() = when (this) {
            APPEARANCE -> listOfNotNull(
                SettingsOption(R.string.theme, R.string.theme_dark),
                SettingsOption(R.string.accent_color),
                SettingsOption(R.string.language),
                SettingsOption(R.string.seasonal_themes, R.string.seasonal_themes_desc),
                SettingsOption(R.string.blur_effect, R.string.blur_effect_desc).takeIf { app.pliko.ui.theme.blurSupported },
                SettingsOption(R.string.tv_interface),
            )
            ANIMATIONS -> listOf(
                SettingsOption(R.string.anim_enabled),
                SettingsOption(R.string.anim_style, row = R.string.anim_enabled),
                SettingsOption(R.string.anim_speed, row = R.string.anim_enabled),
                SettingsOption(R.string.intro_every_launch, R.string.intro_every_launch_desc),
            )
            FILES -> listOf(
                SettingsOption(R.string.show_hidden),
                SettingsOption(R.string.show_safe_shortcut),
                SettingsOption(R.string.trash_setting),
                SettingsOption(R.string.trash_days_title, row = R.string.trash_setting),
                SettingsOption(R.string.transfer_notifications, R.string.transfer_notifications_desc),
                SettingsOption(R.string.cache_clear, R.string.cache_auto_desc),
            )
            PLAYERS -> listOf(SettingsOption(R.string.players_images), SettingsOption(R.string.players_video), SettingsOption(R.string.players_audio))
            ACCESS -> listOf(SettingsOption(R.string.shizuku, R.string.shizuku_desc), SettingsOption(R.string.root_access, R.string.root_desc))
            BATTERY -> listOf(
                SettingsOption(R.string.server_power_saving, R.string.server_power_saving_desc),
                SettingsOption(R.string.web_auto_off, R.string.web_auto_off_desc),
                SettingsOption(R.string.sync_only_charging, R.string.sync_only_charging_desc),
            )
            UPDATES -> listOf(
                SettingsOption(R.string.check_updates),
                SettingsOption(R.string.auto_check_updates),
                SettingsOption(R.string.update_interval_title, row = R.string.auto_check_updates),
                SettingsOption(R.string.silent_updates, R.string.silent_updates_desc, row = R.string.auto_check_updates),
                SettingsOption(R.string.github_token, R.string.github_token_desc),
            )
            ABOUT -> listOf(SettingsOption(R.string.version), SettingsOption(R.string.whats_new), SettingsOption(R.string.open_github))
        }
}

private val MARKS = Regex("\\p{Mn}+")

/** Lower case without accents, so "odswiez" finds "Odśwież". */
private fun plain(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(MARKS, "").replace('ł', 'l').replace('ı', 'i')

/** What the list of sections remembers while one of them is open. */
private class SettingsListState {
    var query by mutableStateOf("")
    var opened: SettingsSection? = null
}

/** Settings: the list of sections with a search over all their options. */
@Composable
fun SettingsScreen() {
    val navigator = LocalNavigator.current
    val state = rememberRetained("settings") { SettingsListState() }
    val query = state.query.trim()

    fun open(section: SettingsSection, target: Int? = null) {
        state.opened = section
        navigator.push(Screen.SettingsPage(section, target))
    }

    BackHandler(enabled = state.query.isNotEmpty()) { state.query = "" }
    // Kept outside the scaffold: switching the glass effect rebuilds it, and the list must not jump to the top.
    val scroll = rememberScrollState()
    GlassScaffold(top = { Box(Modifier.scrollsUpOnTv(scroll)) { TopRow(Icons.AutoMirrored.Filled.ArrowBack, { navigator.pop() }, stringResource(R.string.settings)) } }) { insets ->
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(scroll).navigationBarsPadding().padding(insets).padding(top = CARD_GAP)) {
            SettingsSearch(state.query) { state.query = it }
            Spacer(Modifier.height(CARD_GAP))
            if (query.isEmpty()) Sections(state.opened, ::open) else Results(query, ::open)
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun Sections(last: SettingsSection?, onOpen: (SettingsSection) -> Unit) {
    val back = remember { FocusRequester() }
    // Files and looks, then the system side, then the app itself.
    val groups = remember {
        listOf(
            listOf(SettingsSection.APPEARANCE, SettingsSection.ANIMATIONS, SettingsSection.FILES, SettingsSection.PLAYERS),
            listOf(SettingsSection.ACCESS, SettingsSection.BATTERY),
            listOf(SettingsSection.UPDATES, SettingsSection.ABOUT),
        )
    }
    Column(Modifier.focusFirstOnTv(preferred = last?.let { { back } })) {
        groups.forEachIndexed { g, group ->
            if (g > 0) Spacer(Modifier.height(CARD_GAP))
            CardGroup {
                group.forEachIndexed { i, section ->
                    ListRow(
                        title = stringResource(section.title),
                        subtitle = if (section == SettingsSection.ABOUT) stringResource(section.summary, BuildConfig.VERSION_NAME) else stringResource(section.summary),
                        leading = { TintedIcon(section.icon, section.color) },
                        onClick = { onOpen(section) },
                        showDivider = i < group.lastIndex,
                        modifier = (if (section == last) Modifier.focusRequester(back) else Modifier).testTag("settings_section_${section.name}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun Results(query: String, onOpen: (SettingsSection, Int) -> Unit) {
    val context = LocalContext.current
    // Every option with the text it is found by: its name, description and section.
    val index = remember(context) {
        SettingsSection.entries.flatMap { section ->
            section.options.map { o ->
                Triple(section, o, plain(listOfNotNull(context.getString(o.title), o.description?.let(context::getString), context.getString(section.title)).joinToString(" ")))
            }
        }
    }
    val found = remember(index, query) {
        val words = plain(query).split(' ').filter { it.isNotEmpty() }
        // Options with the words in their own name come first.
        index.filter { (_, _, text) -> words.all { it in text } }
            .sortedByDescending { (_, o, _) -> plain(context.getString(o.title)).let { name -> words.all { it in name } } }
    }
    if (found.isEmpty()) {
        HelpText(stringResource(R.string.settings_search_empty, query), Modifier.testTag("settings_search_empty"))
        return
    }
    CardGroup(Modifier.testTag("settings_results")) {
        found.forEachIndexed { i, (section, option, _) ->
            ListRow(
                title = stringResource(option.title),
                subtitle = stringResource(section.title),
                leading = { TintedIcon(section.icon, section.color) },
                onClick = { onOpen(section, option.row) },
                showDivider = i < found.lastIndex,
            )
        }
    }
}

@Composable
private fun SettingsSearch(value: String, onChange: (String) -> Unit) {
    val colors = Pliko.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(24.dp)
    val style = MaterialTheme.typography.bodyLarge.copy(color = colors.text)
    Row(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(48.dp).clip(shape).background(colors.search)
            .border(1.5.dp, if (focused) colors.accent else Color.Transparent, shape).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Search, null, tint = colors.textSecondary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            value = value, onValueChange = onChange, singleLine = true, textStyle = style, cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search).forRemote(), interactionSource = interaction,
            modifier = Modifier.weight(1f).okOpensKeyboard().arrowsLeaveField().testTag("settings_search"),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(stringResource(R.string.settings_search), style = style, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
        if (value.isEmpty()) Spacer(Modifier.width(16.dp))
        else PlikoIconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, stringResource(R.string.clear), tint = colors.textSecondary) }
    }
}

/** An icon on a light tile of its own colour. */
@Composable
internal fun TintedIcon(icon: ImageVector, color: Color) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = color, modifier = Modifier.size(23.dp))
    }
}

/** The option picked in the search: its row scrolls into view and lights up once. */
private class SettingsTarget(val id: Int) {
    val focus = FocusRequester()
    var shown = false
}

private val LocalSettingsTarget = compositionLocalOf<SettingsTarget?> { null }

/** Marks the row of option [id], so the search can point at it. */
@Composable
internal fun Modifier.option(@StringRes id: Int): Modifier {
    val target = LocalSettingsTarget.current?.takeIf { it.id == id } ?: return this
    val requester = remember { BringIntoViewRequester() }
    val light = remember { Animatable(0f) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val room = with(LocalDensity.current) { 120.dp.toPx() }
    val accent = Pliko.colors.accent
    LaunchedEffect(Unit) {
        if (target.shown) return@LaunchedEffect
        target.shown = true
        delay(350) // the screen slides in first
        requester.bringIntoView(Rect(0f, 0f, size.width.toFloat(), size.height + room))
        light.animateTo(0.22f, tween(250))
        delay(600)
        light.animateTo(0f, tween(900))
    }
    return this.focusRequester(target.focus).bringIntoViewRequester(requester).onSizeChanged { size = it }
        .drawWithContent {
            drawContent()
            if (light.value > 0f) drawRect(accent, alpha = light.value)
        }
}

/**
 * On a TV the list goes back to its top when the remote reaches the top bar. Otherwise Down has nowhere to go from
 * the back button: the first item is scrolled away above it.
 */
@Composable
private fun Modifier.scrollsUpOnTv(scroll: ScrollState): Modifier {
    if (!app.pliko.ui.tv.LocalTv.current) return this
    val scope = rememberCoroutineScope()
    return onFocusChanged { if (it.hasFocus) scope.launch { scroll.scrollTo(0) } }
}

/** One section of Settings; [target] is the option found by the search. */
@Composable
fun SettingsSectionScreen(section: SettingsSection, target: Int?) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val s by container.settings.flow.collectAsState(initial = container.settings.current)
    val found = rememberRetained("target") { SettingsTarget(target ?: 0) }.takeIf { target != null }
    val scroll = rememberScrollState()
    GlassScaffold(top = { Box(Modifier.scrollsUpOnTv(scroll)) { TopRow(Icons.AutoMirrored.Filled.ArrowBack, { navigator.pop() }, stringResource(section.title)) } }) { insets ->
        CompositionLocalProvider(LocalSettingsTarget provides found) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).navigationBarsPadding().padding(insets).padding(top = CARD_GAP)
                    .focusFirstOnTv(preferred = found?.let { { it.focus } }).testTag("settings_page_${section.name}"),
            ) {
                SectionContent(section, s)
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun ColumnScope.SectionContent(section: SettingsSection, s: app.pliko.data.Settings) = when (section) {
    SettingsSection.APPEARANCE -> AppearanceSection(s)
    SettingsSection.ANIMATIONS -> AnimationsSection(s)
    SettingsSection.FILES -> FilesSection(s)
    SettingsSection.PLAYERS -> PlayersSection(s)
    SettingsSection.ACCESS -> AccessSection(s)
    SettingsSection.BATTERY -> BatterySection(s)
    SettingsSection.UPDATES -> UpdatesSection(s)
    SettingsSection.ABOUT -> AboutSection(s)
}
