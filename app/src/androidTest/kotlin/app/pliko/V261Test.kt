package app.pliko

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Environment
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.data.Settings
import app.pliko.data.ThemeMode
import app.pliko.data.ViewMode
import app.pliko.ui.Screen
import app.pliko.ui.home.SeasonState
import app.pliko.ui.theme.GlassMode
import app.pliko.ui.theme.GlassState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Blur (a normal setting since 2.6.3) and liquid glass from the hidden test menu, on the main screens in both themes. */
@RunWith(AndroidJUnit4::class)
class V261Test {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AA0_Pliko261")

        @JvmStatic
        @BeforeClass
        fun prepare() {
            TestPrep.shell("appops set ${InstrumentationRegistry.getInstrumentation().targetContext.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
            DIR.deleteRecursively()
            DIR.mkdirs()
            val colors = listOf(Color.RED, Color.BLUE, Color.GREEN, Color.YELLOW, Color.MAGENTA, Color.CYAN, Color.BLACK, Color.WHITE)
            repeat(40) { i ->
                val bmp = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
                Canvas(bmp).apply {
                    drawColor(colors[i % colors.size])
                    drawCircle(150f, 150f, 90f, Paint().apply { color = colors[(i + 3) % colors.size] })
                }
                File(DIR, "obraz_%02d.png".format(i)).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val settings get() = TestPrep.container.settings
    private fun s(id: Int) = rule.activity.getString(id)
    private fun clearMenu() = context.getSharedPreferences("season", android.content.Context.MODE_PRIVATE).edit().clear().commit()

    private fun waitText(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** Compose first, or the picture shows the state before the last action. */
    private fun shot(name: String) { rule.waitForIdle(); Thread.sleep(1200); TestPrep.screenshot(name) }

    @Before
    fun home() {
        waitText(s(R.string.device_storage))
    }

    @After
    fun restore() {
        clearMenu()
        rule.runOnUiThread { SeasonState.refresh(context) }
        runBlocking {
            settings.setTheme(ThemeMode.SYSTEM); settings.setViewMode(ViewMode.LIST)
            settings.setBlur(null); settings.setBlurStrength(Settings.DEFAULT_BLUR_STRENGTH)
        }
    }

    @Test
    fun testMenuTurnsOnLiquidGlass() {
        rule.runOnUiThread { MainActivity.debugNavigator?.push(Screen.Settings) }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("settings_version").fetchSemanticsNodes().isNotEmpty() }
        val version = rule.onNodeWithTag("settings_version").performScrollTo()
        repeat(10) { version.performClick() }
        version.performTouchInput { longClick() }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("glass_test").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(GlassMode.OFF, GlassState.test)
        rule.onNodeWithTag("glass_test").performScrollTo()
        rule.onNodeWithText("Liquid Glass").performClick()
        rule.waitUntil(5_000) { GlassState.test == GlassMode.LIQUID }
        // The background under the glass can be turned off on its own.
        rule.onNodeWithTag("glass_wallpaper").performScrollTo()
        rule.onNodeWithText(s(R.string.glass_wallpaper_off)).performClick()
        rule.waitUntil(5_000) { !GlassState.wallpaper }
        assertEquals(GlassMode.LIQUID, GlassState.test)
        shot("v262-00-menu")
        // The menu lasts a day; the effect ends with it.
        rule.runOnUiThread { SeasonState.refresh(context, System.currentTimeMillis() + 25 * 3_600_000L) }
        assertEquals(GlassMode.OFF, GlassState.test)
        rule.runOnUiThread { SeasonState.refresh(context) }
        assertEquals(GlassMode.OFF, GlassState.test)
        assertEquals(false, GlassState.wallpaper)
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
    }

    @Test fun blurLight() = tour(GlassMode.BLUR, ThemeMode.LIGHT)
    @Test fun blurDark() = tour(GlassMode.BLUR, ThemeMode.DARK)
    @Test fun liquidLight() = tour(GlassMode.LIQUID, ThemeMode.LIGHT)
    @Test fun liquidDark() = tour(GlassMode.LIQUID, ThemeMode.DARK)

    /** Liquid glass on the theme's plain background (blur is always on it). */
    @Test
    fun plainBackground() {
        runBlocking { settings.setViewMode(ViewMode.GALLERY) }
        for (theme in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            val mode = GlassMode.LIQUID
            val name = "v262-plain-" + mode.name.lowercase() + "-" + theme.name.lowercase()
            rule.runOnUiThread {
                SeasonState.unlockTestMenu(context)
                SeasonState.setGlass(context, mode)
                SeasonState.setGlassWallpaper(context, false)
            }
            runBlocking { settings.setTheme(theme) }
            rule.waitUntil(5_000) { GlassState.test == mode && !GlassState.wallpaper }
            waitText(s(R.string.device_storage))
            shot("$name-1-home")
            rule.runOnUiThread { MainActivity.debugNavigator?.push(Screen.Browser(DIR.path, DIR.name)) }
            waitText("obraz_00.png")
            rule.onNodeWithTag("files_grid").performTouchInput { swipeUp(startY = centerY, endY = centerY - 500f) }
            rule.onAllNodesWithContentDescription(s(R.string.more))[0].performClick()
            waitText(s(R.string.menu_new_folder))
            shot("$name-2-menu")
            rule.onNodeWithText(s(R.string.menu_new_folder)).performClick()
            waitText(s(R.string.cancel))
            rule.onNodeWithText(s(R.string.cancel)).performClick()
            rule.waitForIdle()
            rule.runOnUiThread { MainActivity.debugNavigator?.push(Screen.Settings) }
            waitText(s(R.string.appearance))
            shot("$name-3-settings")
            rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
            rule.waitForIdle()
        }
    }

    @Test
    fun landscape() {
        val device = androidx.test.uiautomator.UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        rule.runOnUiThread { SeasonState.unlockTestMenu(context); SeasonState.setGlass(context, GlassMode.LIQUID) }
        try {
            device.setOrientationLeft()
            waitText(s(R.string.device_storage))
            shot("v261-landscape-1-home")
            rule.runOnUiThread { MainActivity.debugNavigator?.push(Screen.Settings) }
            waitText(s(R.string.appearance))
            shot("v261-landscape-2-settings")
            rule.runOnUiThread { MainActivity.debugNavigator?.popToHome(); MainActivity.debugNavigator?.push(Screen.Browser(DIR.path, DIR.name)) }
            waitText("obraz_00.png")
            shot("v261-landscape-3-browser")
        } finally {
            device.setOrientationNatural()
            device.unfreezeRotation()
        }
    }

    private fun tour(mode: GlassMode, theme: ThemeMode) {
        val name = "v261-" + mode.name.lowercase() + "-" + theme.name.lowercase()
        // Blur is on by itself, without the test menu.
        if (mode == GlassMode.LIQUID) rule.runOnUiThread { SeasonState.unlockTestMenu(context); SeasonState.setGlass(context, mode) }
        runBlocking { settings.setTheme(theme); settings.setViewMode(ViewMode.GALLERY) }
        rule.waitUntil(5_000) { GlassState.test == (if (mode == GlassMode.LIQUID) mode else GlassMode.OFF) }
        shot("$name-1-home")
        rule.onNodeWithText(s(R.string.tab_recent)).performClick()
        waitText(s(R.string.search))
        rule.onNodeWithText(s(R.string.tab_files)).performClick()
        rule.waitForIdle()
        // Not from the very bottom: with blur the tab bar covers it and rightly takes the touch.
        rule.onAllNodesWithTag("home_list")[0].performTouchInput { swipeUp(startY = height * 0.75f) }
        shot("$name-2-home-scrolled")

        rule.runOnUiThread { MainActivity.debugNavigator?.push(Screen.Browser(DIR.path, DIR.name)) }
        waitText("obraz_00.png")
        Thread.sleep(1500)
        shot("$name-3-browser")
        rule.onNodeWithTag("files_grid").performTouchInput { swipeUp(startY = centerY, endY = centerY - 500f) }
        shot("$name-4-browser-scrolled")
        rule.onAllNodesWithContentDescription(s(R.string.more))[0].performClick()
        waitText(s(R.string.menu_new_folder))
        shot("$name-5-menu")
        rule.onNodeWithText(s(R.string.menu_new_folder)).performClick()
        waitText(s(R.string.cancel))
        shot("$name-6-dialog")
        rule.onNodeWithText(s(R.string.cancel)).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("obraz_1", substring = true)[1].performTouchInput { longClick() }
        waitText(s(R.string.act_share))
        shot("$name-7-selection")

        rule.runOnUiThread { MainActivity.debugNavigator?.push(Screen.Settings) }
        waitText(s(R.string.appearance))
        rule.onNodeWithTag("settings_version").performScrollTo()
        shot("$name-8-settings")
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome(); MainActivity.debugNavigator?.push(Screen.Browser(DIR.path, DIR.name, split = true)) }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("pane_home").fetchSemanticsNodes().size == 2 }
        shot("$name-9-split")
        rule.runOnUiThread { MainActivity.debugNavigator?.popToHome() }
        rule.waitForIdle()
    }
}
