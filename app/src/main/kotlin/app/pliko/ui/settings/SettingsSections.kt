package app.pliko.ui.settings

import app.pliko.ui.theme.GlassMode
import app.pliko.ui.theme.backdropSource
import app.pliko.ui.theme.glass
import app.pliko.ui.tv.remoteSlider
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import kotlin.math.roundToInt
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pliko.BuildConfig
import app.pliko.PlikoApplication
import app.pliko.R
import app.pliko.data.GithubToken
import app.pliko.data.Settings
import app.pliko.data.ThemeMode
import app.pliko.data.UpdateResult
import app.pliko.ui.LocalNavigator
import app.pliko.ui.Screen
import app.pliko.root.RootShell
import app.pliko.shizuku.ShizukuState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.pliko.ui.components.CardGroup
import app.pliko.ui.components.ListRow
import app.pliko.ui.theme.AccentPalette
import app.pliko.ui.theme.Pliko
import app.pliko.ui.update.GithubTokenDialog
import app.pliko.ui.update.UpdateDialog
import kotlinx.coroutines.launch

@Composable
internal fun AppearanceSection(s: Settings) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    val navigator = LocalNavigator.current
    var showCustom by remember { mutableStateOf(false) }
    CardGroup {
        Column(Modifier.option(R.string.theme).padding(20.dp)) {
            Text(stringResource(R.string.theme), color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(10.dp))
            app.pliko.ui.components.EqualPills(
                listOf(
                    ThemeMode.SYSTEM to stringResource(R.string.theme_system), ThemeMode.LIGHT to stringResource(R.string.theme_light),
                    ThemeMode.DARK to stringResource(R.string.theme_dark),
                ),
                s.themeMode, { mode -> scope.launch { container.settings.setTheme(mode) } },
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    CardGroup {
        Column(Modifier.option(R.string.accent_color).padding(20.dp)) {
            Text(stringResource(R.string.accent_color), color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(14.dp))
            val isCustom = AccentPalette.none { it.toArgb() == s.accentArgb }
            val dots: List<@Composable () -> Unit> = AccentPalette.map { c ->
                @Composable { ColorDot(c, selected = c.toArgb() == s.accentArgb) { scope.launch { container.settings.setAccent(c.toArgb()) } } }
            } + listOf(@Composable {
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
                        .border(if (isCustom) 3.dp else 0.dp, Pliko.colors.text, CircleShape)
                        .clickable { showCustom = !showCustom },
                )
            })
            // Evenly spread over the full width: as many per row as fit, rows aligned in columns.
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                val perRow = ((maxWidth + 12.dp) / (40.dp + 12.dp)).toInt().coerceIn(1, dots.size)
                val rows = (dots.size + perRow - 1) / perRow
                val columns = (dots.size + rows - 1) / rows
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    dots.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            row.forEach { it() }
                            repeat(columns - row.size) { Spacer(Modifier.size(40.dp)) }
                        }
                    }
                }
            }
            if (showCustom) {
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.custom_color), color = Pliko.colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
                val hsv = remember(s.accentArgb) {
                    FloatArray(3).also { android.graphics.Color.colorToHSV(s.accentArgb, it) }
                }
                var hue by remember(s.accentArgb) { mutableStateOf(hsv[0]) }
                Slider(
                    value = hue,
                    onValueChange = { hue = it },
                    onValueChangeFinished = {
                        val argb = android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.82f, 0.92f))
                        scope.launch { container.settings.setAccent(argb) }
                    },
                    valueRange = 0f..360f,
                    modifier = Modifier.remoteSlider(hue, 0f..360f, 35, { hue = it }) {
                        val argb = android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.82f, 0.92f))
                        scope.launch { container.settings.setAccent(argb) }
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.82f, 0.92f))),
                        activeTrackColor = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.82f, 0.92f))),
                    ),
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    CardGroup {
        ListRow(
            title = stringResource(R.string.language),
            subtitle = app.pliko.i18n.AppLanguage.currentName(context) ?: stringResource(R.string.language_system),
            onClick = { navigator.push(Screen.Language) },
            modifier = Modifier.option(R.string.language).testTag("settings_language"),
        )
    }
    Spacer(Modifier.height(12.dp))
    CardGroup {
        SwitchRow(stringResource(R.string.seasonal_themes), s.seasonalThemes, subtitle = stringResource(R.string.seasonal_themes_desc), modifier = Modifier.option(R.string.seasonal_themes)) { v ->
            scope.launch { container.settings.setSeasonalThemes(v) }
        }
    }
    if (app.pliko.ui.theme.blurSupported) {
        Spacer(Modifier.height(12.dp))
            CardGroup { BlurSettings(s, { v -> scope.launch { container.settings.setBlur(v) } }, { v -> scope.launch { container.settings.setBlurStrength(v) } }) }
    }
    Spacer(Modifier.height(12.dp))
    CardGroup {
        // One APK for phones and TVs: on by itself on a TV; a row (not only the switch), so OK on a remote
        // reaches it even while the phone interface is shown.
        val tvOn = app.pliko.ui.tv.LocalTv.current
        val detected = remember { app.pliko.ui.tv.Tv.detected(context) }
        SwitchRow(
            stringResource(R.string.tv_interface), tvOn, modifier = Modifier.option(R.string.tv_interface).testTag("settings_tv"),
            subtitle = stringResource(
                when {
                    s.tvInterface == null && detected -> R.string.tv_interface_auto_on
                    s.tvInterface == null -> R.string.tv_interface_auto_off
                    tvOn -> R.string.tv_interface_manual_on
                    else -> R.string.tv_interface_manual_off
                },
            ),
        ) { v -> scope.launch { container.settings.setTvInterface(if (v == detected) null else v) } }
    }
}

