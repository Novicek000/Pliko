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

/** Screen and folder transition styles. SLIDE is the default; CLASSIC is the plain fade of earlier versions. */
enum class AnimationStyle { FLOW, SLIDE, ZOOM, LIFT, CLASSIC }

/** File layouts in the browser. LIST and COMPACT are lists, GRID and GALLERY are grids. */
enum class ViewMode {
    LIST, COMPACT, GRID, GALLERY;
    val isGrid: Boolean get() = this == GRID || this == GALLERY
    fun next(): ViewMode = entries[(ordinal + 1) % entries.size]
    companion object {
        /** Item size steps per layout (slider positions 0..MAX_SIZE). */
        const val MAX_SIZE = 4
        const val DEFAULT_SIZE = 2
    }
}

data class Settings(
    val showHidden: Boolean = false,
    val showSafeShortcut: Boolean = true,
    val accentArgb: Int = DEFAULT_ACCENT,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val viewMode: ViewMode = ViewMode.LIST,
    /** Slider position 0..ViewMode.MAX_SIZE for each layout. */
    val viewSizes: Map<ViewMode, Int> = emptyMap(),
    val sort: SortOrder = SortOrder(),
    val autoCheckUpdates: Boolean = true,
    /** Minimum hours between automatic update checks (one of UpdateChecker.INTERVAL_HOURS). */
    val updateIntervalHours: Int = UpdateChecker.DEFAULT_INTERVAL_HOURS,
    /** New versions install themselves through Shizuku while Pliko isn't used. */
    val silentUpdates: Boolean = false,
    val useShizuku: Boolean = false,
    val rootEnabled: Boolean = false,
    val trashEnabled: Boolean = true,
    /** Days before items in "Ostatnio usunięte" are deleted for good. */
    val trashDays: Int = 30,
    val vaultBiometric: Boolean = false,
    val webPort: Int = 8080,
    val ftpPort: Int = 2121,
    val davPort: Int = 8081,
    val ftpEnabled: Boolean = true,
    val davEnabled: Boolean = true,
    val serverUser: String = "pliko",
    val serverReadOnly: Boolean = false,
    val dropboxKey: String = "",
    val googleClientId: String = "",
    val googleClientSecret: String = "",
    val oneDriveClientId: String = "",
    val webCustomPassword: String = "",
    val onboardingDone: Boolean = false,
    val introEveryLaunch: Boolean = false,
    val lastSeenVersion: String? = null,
    val transferNotifications: Boolean = true,
    val animationsEnabled: Boolean = true,
    val animationStyle: AnimationStyle = AnimationStyle.SLIDE,
    /** 0.5 = twice as slow, 2.0 = twice as fast. */
    val animationSpeed: Float = 1f,
    /** Web Access / network drive keep Wi-Fi at full power only while something is transferred. */
    val serverPowerSaving: Boolean = true,
    /** Scheduled folder sync runs only while the phone is charging. */
    val syncOnlyCharging: Boolean = true,
    /** Web Access turns itself off after 2 hours without use. */
    val webAutoOff: Boolean = true,
    /** Snow in December, pumpkins at Halloween, eggs at Easter on the home screen. */
    val seasonalThemes: Boolean = true,
    /** Photos, videos and music open in Pliko's own viewer/players (false: in another app). */
    val builtInImages: Boolean = true,
    val builtInVideo: Boolean = true,
    val builtInAudio: Boolean = true,
    /** TV interface (remote control): null = automatic (on when Android says this is a TV), true/false = chosen in Settings. */
    val tvInterface: Boolean? = null,
    /** Blur under bars, menus and dialogs: null = automatic (on, except on a TV), true/false = chosen in Settings. */
    val blur: Boolean? = null,
    /** Percent, 10..100 in steps of 10. */
    val blurStrength: Int = DEFAULT_BLUR_STRENGTH,
) {
    val gridView: Boolean get() = viewMode.isGrid
    fun viewSize(mode: ViewMode = viewMode): Int = viewSizes[mode] ?: ViewMode.DEFAULT_SIZE

    companion object {
        const val DEFAULT_ACCENT: Int = 0xFF1A6EF5.toInt()
        const val DEFAULT_BLUR_STRENGTH = 50
    }
}

