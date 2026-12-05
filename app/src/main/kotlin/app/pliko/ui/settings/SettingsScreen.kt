package app.pliko.ui.settings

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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.pliko.data.GithubRelease
import app.pliko.data.Settings
import app.pliko.data.ThemeMode
import app.pliko.data.UpdateResult
import app.pliko.ui.LocalNavigator
import app.pliko.ui.browser.TopRow
import app.pliko.ui.components.CardGroup
import app.pliko.ui.components.ListRow
import app.pliko.ui.components.SectionHeader
import app.pliko.ui.theme.AccentPalette
import app.pliko.ui.theme.Pliko
import app.pliko.ui.update.UpdateDialog
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val container = (context.applicationContext as PlikoApplication).container
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val s by container.settings.flow.collectAsState(initial = Settings())
    var checking by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<GithubRelease?>(null) }
    var showCustom by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Pliko.colors.background).statusBarsPadding()) {
        TopRow(Icons.AutoMirrored.Filled.ArrowBack, { navigator.pop() }, stringResource(R.string.settings))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            CardGroup {
                SwitchRow(stringResource(R.string.show_hidden), s.showHidden, divider = true) { v -> scope.launch { container.settings.setShowHidden(v) } }
                SwitchRow(stringResource(R.string.show_safe_shortcut), s.showSafeShortcut) { v -> scope.launch { container.settings.setShowSafeShortcut(v) } }
            }

            SectionHeader(stringResource(R.string.appearance))
            CardGroup {
                Column(Modifier.padding(20.dp)) {
                    Text(stringResource(R.string.accent_color), color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(14.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        AccentPalette.forEach { c ->
                            ColorDot(c, selected = c.toArgb() == s.accentArgb) { scope.launch { container.settings.setAccent(c.toArgb()) } }
                        }
                        val isCustom = AccentPalette.none { it.toArgb() == s.accentArgb }
                        Box(
                            Modifier.size(40.dp).clip(CircleShape)
                                .background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
                                .border(if (isCustom) 3.dp else 0.dp, Pliko.colors.text, CircleShape)
                                .clickable { showCustom = !showCustom },
                        )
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
                Column(Modifier.padding(20.dp)) {
                    Text(stringResource(R.string.theme), color = Pliko.colors.text, style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(ThemeMode.SYSTEM to R.string.theme_system, ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark).forEach { (mode, label) ->
                            val sel = s.themeMode == mode
                            Text(
                                stringResource(label),
                                color = if (sel) Pliko.colors.onAccent else Pliko.colors.text,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (sel) Pliko.colors.accent else Pliko.colors.search)
                                    .clickable { scope.launch { container.settings.setTheme(mode) } }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }

            SectionHeader(stringResource(R.string.advanced_access))
            CardGroup {
                val soon = { Toast.makeText(context, R.string.soon_toast, Toast.LENGTH_SHORT).show() }
                ListRow(stringResource(R.string.shizuku), soon, subtitle = stringResource(R.string.shizuku_desc) + " · " + stringResource(R.string.soon), showDivider = true)
                ListRow(stringResource(R.string.root_access), soon, subtitle = stringResource(R.string.root_desc) + " · " + stringResource(R.string.soon))
            }

            SectionHeader(stringResource(R.string.updates))
            CardGroup {
                ListRow(
                    title = stringResource(R.string.check_updates),
                    subtitle = if (checking) stringResource(R.string.update_checking) else null,
                    onClick = {
                        if (checking) return@ListRow
                        checking = true
                        scope.launch {
                            when (val r = container.updates.check()) {
                                is UpdateResult.Available -> release = r.release
                                UpdateResult.UpToDate -> Toast.makeText(context, R.string.update_latest, Toast.LENGTH_SHORT).show()
                                is UpdateResult.Error -> Toast.makeText(context, context.getString(R.string.update_error) + " (" + r.message + ")", Toast.LENGTH_LONG).show()
                            }
                            checking = false
                        }
                    },
                    showDivider = true,
                )
                SwitchRow(stringResource(R.string.auto_check_updates), s.autoCheckUpdates) { v -> scope.launch { container.settings.setAutoCheckUpdates(v) } }
            }

            Spacer(Modifier.height(12.dp))
            CardGroup {
                ListRow(stringResource(R.string.version), {}, subtitle = BuildConfig.VERSION_NAME, trailing = null, showDivider = true, enabled = true)
                ListRow(stringResource(R.string.open_github), onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${BuildConfig.GITHUB_REPO}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }, subtitle = stringResource(R.string.about_text))
            }
            Spacer(Modifier.height(32.dp))
        }
    }
    release?.let { UpdateDialog(it) { release = null } }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, divider: Boolean = false, onChange: (Boolean) -> Unit) {
    ListRow(
        title = title,
        onClick = { onChange(!checked) },
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onChange,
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
