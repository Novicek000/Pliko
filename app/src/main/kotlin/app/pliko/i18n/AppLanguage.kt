package app.pliko.i18n

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * The app's own UI language (per-app language). Empty tag = follow the phone.
 *
 * Android 13+ keeps the choice itself ([LocaleManager]; it also shows in the system's
 * "App languages" screen). Older versions keep it in our prefs and every context is wrapped
 * with [wrap] in attachBaseContext.
 */
object AppLanguage {
    /** Language tag → its own name (endonym). Order = order in the picker. Keep in sync with res/xml/locales_config.xml. */
    val SUPPORTED: List<Pair<String, String>> = listOf(
        "pl" to "Polski",
        "en" to "English",
        "de" to "Deutsch",
        "fr" to "Français",
        "es" to "Español",
        "pt-BR" to "Português (Brasil)",
        "it" to "Italiano",
        "nl" to "Nederlands",
        "cs" to "Čeština",
        "uk" to "Українська",
        "tr" to "Türkçe",
        "id" to "Bahasa Indonesia",
        "ar" to "العربية",
        "hi" to "हिन्दी",
        "zh-CN" to "中文（简体）",
        "ja" to "日本語",
        "ko" to "한국어",
    )

    private const val PREFS = "language"
    private const val KEY = "tag"

    /** The chosen tag, or "" for the system language. */
    fun current(context: Context): String =
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales?.toLanguageTags().orEmpty()
        } else {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
        }

    /** Name of the chosen language from [SUPPORTED], or null when following the system. */
    fun currentName(context: Context): String? {
        val tag = current(context).substringBefore(',')
        if (tag.isEmpty()) return null
        return SUPPORTED.firstOrNull { it.first.equals(tag, true) }?.second
            ?: SUPPORTED.firstOrNull { it.first.substringBefore('-').equals(tag.substringBefore('-'), true) }?.second
            ?: Locale.forLanguageTag(tag).let { it.getDisplayName(it) }
    }

    /** Sets the language; "" = system. On Android 12 and older the [activity] is recreated. */
    fun set(context: Context, tag: String, activity: Activity? = null) {
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        } else {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, tag).commit()
            val locale = if (tag.isEmpty()) systemLocale() else Locale.forLanguageTag(tag)
            Locale.setDefault(locale)
            @Suppress("DEPRECATION")
            context.applicationContext.resources.apply {
                val c = Configuration(configuration).apply { setLocale(locale) }
                updateConfiguration(c, displayMetrics)
            }
            activity?.recreate()
        }
    }

    private fun systemLocale(): Locale =
        android.content.res.Resources.getSystem().configuration.locales[0] ?: Locale.getDefault()

    /** For attachBaseContext on Android 12 and older; returns [base] unchanged on 13+ or when following the system. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val tag = base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
        if (tag.isEmpty()) return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val c = Configuration(base.resources.configuration).apply { setLocale(locale) }
        return base.createConfigurationContext(c)
    }
}