class AppSettings(private val context: Context) {
    private object Keys {
        val showHidden = booleanPreferencesKey("show_hidden")
        val showSafe = booleanPreferencesKey("show_safe_shortcut")
        val accent = intPreferencesKey("accent")
        val theme = stringPreferencesKey("theme")
        val grid = booleanPreferencesKey("grid")
        val viewMode = stringPreferencesKey("view_mode")
        fun viewSize(mode: ViewMode) = intPreferencesKey("view_size_" + mode.name.lowercase())
        val sortField = stringPreferencesKey("sort_field")
        val sortAsc = booleanPreferencesKey("sort_asc")
        val autoUpdates = booleanPreferencesKey("auto_updates")
        val updateInterval = intPreferencesKey("update_interval_hours")
        val silentUpdates = booleanPreferencesKey("silent_updates")
        val useShizuku = booleanPreferencesKey("use_shizuku")
        val root = booleanPreferencesKey("root_enabled")
        val trash = booleanPreferencesKey("trash_enabled")
        val trashDays = androidx.datastore.preferences.core.intPreferencesKey("trash_days")
        val serverPowerSaving = booleanPreferencesKey("server_power_saving")
        val syncOnlyCharging = booleanPreferencesKey("sync_only_charging")
        val webAutoOff = booleanPreferencesKey("web_auto_off")
        val seasonalThemes = booleanPreferencesKey("seasonal_themes")
        val builtInImages = booleanPreferencesKey("builtin_images")
        val builtInVideo = booleanPreferencesKey("builtin_video")
        val builtInAudio = booleanPreferencesKey("builtin_audio")
        val vaultBio = booleanPreferencesKey("vault_biometric")
        val webPort = intPreferencesKey("web_port")
        val ftpPort = intPreferencesKey("ftp_port")
        val davPort = intPreferencesKey("dav_port")
        val ftpEnabled = booleanPreferencesKey("ftp_enabled")
        val davEnabled = booleanPreferencesKey("dav_enabled")
        val serverUser = stringPreferencesKey("server_user")
        val serverRo = booleanPreferencesKey("server_ro")
        val dropbox = stringPreferencesKey("key_dropbox")
        val googleId = stringPreferencesKey("key_google_id")
        val googleSecret = stringPreferencesKey("key_google_secret")
        val oneDrive = stringPreferencesKey("key_onedrive")
        val webPassword = stringPreferencesKey("web_password")
        val onboarding = booleanPreferencesKey("onboarding_done")
        val introAlways = booleanPreferencesKey("intro_every_launch")
        val lastSeen = stringPreferencesKey("last_seen_version")
        val transferNotif = booleanPreferencesKey("transfer_notifications")
        val animOn = booleanPreferencesKey("animations_enabled")
        val animStyle = stringPreferencesKey("animation_style")
        val animSpeed = androidx.datastore.preferences.core.floatPreferencesKey("animation_speed")
        val tvInterface = booleanPreferencesKey("tv_interface")
        val blur = booleanPreferencesKey("blur")
        val blurStrength = intPreferencesKey("blur_strength")
    }

