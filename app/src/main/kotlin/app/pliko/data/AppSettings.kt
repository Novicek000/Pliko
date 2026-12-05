package app.pliko.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.pliko.core.fs.SortField
import app.pliko.core.fs.SortOrder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class Settings(
    val showHidden: Boolean = false,
    val showSafeShortcut: Boolean = true,
    val accentArgb: Int = DEFAULT_ACCENT,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val gridView: Boolean = false,
    val sort: SortOrder = SortOrder(),
    val autoCheckUpdates: Boolean = true,
) {
    companion object {
        const val DEFAULT_ACCENT: Int = 0xFF1A6EF5.toInt()
    }
}

class AppSettings(private val context: Context) {
    private object Keys {
        val showHidden = booleanPreferencesKey("show_hidden")
        val showSafe = booleanPreferencesKey("show_safe_shortcut")
        val accent = intPreferencesKey("accent")
        val theme = stringPreferencesKey("theme")
        val grid = booleanPreferencesKey("grid")
        val sortField = stringPreferencesKey("sort_field")
        val sortAsc = booleanPreferencesKey("sort_asc")
        val autoUpdates = booleanPreferencesKey("auto_updates")
    }

    val flow: Flow<Settings> = context.dataStore.data.map { p ->
        Settings(
            showHidden = p[Keys.showHidden] ?: false,
            showSafeShortcut = p[Keys.showSafe] ?: true,
            accentArgb = p[Keys.accent] ?: Settings.DEFAULT_ACCENT,
            themeMode = p[Keys.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            gridView = p[Keys.grid] ?: false,
            sort = SortOrder(
                field = p[Keys.sortField]?.let { runCatching { SortField.valueOf(it) }.getOrNull() } ?: SortField.NAME,
                ascending = p[Keys.sortAsc] ?: true,
            ),
            autoCheckUpdates = p[Keys.autoUpdates] ?: true,
        )
    }

    suspend fun setShowHidden(v: Boolean) = context.dataStore.edit { it[Keys.showHidden] = v }
    suspend fun setShowSafeShortcut(v: Boolean) = context.dataStore.edit { it[Keys.showSafe] = v }
    suspend fun setAccent(argb: Int) = context.dataStore.edit { it[Keys.accent] = argb }
    suspend fun setTheme(mode: ThemeMode) = context.dataStore.edit { it[Keys.theme] = mode.name }
    suspend fun setGrid(v: Boolean) = context.dataStore.edit { it[Keys.grid] = v }
    suspend fun setSort(order: SortOrder) = context.dataStore.edit {
        it[Keys.sortField] = order.field.name
        it[Keys.sortAsc] = order.ascending
    }
    suspend fun setAutoCheckUpdates(v: Boolean) = context.dataStore.edit { it[Keys.autoUpdates] = v }
}
