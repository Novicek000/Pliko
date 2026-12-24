package app.pliko.ui.settings

import app.pliko.ui.components.GlassScaffold
import app.pliko.ui.tv.focusFirstOnTv
import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pliko.R
import app.pliko.i18n.AppLanguage
import app.pliko.ui.LocalNavigator
import app.pliko.ui.browser.TopRow
import app.pliko.ui.components.CardGroup
import app.pliko.ui.components.ListRow
import app.pliko.ui.theme.Pliko

/** Settings → Language: "System default" plus every language of the app, each in its own name. */
@Composable
fun LanguageScreen() {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    var selected by remember { mutableStateOf(AppLanguage.current(context).substringBefore(',')) }

    fun choose(tag: String) {
        selected = tag
        AppLanguage.set(context, tag, context as? Activity)
    }

    GlassScaffold(top = { TopRow(Icons.AutoMirrored.Filled.ArrowBack, { navigator.pop() }, stringResource(R.string.language)) }) { insets ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(insets).padding(top = app.pliko.ui.components.CARD_GAP).focusFirstOnTv()) {
            CardGroup {
                ListRow(
                    title = stringResource(R.string.language_system),
                    subtitle = stringResource(R.string.language_system_desc),
                    onClick = { choose("") },
                    modifier = Modifier.testTag("language_system"),
                    trailing = { if (selected.isEmpty()) Icon(Icons.Filled.Check, null, tint = Pliko.colors.accent) },
                )
            }
            Spacer(Modifier.height(12.dp))
            CardGroup {
                AppLanguage.SUPPORTED.forEachIndexed { i, (tag, name) ->
                    val isSel = selected.equals(tag, true) ||
                        (selected.isNotEmpty() && '-' !in selected && tag.substringBefore('-').equals(selected, true))
                    ListRow(
                        title = name,
                        onClick = { choose(tag) },
                        modifier = Modifier.testTag("language_$tag"),
                        showDivider = i < AppLanguage.SUPPORTED.lastIndex,
                        trailing = { if (isSel) Icon(Icons.Filled.Check, null, tint = Pliko.colors.accent) },
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