@Composable
internal fun AnimationsSection(s: Settings) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    CardGroup {
        SwitchRow(stringResource(R.string.anim_enabled), s.animationsEnabled, divider = s.animationsEnabled, modifier = Modifier.option(R.string.anim_enabled)) { v ->
            scope.launch { container.settings.setAnimationsEnabled(v) }
        }
        if (s.animationsEnabled) AnimationSettings(s) { style, speed ->
            scope.launch {
                if (style != null) container.settings.setAnimationStyle(style)
                if (speed != null) container.settings.setAnimationSpeed(speed)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    CardGroup {
        SwitchRow(stringResource(R.string.intro_every_launch), s.introEveryLaunch, subtitle = stringResource(R.string.intro_every_launch_desc), modifier = Modifier.option(R.string.intro_every_launch)) { v ->
            scope.launch { container.settings.setIntroEveryLaunch(v) }
        }
    }
}

@Composable
internal fun FilesSection(s: Settings) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    CardGroup {
        SwitchRow(stringResource(R.string.show_hidden), s.showHidden, divider = true, modifier = Modifier.option(R.string.show_hidden)) { v -> scope.launch { container.settings.setShowHidden(v) } }
        SwitchRow(stringResource(R.string.show_safe_shortcut), s.showSafeShortcut, modifier = Modifier.option(R.string.show_safe_shortcut)) { v -> scope.launch { container.settings.setShowSafeShortcut(v) } }
    }
    Spacer(Modifier.height(12.dp))
    CardGroup {
        SwitchRow(stringResource(R.string.trash_setting), s.trashEnabled, divider = s.trashEnabled, modifier = Modifier.option(R.string.trash_setting)) { v -> scope.launch { container.settings.setTrashEnabled(v) } }
        if (s.trashEnabled) {
            // How long deleted items are kept: a slider over 1, 2, 7, 15, 30, 60, 90 days.
            val dayOptions = remember { listOf(1, 2, 7, 15, 30, 60, 90) }
            var dayIndex by remember(s.trashDays) {
                mutableStateOf(dayOptions.indexOf(s.trashDays).takeIf { it >= 0 } ?: dayOptions.indexOf(30))
            }
            androidx.compose.foundation.layout.Column(Modifier.padding(top = 12.dp, bottom = 4.dp)) {
                androidx.compose.foundation.layout.Row(
                    Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.trash_days_title), color = Pliko.colors.text,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        app.pliko.util.Format.days(context, dayOptions[dayIndex]), color = Pliko.colors.accent,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.testTag("trash_days_value"),
                    )
                }
                androidx.compose.material3.Slider(
                    value = dayIndex.toFloat(),
                    onValueChange = { dayIndex = it.roundToInt().coerceIn(0, dayOptions.lastIndex) },
                    onValueChangeFinished = { scope.launch { container.settings.setTrashDays(dayOptions[dayIndex]) } },
                    valueRange = 0f..dayOptions.lastIndex.toFloat(),
                    steps = dayOptions.size - 2,
                    colors = androidx.compose.material3.SliderDefaults.colors(
                        thumbColor = Pliko.colors.accent, activeTrackColor = Pliko.colors.accent,
                        inactiveTrackColor = Pliko.colors.search,
                        activeTickColor = Pliko.colors.onAccent.copy(alpha = 0.6f), inactiveTickColor = Pliko.colors.textSecondary.copy(alpha = 0.5f),
                    ),
                    modifier = Modifier.padding(horizontal = 14.dp)
                        .remoteSlider(dayIndex.toFloat(), 0f..dayOptions.lastIndex.toFloat(), dayOptions.size - 2, { dayIndex = it.roundToInt().coerceIn(0, dayOptions.lastIndex) }) {
                            scope.launch { container.settings.setTrashDays(dayOptions[dayIndex]) }
                        }.testTag("trash_days"),
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    CardGroup {
        SwitchRow(stringResource(R.string.transfer_notifications), s.transferNotifications, divider = true, subtitle = stringResource(R.string.transfer_notifications_desc), modifier = Modifier.option(R.string.transfer_notifications)) { v ->
            scope.launch { container.settings.setTransferNotifications(v) }
        }
        var cacheSize by remember { mutableStateOf<Long?>(null) }
        var clearing by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            cacheSize = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.pliko.cache.AppCache.size(context) }
        }
        ListRow(
            modifier = Modifier.option(R.string.cache_clear),
            title = stringResource(R.string.cache_clear),
            subtitle = (cacheSize?.let { app.pliko.util.Format.size(it) + " · " } ?: "") + stringResource(R.string.cache_auto_desc),
            onClick = {
                if (clearing) return@ListRow
                clearing = true
                scope.launch {
                    val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.pliko.cache.AppCache.clearAll(context) }
                    cacheSize = r.remainingBytes
                    clearing = false
                    app.pliko.util.MainToast.makeText(context, context.getString(R.string.cache_cleared, app.pliko.util.Format.size(r.freedBytes)), android.widget.Toast.LENGTH_SHORT).show()
                }
            },
            trailing = null,
        )
    }
}