    val flow: Flow<Settings> = context.dataStore.data.map { p ->
        Settings(
            showHidden = p[Keys.showHidden] ?: false,
            showSafeShortcut = p[Keys.showSafe] ?: true,
            accentArgb = p[Keys.accent] ?: Settings.DEFAULT_ACCENT,
            themeMode = p[Keys.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            viewMode = p[Keys.viewMode]?.let { runCatching { ViewMode.valueOf(it) }.getOrNull() }
                ?: if (p[Keys.grid] == true) ViewMode.GRID else ViewMode.LIST,
            viewSizes = ViewMode.entries.mapNotNull { m -> p[Keys.viewSize(m)]?.let { m to it.coerceIn(0, ViewMode.MAX_SIZE) } }.toMap(),
            sort = SortOrder(
                field = p[Keys.sortField]?.let { runCatching { SortField.valueOf(it) }.getOrNull() } ?: SortField.NAME,
                ascending = p[Keys.sortAsc] ?: true,
            ),
            autoCheckUpdates = p[Keys.autoUpdates] ?: true,
            silentUpdates = p[Keys.silentUpdates] ?: false,
            updateIntervalHours = p[Keys.updateInterval] ?: UpdateChecker.DEFAULT_INTERVAL_HOURS,
            tvInterface = p[Keys.tvInterface],
            blur = p[Keys.blur],
            blurStrength = (p[Keys.blurStrength] ?: Settings.DEFAULT_BLUR_STRENGTH).coerceIn(10, 100),
            useShizuku = p[Keys.useShizuku] ?: false,
            rootEnabled = p[Keys.root] ?: false,
            trashEnabled = p[Keys.trash] ?: true,
            trashDays = p[Keys.trashDays] ?: 30,
            vaultBiometric = p[Keys.vaultBio] ?: false,
            webPort = p[Keys.webPort] ?: 8080,
            ftpPort = p[Keys.ftpPort] ?: 2121,
            davPort = p[Keys.davPort] ?: 8081,
            ftpEnabled = p[Keys.ftpEnabled] ?: true,
            davEnabled = p[Keys.davEnabled] ?: true,
            serverUser = p[Keys.serverUser] ?: "pliko",
            serverReadOnly = p[Keys.serverRo] ?: false,
            dropboxKey = p[Keys.dropbox] ?: "",
            googleClientId = p[Keys.googleId] ?: "",
            googleClientSecret = p[Keys.googleSecret] ?: "",
            oneDriveClientId = p[Keys.oneDrive] ?: "",
            webCustomPassword = p[Keys.webPassword] ?: "",
            onboardingDone = p[Keys.onboarding] ?: false,
            introEveryLaunch = p[Keys.introAlways] ?: false,
            lastSeenVersion = p[Keys.lastSeen],
            transferNotifications = p[Keys.transferNotif] ?: true,
            animationsEnabled = p[Keys.animOn] ?: true,
            animationStyle = p[Keys.animStyle]?.let { runCatching { AnimationStyle.valueOf(it) }.getOrNull() } ?: AnimationStyle.SLIDE,
            animationSpeed = (p[Keys.animSpeed] ?: 1f).coerceIn(0.5f, 2f),
            serverPowerSaving = p[Keys.serverPowerSaving] ?: true,
            syncOnlyCharging = p[Keys.syncOnlyCharging] ?: true,
            webAutoOff = p[Keys.webAutoOff] ?: true,
            seasonalThemes = p[Keys.seasonalThemes] ?: true,
            builtInImages = p[Keys.builtInImages] ?: true,
            builtInVideo = p[Keys.builtInVideo] ?: true,
            builtInAudio = p[Keys.builtInAudio] ?: true,
        )
    }

    suspend fun setAnimationsEnabled(v: Boolean) = context.dataStore.edit { it[Keys.animOn] = v }
    suspend fun setAnimationStyle(v: AnimationStyle) = context.dataStore.edit { it[Keys.animStyle] = v.name }
    suspend fun setAnimationSpeed(v: Float) = context.dataStore.edit { it[Keys.animSpeed] = v.coerceIn(0.5f, 2f) }
    suspend fun setShowHidden(v: Boolean) = context.dataStore.edit { it[Keys.showHidden] = v }
    suspend fun setShowSafeShortcut(v: Boolean) = context.dataStore.edit { it[Keys.showSafe] = v }
    suspend fun setAccent(argb: Int) = context.dataStore.edit { it[Keys.accent] = argb }
    suspend fun setTheme(mode: ThemeMode) = context.dataStore.edit { it[Keys.theme] = mode.name }
    suspend fun setViewMode(mode: ViewMode) = context.dataStore.edit { it[Keys.viewMode] = mode.name }
    /** The view button's tap: the next layout in order (List → Compact → Grid → Gallery → List). */
    suspend fun cycleViewMode() = context.dataStore.edit {
        val cur = it[Keys.viewMode]?.let { n -> runCatching { ViewMode.valueOf(n) }.getOrNull() }
            ?: if (it[Keys.grid] == true) ViewMode.GRID else ViewMode.LIST
        it[Keys.viewMode] = cur.next().name
    }
    suspend fun setViewSize(mode: ViewMode, size: Int) = context.dataStore.edit { it[Keys.viewSize(mode)] = size.coerceIn(0, ViewMode.MAX_SIZE) }
    suspend fun setSort(order: SortOrder) = context.dataStore.edit {
        it[Keys.sortField] = order.field.name
        it[Keys.sortAsc] = order.ascending
    }
    suspend fun setAutoCheckUpdates(v: Boolean) = context.dataStore.edit { it[Keys.autoUpdates] = v }
    suspend fun setSilentUpdates(v: Boolean) = context.dataStore.edit { it[Keys.silentUpdates] = v }
    suspend fun setUpdateIntervalHours(v: Int) = context.dataStore.edit { it[Keys.updateInterval] = v }
    /** null = automatic again. */
    suspend fun setTvInterface(v: Boolean?) = context.dataStore.edit { if (v == null) it.remove(Keys.tvInterface) else it[Keys.tvInterface] = v }
    /** null = automatic again. */
    suspend fun setBlur(v: Boolean?) = context.dataStore.edit { if (v == null) it.remove(Keys.blur) else it[Keys.blur] = v }
    suspend fun setBlurStrength(v: Int) = context.dataStore.edit { it[Keys.blurStrength] = v.coerceIn(10, 100) }
    suspend fun setUseShizuku(v: Boolean) = context.dataStore.edit { it[Keys.useShizuku] = v }
    suspend fun setRootEnabled(v: Boolean) = context.dataStore.edit { it[Keys.root] = v }
    suspend fun setTrashEnabled(v: Boolean) = context.dataStore.edit { it[Keys.trash] = v }
    suspend fun setTrashDays(v: Int) = context.dataStore.edit { it[Keys.trashDays] = v }
    suspend fun setServerPowerSaving(v: Boolean) = context.dataStore.edit { it[Keys.serverPowerSaving] = v }
    suspend fun setSyncOnlyCharging(v: Boolean) = context.dataStore.edit { it[Keys.syncOnlyCharging] = v }
    suspend fun setWebAutoOff(v: Boolean) = context.dataStore.edit { it[Keys.webAutoOff] = v }
    suspend fun setSeasonalThemes(v: Boolean) = context.dataStore.edit { it[Keys.seasonalThemes] = v }
    suspend fun setBuiltInImages(v: Boolean) = context.dataStore.edit { it[Keys.builtInImages] = v }
    suspend fun setBuiltInVideo(v: Boolean) = context.dataStore.edit { it[Keys.builtInVideo] = v }
    suspend fun setBuiltInAudio(v: Boolean) = context.dataStore.edit { it[Keys.builtInAudio] = v }
    suspend fun setVaultBiometric(v: Boolean) = context.dataStore.edit { it[Keys.vaultBio] = v }
    suspend fun setPorts(web: Int, ftp: Int, dav: Int) = context.dataStore.edit {
        it[Keys.webPort] = web
        it[Keys.ftpPort] = ftp
        it[Keys.davPort] = dav
    }
    suspend fun setServerOptions(ftp: Boolean, dav: Boolean, user: String, readOnly: Boolean) = context.dataStore.edit {
        it[Keys.ftpEnabled] = ftp
        it[Keys.davEnabled] = dav
        it[Keys.serverUser] = user
        it[Keys.serverRo] = readOnly
    }
    suspend fun setCloudKeys(dropbox: String, googleId: String, googleSecret: String, oneDrive: String) = context.dataStore.edit {
        it[Keys.dropbox] = dropbox.trim()
        it[Keys.googleId] = googleId.trim()
        it[Keys.googleSecret] = googleSecret.trim()
        it[Keys.oneDrive] = oneDrive.trim()
    }

    suspend fun setWebCustomPassword(v: String) = context.dataStore.edit { it[Keys.webPassword] = v }
    suspend fun setOnboardingDone(v: Boolean) = context.dataStore.edit { it[Keys.onboarding] = v }
    suspend fun setIntroEveryLaunch(v: Boolean) = context.dataStore.edit { it[Keys.introAlways] = v }
    suspend fun setLastSeenVersion(v: String) = context.dataStore.edit { it[Keys.lastSeen] = v }
    suspend fun setTransferNotifications(v: Boolean) = context.dataStore.edit { it[Keys.transferNotif] = v }

    /** Synchronous snapshot for code that runs outside coroutines (file sources). */
    @Volatile var current: Settings = Settings()
        internal set
}
