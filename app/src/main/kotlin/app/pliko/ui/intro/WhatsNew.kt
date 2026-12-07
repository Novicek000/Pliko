package app.pliko.ui.intro

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pliko.BuildConfig
import app.pliko.R
import app.pliko.core.update.Changelog
import app.pliko.core.update.Versions
import app.pliko.ui.theme.Pliko
import kotlinx.coroutines.delay

data class ReleaseNotes(val version: String, val blocks: List<Changelog.Block>)

object ReleaseNotesRepository {
    fun available(context: Context): List<String> =
        runCatching { context.assets.list("changelog")?.toList().orEmpty() }.getOrDefault(emptyList())
            .filter { it.endsWith(".md") }.map { it.removeSuffix(".md") }
            .filter { it.substringAfterLast('.').all(Char::isDigit) } // skip translations like 2.2.0.en

    /**
     * "2.2.0.md" is Polish; "2.2.0.en.md" etc. are translations. A Polish UI reads the Polish file,
     * other languages their own file, then English, then Polish.
     */
    fun load(context: Context, version: String): ReleaseNotes? {
        val lang = context.resources.configuration.locales[0]?.language.orEmpty()
        val names = if (lang == "pl") listOf("$version.md") else listOf("$version.$lang.md", "$version.en.md", "$version.md")
        for (name in names) {
            val text = runCatching { context.assets.open("changelog/$name").bufferedReader().use { it.readText() } }.getOrNull()
            if (text != null) return ReleaseNotes(version, Changelog.parse(text))
        }
        return null
    }

    /** Notes to show after an update; empty when there is nothing new. */
    fun sinceLastSeen(context: Context, lastSeen: String?): List<ReleaseNotes> =
        Changelog.versionsToShow(available(context), lastSeen, BuildConfig.VERSION_NAME).mapNotNull { load(context, it) }

    fun current(context: Context): List<ReleaseNotes> {
        val all = available(context).sortedWith { a, b -> Versions.compare(b, a) }
        val current = all.firstOrNull { Versions.compare(it, BuildConfig.VERSION_NAME) <= 0 } ?: return emptyList()
        return listOfNotNull(load(context, current))
    }
}

private sealed interface NoteRow {
    data class Header(val version: String) : NoteRow
    data class Item(val block: Changelog.Block) : NoteRow
}

/** Full-screen "What's new" with an animated header and items that slide in one after another. */
@Composable
fun WhatsNewScreen(notes: List<ReleaseNotes>, celebrate: Boolean = false, onClose: () -> Unit) {
    val colors = Pliko.colors
    val logo = remember { Animatable(0f) }
    LaunchedEffect(Unit) { logo.animateTo(1f, tween(900, easing = LinearEasing)) }
    val rows = remember(notes) {
        notes.flatMap { n -> (if (notes.size > 1) listOf(NoteRow.Header(n.version)) else emptyList()) + n.blocks.map { NoteRow.Item(it) } }
    }
    val version = notes.firstOrNull()?.version ?: BuildConfig.VERSION_NAME.substringBefore('-')

    Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.TopCenter) {
    // Full-width glow; right after an update fireworks go off behind everything.
    Box(Modifier.fillMaxWidth().height(380.dp).background(Brush.verticalGradient(listOf(colors.accent.copy(alpha = 0.20f), colors.background))))
    if (celebrate) Fireworks(Modifier.fillMaxSize())
    Column(Modifier.widthIn(max = 680.dp).fillMaxSize().testTag("whats_new")) {
        Box(
            Modifier.fillMaxWidth()
                .statusBarsPadding().padding(top = 28.dp, bottom = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                AnimatedLogo(logo.value, Modifier.size(96.dp))
                Spacer(Modifier.height(14.dp))
                val t = ((logo.value - 0.4f) / 0.6f).coerceIn(0f, 1f)
                Text(
                    stringResource(R.string.whats_new_title),
                    color = colors.text, fontSize = 28.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.graphicsLayer { alpha = t; translationY = 20.dp.toPx() * (1 - t) },
                )
                Text(
                    stringResource(R.string.whats_new_version, version),
                    color = colors.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 4.dp).clip(CircleShape).background(colors.accent.copy(alpha = 0.12f))
                        .padding(horizontal = 14.dp, vertical = 5.dp)
                        .graphicsLayer { alpha = t },
                )
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 22.dp)) {
            items(rows.size) { index ->
                val anim = remember { Animatable(0f) }
                LaunchedEffect(Unit) {
                    delay(250L + 55L * index.coerceAtMost(12))
                    anim.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
                }
                Box(Modifier.graphicsLayer { alpha = anim.value; translationY = 28.dp.toPx() * (1 - anim.value) }) {
                    when (val r = rows[index]) {
                        is NoteRow.Header -> Text(
                            stringResource(R.string.whats_new_version, r.version), color = colors.textSecondary, fontSize = 13.sp,
                            modifier = Modifier.padding(top = 18.dp, bottom = 4.dp),
                        )
                        is NoteRow.Item -> NoteBlock(r.block)
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
        Button(
            onClick = onClose,
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 22.dp, vertical = 14.dp).height(52.dp),
        ) { Text(stringResource(R.string.whats_new_close), fontSize = 16.sp) }
    }
    }
}

@Composable
internal fun NoteBlock(block: Changelog.Block) {
    val colors = Pliko.colors
    val text = buildAnnotatedString {
        Changelog.spans(block.text).forEach { s ->
            if (s.bold) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(s.text) } else append(s.text)
        }
    }
    when (block) {
        is Changelog.Heading -> Text(block.text, color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
        is Changelog.Paragraph -> Text(text, color = colors.textSecondary, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(vertical = 6.dp))
        is Changelog.Bullet -> Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(colors.card).padding(14.dp),
        ) {
            Box(Modifier.padding(top = 7.dp).size(8.dp).clip(CircleShape).background(colors.accent))
            Spacer(Modifier.width(12.dp))
            Text(text, color = colors.text, fontSize = 15.sp, lineHeight = 21.sp)
        }
    }
}