@Composable
internal fun PlayersSection(s: Settings) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    CardGroup {
        PlayerChoiceRow(Icons.Default.Image, stringResource(R.string.players_images), s.builtInImages, "player_choice_images", divider = true, modifier = Modifier.option(R.string.players_images)) { v ->
            scope.launch { container.settings.setBuiltInImages(v) }
        }
        PlayerChoiceRow(Icons.Default.Movie, stringResource(R.string.players_video), s.builtInVideo, "player_choice_video", divider = true, modifier = Modifier.option(R.string.players_video)) { v ->
            scope.launch { container.settings.setBuiltInVideo(v) }
        }
        PlayerChoiceRow(Icons.Default.MusicNote, stringResource(R.string.players_audio), s.builtInAudio, "player_choice_audio", modifier = Modifier.option(R.string.players_audio)) { v ->
            scope.launch { container.settings.setBuiltInAudio(v) }
        }
    }
}

/**
 * A switch that needs Shizuku. Turning it on asks Shizuku for permission (or opens Shizuku when it isn't running);
 * [set] is called as soon as the permission arrives. Returns whether that is still awaited, and the switch's action.
 */
@Composable
private fun rememberShizukuSwitch(set: suspend (Boolean) -> Unit): Pair<Boolean, (Boolean) -> Unit> {
    val context = LocalContext.current
    val shizuku = (context.applicationContext as PlikoApplication).container.shizuku
    val scope = rememberCoroutineScope()
    val state by shizuku.state.collectAsState()
    var pending by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { shizuku.refresh() }
    LaunchedEffect(state, pending) {
        if (pending && state == ShizukuState.READY) {
            set(true)
            pending = false
        } else if (pending && state == ShizukuState.NO_PERMISSION) {
            shizuku.requestPermission()
        }
    }
    return pending to { v ->
        if (!v) {
            pending = false
            scope.launch { set(false) }
        } else {
            shizuku.refresh()
            when (shizuku.state.value) {
                ShizukuState.READY -> scope.launch { set(true) }
                ShizukuState.NO_PERMISSION -> { pending = true; shizuku.requestPermission() }
                ShizukuState.NOT_INSTALLED, ShizukuState.NOT_RUNNING -> {
                    pending = true
                    app.pliko.util.MainToast.makeText(context, R.string.shizuku_start_first, android.widget.Toast.LENGTH_LONG).show()
                    shizuku.openShizukuApp()
                }
            }
        }
    }
}

@Composable
internal fun AccessSection(s: Settings) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    val shizukuState by container.shizuku.state.collectAsState()
    CardGroup {
        val (shizukuPending, toggleShizuku) = rememberShizukuSwitch { container.settings.setUseShizuku(it) }
        val shizukuOn = (s.useShizuku && shizukuState == ShizukuState.READY) || shizukuPending
        ListRow(
            modifier = Modifier.option(R.string.shizuku),
            title = stringResource(R.string.shizuku),
            subtitle = stringResource(R.string.shizuku_desc) + "\n" + stringResource(
                when (shizukuState) {
                    ShizukuState.NOT_INSTALLED -> R.string.shizuku_not_installed
                    ShizukuState.NOT_RUNNING -> R.string.shizuku_not_running
                    ShizukuState.NO_PERMISSION -> R.string.shizuku_no_permission
                    ShizukuState.READY -> R.string.shizuku_ready
                },
            ),
            onClick = { toggleShizuku(!shizukuOn) },
            trailing = {
                Switch(
                    checked = shizukuOn,
                    // TV: the whole row is the button (OK toggles); a second focus stop on the switch is just in the way.
                    onCheckedChange = if (app.pliko.ui.tv.LocalTv.current) null else toggleShizuku,
                    colors = SwitchDefaults.colors(checkedTrackColor = Pliko.colors.accent, checkedThumbColor = Color.White),
                    modifier = Modifier.testTag("shizuku_switch"),
                )
            },
            showDivider = true,
        )
        var checkingRoot by remember { mutableStateOf(false) }
        val toggleRoot: (Boolean) -> Unit = { v ->
            if (!v) {
                scope.launch { container.settings.setRootEnabled(false) }
            } else if (!checkingRoot) {
                checkingRoot = true
                scope.launch {
                    // Waits for the root manager's prompt (up to a minute).
                    val ok = withContext(Dispatchers.IO) { RootShell.available(force = true) }
                    checkingRoot = false
                    if (ok) container.settings.setRootEnabled(true)
                    else app.pliko.util.MainToast.makeText(
                        context,
                        context.getString(R.string.root_unavailable) + (RootShell.lastError?.let { "\n$it" } ?: ""),
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
        ListRow(
            modifier = Modifier.option(R.string.root_access),
            title = stringResource(R.string.root_access),
            subtitle = stringResource(R.string.root_desc) + if (checkingRoot) " · " + stringResource(R.string.root_checking) else "",
            onClick = { toggleRoot(!s.rootEnabled) },
            trailing = {
                Switch(
                    checked = s.rootEnabled || checkingRoot,
                    // TV: the whole row is the button (OK toggles); a second focus stop on the switch is just in the way.
                    onCheckedChange = if (app.pliko.ui.tv.LocalTv.current) null else toggleRoot,
                    colors = SwitchDefaults.colors(checkedTrackColor = Pliko.colors.accent, checkedThumbColor = Color.White),
                    modifier = Modifier.testTag("root_switch"),
                )
            },
        )
    }
}

@Composable
internal fun BatterySection(s: Settings) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    CardGroup {
        SwitchRow(stringResource(R.string.server_power_saving), s.serverPowerSaving, divider = true, subtitle = stringResource(R.string.server_power_saving_desc), modifier = Modifier.option(R.string.server_power_saving)) { v ->
            scope.launch { container.settings.setServerPowerSaving(v) }
        }
        SwitchRow(stringResource(R.string.web_auto_off), s.webAutoOff, divider = true, subtitle = stringResource(R.string.web_auto_off_desc), modifier = Modifier.option(R.string.web_auto_off)) { v ->
            scope.launch { container.settings.setWebAutoOff(v) }
        }
        SwitchRow(stringResource(R.string.sync_only_charging), s.syncOnlyCharging, subtitle = stringResource(R.string.sync_only_charging_desc), modifier = Modifier.option(R.string.sync_only_charging)) { v ->
            scope.launch { container.settings.setSyncOnlyCharging(v) }
        }
    }
}

@Composable
internal fun UpdatesSection(s: Settings) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<UpdateResult.Available?>(null) }
    // Open token dialog; true when GitHub has just refused a check because of too many requests.
    var tokenDialog by remember { mutableStateOf<Boolean?>(null) }
    val tokenState by container.updates.token.state.collectAsState()

    fun checkNow() {
        if (checking) return
        checking = true
        scope.launch {
            when (val r = container.updates.check()) {
                is UpdateResult.Available -> release = r
                UpdateResult.UpToDate -> app.pliko.util.MainToast.makeText(context, R.string.update_latest, android.widget.Toast.LENGTH_SHORT).show()
                is UpdateResult.Error ->
                    if (r.limited && container.updates.token.state.value != GithubToken.State.ACTIVE) tokenDialog = true
                    else app.pliko.util.MainToast.makeText(context, context.getString(R.string.update_error) + " (" + r.message + ")", android.widget.Toast.LENGTH_LONG).show()
            }
            checking = false
        }
    }

    CardGroup {
        ListRow(
            title = stringResource(R.string.check_updates),
            subtitle = if (checking) stringResource(R.string.update_checking) else null,
            onClick = { checkNow() },
            showDivider = true,
            modifier = Modifier.option(R.string.check_updates).testTag("check_updates"),
        )
        SwitchRow(stringResource(R.string.auto_check_updates), s.autoCheckUpdates, divider = s.autoCheckUpdates, modifier = Modifier.option(R.string.auto_check_updates)) { v -> scope.launch { container.settings.setAutoCheckUpdates(v) } }
        if (s.autoCheckUpdates) {
            // How often the automatic check may run: 12 h, daily, 2 days, 5 days, weekly, 2 weeks.
            val hourOptions = app.pliko.data.UpdateChecker.INTERVAL_HOURS
            val intervalLabels = listOf(
                R.string.update_every_12h, R.string.update_every_day, R.string.update_every_2d,
                R.string.update_every_5d, R.string.update_every_week, R.string.update_every_2w,
            )
            var intervalIndex by remember(s.updateIntervalHours) {
                mutableStateOf(hourOptions.indexOf(s.updateIntervalHours).takeIf { it >= 0 } ?: hourOptions.indexOf(app.pliko.data.UpdateChecker.DEFAULT_INTERVAL_HOURS))
            }
            androidx.compose.foundation.layout.Column(Modifier.padding(top = 12.dp, bottom = 4.dp)) {
                androidx.compose.foundation.layout.Row(
                    Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.update_interval_title), color = Pliko.colors.text,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(intervalLabels[intervalIndex]), color = Pliko.colors.accent,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.testTag("update_interval_value"),
                    )
                }
                androidx.compose.material3.Slider(
                    value = intervalIndex.toFloat(),
                    onValueChange = { intervalIndex = it.roundToInt().coerceIn(0, hourOptions.lastIndex) },
                    onValueChangeFinished = { scope.launch { container.settings.setUpdateIntervalHours(hourOptions[intervalIndex]) } },
                    valueRange = 0f..hourOptions.lastIndex.toFloat(),
                    steps = hourOptions.size - 2,
                    colors = androidx.compose.material3.SliderDefaults.colors(
                        thumbColor = Pliko.colors.accent, activeTrackColor = Pliko.colors.accent,
                        inactiveTrackColor = Pliko.colors.search,
                        activeTickColor = Pliko.colors.onAccent.copy(alpha = 0.6f), inactiveTickColor = Pliko.colors.textSecondary.copy(alpha = 0.5f),
                    ),
                    modifier = Modifier.padding(horizontal = 14.dp)
                        .remoteSlider(intervalIndex.toFloat(), 0f..hourOptions.lastIndex.toFloat(), hourOptions.size - 2, { intervalIndex = it.roundToInt().coerceIn(0, hourOptions.lastIndex) }) {
                            scope.launch { container.settings.setUpdateIntervalHours(hourOptions[intervalIndex]) }
                        }.testTag("update_interval"),
                )
            }
            val shizukuState by container.shizuku.state.collectAsState()
            val (shizukuPending, toggleSilent) = rememberShizukuSwitch { container.settings.setSilentUpdates(it) }
            val waiting = s.silentUpdates && shizukuState != ShizukuState.READY
            SwitchRow(
                stringResource(R.string.silent_updates), s.silentUpdates || shizukuPending,
                subtitle = stringResource(R.string.silent_updates_desc) + if (waiting) "\n" + stringResource(R.string.silent_updates_waiting) else "",
                modifier = Modifier.option(R.string.silent_updates).testTag("silent_updates"), onChange = toggleSilent,
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    CardGroup {
        ListRow(
            title = stringResource(R.string.github_token),
            subtitle = stringResource(
                when (tokenState) {
                    GithubToken.State.NONE -> R.string.github_token_desc
                    GithubToken.State.ACTIVE -> R.string.github_token_on
                    GithubToken.State.REJECTED -> R.string.github_token_dead
                },
            ),
            leading = { TintedIcon(Icons.Default.Key, Pliko.colors.accent) },
            onClick = { tokenDialog = false },
            modifier = Modifier.option(R.string.github_token).testTag("github_token_row"),
        )
    }
    release?.let { UpdateDialog(it) { release = null } }
    tokenDialog?.let { limited ->
        GithubTokenDialog(container.updates, limited, onSaved = { if (limited) checkNow() }) { tokenDialog = null }
    }
}

@Composable
internal fun AboutSection(s: Settings) {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val scope = rememberCoroutineScope()
    val navigator = LocalNavigator.current
    var versionTaps by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(Unit) { app.pliko.ui.home.SeasonState.refresh(context) }
    CardGroup {
        ListRow(
            stringResource(R.string.version), { versionTaps++ }, subtitle = BuildConfig.VERSION_NAME, trailing = null, showDivider = true,
            modifier = Modifier.option(R.string.version).testTag("settings_version"),
            onLongClick = {
                // 10 taps, then hold: the seasonal theme test menu for one day.
                if (versionTaps >= 10) {
                    app.pliko.ui.home.SeasonState.unlockTestMenu(context)
                    android.widget.Toast.makeText(context, R.string.season_test_unlocked, android.widget.Toast.LENGTH_SHORT).show()
                }
                versionTaps = 0
            },
        )
        ListRow(stringResource(R.string.whats_new), modifier = Modifier.option(R.string.whats_new), onClick = { navigator.push(Screen.WhatsNew) }, showDivider = true)
        ListRow(stringResource(R.string.open_github), modifier = Modifier.option(R.string.open_github), onClick = {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${BuildConfig.GITHUB_REPO}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, subtitle = stringResource(R.string.about_text))
    }
    if (app.pliko.ui.home.SeasonState.testMenuVisible) {
        Spacer(Modifier.height(12.dp))
        SeasonTestMenu()
    }
}

@Composable
private fun SeasonTestMenu() {
    val context = LocalContext.current
    var forced by remember { mutableStateOf(app.pliko.ui.home.SeasonState.forced(context)) }
    CardGroup(Modifier.testTag("season_test_menu")) {
        Text(
            stringResource(R.string.season_test_title), color = Pliko.colors.text, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp),
        )
        Text(
            stringResource(R.string.season_test_hint), color = Pliko.colors.textSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        app.pliko.ui.components.ChipChoice(
            listOf(
                null to stringResource(R.string.season_auto),
                app.pliko.core.season.Season.SNOW to stringResource(R.string.season_snow),
                app.pliko.core.season.Season.PUMPKINS to stringResource(R.string.season_pumpkins),
                app.pliko.core.season.Season.EGGS to stringResource(R.string.season_eggs),
                app.pliko.core.season.Season.NONE to stringResource(R.string.season_none),
            ),
            selected = forced,
            onSelect = { forced = it; app.pliko.ui.home.SeasonState.force(context, it) },
            modifier = Modifier.padding(bottom = 8.dp),
        )
        Text(
            stringResource(R.string.glass_test_title), color = Pliko.colors.text, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp),
        )
        app.pliko.ui.components.ChipChoice(
            listOf(
                GlassMode.OFF to stringResource(R.string.glass_off),
                GlassMode.LIQUID to stringResource(R.string.glass_liquid),
            ),
            selected = app.pliko.ui.theme.GlassState.test,
            onSelect = { app.pliko.ui.home.SeasonState.setGlass(context, it) },
            modifier = Modifier.padding(bottom = 8.dp).testTag("glass_test"),
        )
        // Only the glass changes the background, so without it there is nothing to turn off.
        if (app.pliko.ui.theme.GlassState.test != GlassMode.OFF) {
            Text(
                stringResource(R.string.glass_wallpaper_title), color = Pliko.colors.text, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp),
            )
            app.pliko.ui.components.ChipChoice(
                listOf(true to stringResource(R.string.glass_wallpaper_on), false to stringResource(R.string.glass_wallpaper_off)),
                selected = app.pliko.ui.theme.GlassState.wallpaper,
                onSelect = { app.pliko.ui.home.SeasonState.setGlassWallpaper(context, it) },
                modifier = Modifier.padding(bottom = 8.dp).testTag("glass_wallpaper"),
            )
        }
    }
}

private fun animationName(style: app.pliko.data.AnimationStyle) = when (style) {
    app.pliko.data.AnimationStyle.FLOW -> R.string.anim_flow
    app.pliko.data.AnimationStyle.SLIDE -> R.string.anim_slide
    app.pliko.data.AnimationStyle.ZOOM -> R.string.anim_zoom
    app.pliko.data.AnimationStyle.LIFT -> R.string.anim_lift
    app.pliko.data.AnimationStyle.CLASSIC -> R.string.anim_classic
}

private fun animationDesc(style: app.pliko.data.AnimationStyle) = when (style) {
    app.pliko.data.AnimationStyle.FLOW -> R.string.anim_flow_desc
    app.pliko.data.AnimationStyle.SLIDE -> R.string.anim_slide_desc
    app.pliko.data.AnimationStyle.ZOOM -> R.string.anim_zoom_desc
    app.pliko.data.AnimationStyle.LIFT -> R.string.anim_lift_desc
    app.pliko.data.AnimationStyle.CLASSIC -> R.string.anim_classic_desc
}

/** Blur on/off, how strong it is, and a preview of it. */
@Composable
private fun BlurSettings(s: Settings, onBlur: (Boolean) -> Unit, onStrength: (Int) -> Unit) {
    val colors = Pliko.colors
    val context = LocalContext.current
    val automatic = remember { app.pliko.ui.theme.blurByDefault(context) }
    val on = s.blur ?: automatic
    SwitchRow(
        stringResource(R.string.blur_effect), on, divider = on, subtitle = stringResource(R.string.blur_effect_desc),
        modifier = Modifier.option(R.string.blur_effect).testTag("settings_blur"), onChange = onBlur,
    )
    if (!on) return
    var strength by remember(s.blurStrength) { mutableStateOf(s.blurStrength) }
    fun step(v: Float) = ((v / 10).roundToInt() * 10).coerceIn(10, 100)
    Column(Modifier.padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.blur_strength), color = colors.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text("$strength%", color = colors.accent, style = MaterialTheme.typography.bodyMedium)
        }
        Slider(
            value = strength.toFloat(),
            // The preview follows the finger; the rest of the app changes once it is let go.
            onValueChange = { strength = step(it) },
            onValueChangeFinished = { onStrength(strength) },
            valueRange = 10f..100f,
            steps = 8,
            colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent),
            modifier = Modifier.remoteSlider(strength.toFloat(), 10f..100f, 8, { strength = step(it) }) { onStrength(strength) }.testTag("blur_strength"),
        )
        Spacer(Modifier.height(8.dp))
        androidx.compose.runtime.CompositionLocalProvider(app.pliko.ui.theme.LocalBlurStrength provides strength) { BlurPreview() }
    }
}

/** A bar over a few colourful files, like at the bottom of a folder. */
@Composable
private fun BlurPreview() {
    val colors = Pliko.colors
    val backdrop = app.pliko.ui.theme.rememberBackdrop()
    Box(Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(14.dp)).testTag("blur_preview")) {
        Box(Modifier.fillMaxSize().backdropSource(backdrop).background(colors.background)) {
            Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                with(app.pliko.ui.theme.CategoryColors) { listOf(photos, audio, apk, videos, root) }.forEach { c ->
                    Column(Modifier.weight(1f)) {
                        Box(Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(10.dp)).background(c))
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.fillMaxWidth(0.8f).height(8.dp).clip(CircleShape).background(colors.text))
                    }
                }
            }
        }
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(62.dp)
                .glass(0.dp, app.pliko.ui.theme.GlassKind.BAR, backdrop, line = Alignment.Top),
        )
    }
}

/** Style chips, a live preview that replays on every change, and the speed slider. */
@Composable
private fun AnimationSettings(s: app.pliko.data.Settings, onChange: (app.pliko.data.AnimationStyle?, Float?) -> Unit) {
    val colors = Pliko.colors
    var speed by remember(s.animationSpeed) { mutableStateOf(s.animationSpeed) }
    val motion = app.pliko.ui.theme.Motion(s.animationStyle, speed, true)
    var replay by remember { mutableStateOf(0) }
    val t = remember { androidx.compose.animation.core.Animatable(1f) }
    var forward by remember { mutableStateOf(true) }
    LaunchedEffect(s.animationStyle, s.animationSpeed, replay) {
        forward = !forward
        t.snapTo(0f)
        t.animateTo(1f, androidx.compose.animation.core.tween(motion.folderDuration(), easing = app.pliko.ui.theme.Motion.Emphasized))
    }
    Column(Modifier.padding(20.dp)) {
        Text(stringResource(R.string.anim_style), color = colors.text, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(10.dp))
        app.pliko.ui.components.EqualPills(
            app.pliko.data.AnimationStyle.entries.map { it to stringResource(animationName(it)) },
            s.animationStyle, { style -> if (style == s.animationStyle) replay++ else onChange(style, null) },
        )
        Spacer(Modifier.height(8.dp))
        Text(stringResource(animationDesc(s.animationStyle)), color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        // Preview: a mini folder list; tap to play again.
        Box(
            Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(14.dp)).background(colors.background)
                .clickable { replay++ }.testTag("anim_preview"),
        ) {
            Column(
                Modifier.fillMaxSize().padding(12.dp).graphicsLayer {
                    with(motion) { folderEnter(t.value, forward, size.width, size.height) }
                },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(3) { i ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(22.dp).clip(RoundedCornerShape(5.dp)).background(if (i == 0) colors.accent else colors.accent.copy(alpha = 0.45f)))
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.height(10.dp).fillMaxWidth(if (i == 1) 0.45f else 0.65f).clip(CircleShape).background(colors.textSecondary.copy(alpha = 0.35f)))
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.anim_speed), color = colors.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.anim_speed_value, java.text.DecimalFormat("0.##", java.text.DecimalFormatSymbols(app.pliko.util.Format.locale)).format(speed)), color = colors.accent, style = MaterialTheme.typography.bodyMedium)
        }
        Slider(
            value = speed,
            onValueChange = { speed = (it * 4).let { v -> kotlin.math.round(v) } / 4f },
            onValueChangeFinished = { onChange(null, speed) },
            valueRange = 0.5f..2f,
            steps = 5,
            colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent),
            modifier = Modifier.remoteSlider(speed, 0.5f..2f, 5, { speed = (it * 4).let { v -> kotlin.math.round(v) } / 4f }) { onChange(null, speed) }.testTag("anim_speed"),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.anim_slower), color = colors.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.anim_faster), color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** "Zdjęcia: [Wbudowana] [Inna aplikacja]" — which app opens a type of media. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerChoiceRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    builtIn: Boolean,
    tag: String,
    divider: Boolean = false,
    modifier: Modifier = Modifier,
    onChange: (Boolean) -> Unit,
) {
    val colors = Pliko.colors
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp).testTag(tag)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = colors.accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Text(title, color = colors.text, style = MaterialTheme.typography.bodyLarge)
        }
        Spacer(Modifier.height(10.dp))
        app.pliko.ui.components.SegmentedSwitch(
            listOf(true to stringResource(R.string.players_builtin), false to stringResource(R.string.players_external)),
            builtIn, onChange, tag = { tag + if (it) "_builtin" else "_external" },
        )
    }
    if (divider) androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 20.dp, end = 20.dp), color = colors.divider)
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, divider: Boolean = false, subtitle: String? = null, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    ListRow(
        modifier = modifier,
        title = title,
        subtitle = subtitle,
        onClick = { onChange(!checked) },
        trailing = {
            Switch(
                checked = checked,
                // TV: the whole row is the button (OK toggles); a second focus stop on the switch is just in the way.
                            onCheckedChange = if (app.pliko.ui.tv.LocalTv.current) null else onChange,
                colors = SwitchDefaults.colors(checkedTrackColor = Pliko.colors.accent, checkedThumbColor = Color.White),
            )
        },
        showDivider = divider,
    )
}

@Composable
private fun ColorDot(color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(color).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Default.Check, null, tint = Color.White)
    }
}
