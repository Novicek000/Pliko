package app.pliko

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Environment
import androidx.annotation.StringRes
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pliko.core.fs.SortField
import app.pliko.core.fs.SortOrder
import app.pliko.data.ViewMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Pliko for Android TV, driven only with the remote (arrows, OK, long OK, Back, Menu): every screen is opened
 * the way a person would, and on every screen and menu each button must be reachable with the arrows.
 */
@RunWith(AndroidJUnit4::class)
class TvRemoteTest {
    companion object {
        val DIR = File(Environment.getExternalStorageDirectory(), "AAA_PlikoTV")

        @JvmStatic
        @BeforeClass
        fun prepare() {
            // One APK since 2.6: these tests need a real TV (the CI job "Android TV emulator"); skipped on phones.
            org.junit.Assume.assumeTrue(app.pliko.ui.tv.Tv.detected(InstrumentationRegistry.getInstrumentation().targetContext))
            TestPrep.shell("appops set ${InstrumentationRegistry.getInstrumentation().targetContext.packageName} MANAGE_EXTERNAL_STORAGE allow")
            TestPrep.skipStartup()
            DIR.deleteRecursively()
            DIR.mkdirs()
            File(DIR, "Filmy").mkdirs()
            File(DIR, "Filmy/.nomedia").writeText("")
            listOf(20f, 140f, 230f).forEachIndexed { i, h ->
                val bmp = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                c.drawColor(android.graphics.Color.HSVToColor(floatArrayOf(h, 0.5f, 0.95f)))
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 64f }
                c.drawText("TV ${i + 1}", 160f, 150f, p)
                FileOutputStream(File(DIR, "obraz_${i + 1}.jpg")).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            }
            File(DIR, "notatka.txt").writeText("Pliko na telewizorze\n".repeat(20))
            wav(File(DIR, "melodia.wav"), 20, 523.0)
            File(DIR, ".nomedia").writeText("")
            InstrumentationRegistry.getInstrumentation().context.assets.open("sample_long.mp4").use { i ->
                File(DIR, "wideo.mp4").outputStream().use { i.copyTo(it) }
            }
            InstrumentationRegistry.getInstrumentation().context.assets.open("sample_tracks.mkv").use { i ->
                File(DIR, "sciezki.mkv").outputStream().use { i.copyTo(it) }
            }
        }

        private fun wav(f: File, seconds: Int, hz: Double) {
            val rate = 22050
            val frames = rate * seconds
            RandomAccessFile(f, "rw").use { raf ->
                val data = ByteArray(frames * 2)
                for (i in 0 until frames) {
                    val v = (Math.sin(i * 2 * Math.PI * hz / rate) * 8000).toInt()
                    data[i * 2] = v.toByte(); data[i * 2 + 1] = (v shr 8).toByte()
                }
                val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                h.put("RIFF".toByteArray()); h.putInt(36 + data.size); h.put("WAVE".toByteArray())
                h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1); h.putInt(rate); h.putInt(rate * 2); h.putShort(2); h.putShort(16)
                h.put("data".toByteArray()); h.putInt(data.size)
                raf.write(h.array()); raf.write(data)
            }
        }
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val remote by lazy { Remote(rule) }
    private val problems = mutableListOf<String>()
    private fun s(@StringRes id: Int) = rule.activity.getString(id)

    private var sortBefore: SortOrder? = null

    @Before
    fun home() {
        runBlocking {
            sortBefore = TestPrep.container.settings.flow.first().sort
            TestPrep.container.settings.setViewMode(ViewMode.LIST)
            TestPrep.container.settings.setSort(SortOrder(SortField.NAME, ascending = true))
        }
        rule.waitUntil(20_000) { rule.onAllNodesWithText(s(R.string.device_storage)).fetchSemanticsNodes().isNotEmpty() }
        resetUi()
    }

    /** Back to the home screen with nothing open over it (viewers and the music card are app-wide). */
    private fun resetUi() {
        rule.runOnUiThread {
            app.pliko.media.MediaOpener.closeViewer()
            app.pliko.media.MusicPlayer.close(rule.activity)
            MainActivity.debugNavigator?.popToHome()
        }
        remote.settle()
    }

    @After
    fun restore() {
        runCatching { resetUi() }
        runBlocking { sortBefore?.let { TestPrep.container.settings.setSort(it) } }
    }

    private fun waitText(text: String, ms: Long = 15_000) =
        rule.waitUntil(ms) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun waitTag(tag: String, ms: Long = 15_000) =
        rule.waitUntil(ms) { rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    /** Every focusable element of the current screen or menu must be reachable with the arrows. */
    private fun checkReachable(screen: String) {
        remote.settle()
        TestPrep.screenshot("tv-$screen")
        val missing = remote.unreachable()
        if (missing.isNotEmpty()) problems += "$screen: cannot reach ${missing.joinToString("; ")}"
        if (remote.lastInvisible.isNotEmpty()) problems += "$screen: focus lands on non-buttons ${remote.lastInvisible.joinToString("; ")}"
    }

    private fun assertNoProblems() {
        assertTrue("Remote control problems:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    /** Arrows to [text], then OK. */
    private fun open(text: String) {
        remote.focusOn(hasText(text), text)
        remote.ok()
    }

    private fun openTestFolder() {
        open(s(R.string.device_storage))
        waitText(DIR.name)
        open(DIR.name)
        waitText("obraz_1.jpg")
    }

    @Test
    fun homeScreen_everyButtonReachable() {
        TestPrep.screenshot("tv-00-home")
        // Trace a plain walk down the home screen (logcat PlikoTv), with screenshots.
        remote.ensureFocus()
        repeat(6) { i ->
            android.util.Log.i("PlikoTv", "home walk $i: ${remote.allFocused()}")
            TestPrep.screenshot("tv-00-walk-$i")
            remote.down()
        }
        resetUi()
        checkReachable("01-home")
        // The rail switches tabs with OK.
        open(s(R.string.tab_recent))
        checkReachable("02-recent")
        open(s(R.string.tab_tags))
        checkReachable("03-tags")
        open(s(R.string.tab_files))
        waitText(s(R.string.device_storage))
        assertNoProblems()
    }

    @Test
    fun everyHomeEntryOpensAndIsUsable() {
        val entries = listOf(
            R.string.src_downloads, R.string.recently_deleted, R.string.network, R.string.cloud, R.string.system_files,
            R.string.web_access, R.string.storage_analysis, R.string.sync, R.string.network_drive, R.string.cat_photos,
            R.string.cat_audio, R.string.cat_documents, R.string.private_safe,
        )
        for (id in entries) {
            val label = s(id)
            try {
                open(label)
                remote.settle()
                Thread.sleep(600)
                checkReachable("10-" + label.lowercase().replace(Regex("[^a-z0-9ąćęłńóśźż]+"), "-"))
            } catch (e: Throwable) {
                problems += "$label: ${e.message}"
                TestPrep.screenshot("tv-fail-$label")
            }
            // Back with the remote; never past the home screen (that would close the app).
            // (A folder browser goes up a folder first, as on the phone.)
            repeat(4) { if ((MainActivity.debugNavigator?.stack?.size ?: 1) > 1) remote.back() }
            if ((MainActivity.debugNavigator?.stack?.size ?: 1) > 1) {
                problems += "$label: Back did not return to the home screen"
                resetUi()
            }
            runCatching { waitText(s(R.string.device_storage)) }.onFailure {
                problems += "$label: home screen did not come back"
                TestPrep.screenshot("tv-fail-home-after-$label")
                resetUi()
            }
        }
        assertNoProblems()
    }

    @Test
    fun settingsWithMenuKey() {
        remote.menu()
        waitText(s(R.string.settings))
        checkReachable("20-home-menu")
        open(s(R.string.settings))
        waitTag("settings_section_ABOUT")
        checkReachable("21-settings")
        // Every section, and back to the row it was opened from.
        for (section in app.pliko.ui.settings.SettingsSection.entries) {
            remote.focusOn(hasTestTag("settings_section_${section.name}"), section.name)
            remote.ok()
            waitTag("settings_page_${section.name}")
            checkReachable("21-settings-${section.name.lowercase()}")
            remote.back()
            waitTag("settings_section_${section.name}")
        }
        remote.back()
        waitText(s(R.string.device_storage))
        assertNoProblems()
    }

    @Test
    fun browserFolderMenuSelectionAndDialogs() {
        openTestFolder()
        checkReachable("30-browser")

        // Menu key = the ⋮ menu.
        remote.menu()
        waitText(s(R.string.menu_new_folder))
        checkReachable("31-browser-menu")
        open(s(R.string.menu_new_folder))
        rule.waitUntil(5_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(800)
        TestPrep.screenshot("tv-32-new-folder-keyboard")
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("Z pilota")
        remote.settle()
        // Back closes the TV keyboard first, then the arrows reach the buttons.
        remote.closeIme()
        checkReachable("32-new-folder-dialog")
        open(s(R.string.save))
        rule.waitUntil(10_000) { File(DIR, "Z pilota").isDirectory }

        // Long OK on a file = selection; Menu = "Więcej" for the selection.
        remote.focusOn(hasText("notatka.txt"), "notatka.txt")
        remote.longOk()
        val selecting = runCatching {
            rule.waitUntil(5_000) { rule.onAllNodesWithText(s(R.string.act_more)).fetchSemanticsNodes().isNotEmpty() }
        }.isSuccess
        if (!selecting) {
            problems += "long OK on a file did not start selecting"
            TestPrep.screenshot("tv-fail-long-ok")
            remote.menu()
            open(s(R.string.menu_edit))
            remote.focusOn(hasText("notatka.txt"), "notatka.txt")
            remote.ok()
            rule.waitUntil(5_000) { rule.onAllNodesWithText(s(R.string.act_more)).fetchSemanticsNodes().isNotEmpty() }
        }
        checkReachable("33-selection")
        remote.menu()
        waitText(s(R.string.act_details))
        checkReachable("34-selection-more")
        remote.back()
        remote.back()
        rule.waitUntil(5_000) { rule.onAllNodesWithText(s(R.string.act_more)).fetchSemanticsNodes().isEmpty() }

        // View button: OK changes the layout, long OK opens the size panel.
        remote.focusOn(hasTestTag("view_mode_button"), "view_mode_button")
        remote.ok()
        rule.waitUntil(5_000) { runBlocking { TestPrep.container.settings.flow.first() }.viewMode != ViewMode.LIST }
        TestPrep.screenshot("tv-35-compact")
        remote.focusOn(hasTestTag("view_mode_button"), "view_mode_button")
        remote.longOk()
        waitTag("view_size_slider")
        checkReachable("36-view-panel")
        remote.back()
        runBlocking { TestPrep.container.settings.setViewMode(ViewMode.LIST) }
        assertNoProblems()
    }

    @Test
    fun photoViewerWithArrows() {
        openTestFolder()
        open("obraz_1.jpg")
        waitTag("image_viewer")
        rule.waitUntil(10_000) { counter() == "1 / 3" }
        TestPrep.screenshot("tv-40-photo")
        remote.right()
        rule.waitUntil(5_000) { counter() == "2 / 3" }
        remote.right()
        rule.waitUntil(5_000) { counter() == "3 / 3" }
        remote.left()
        rule.waitUntil(5_000) { counter() == "2 / 3" }
        // OK hides the bar, OK shows it again; Up reaches its buttons.
        remote.ok()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("viewer_counter", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        remote.ok()
        waitTag("viewer_counter")
        remote.up()
        Thread.sleep(500)
        remote.settle()
        TestPrep.screenshot("tv-41-photo-bar")
        val all = remote.allFocused()
        assertTrue("Up should focus the bar, focus: $all", all.contains("viewer_"))
        remote.back()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("image_viewer", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
    }

    private fun counter(): String? = runCatching {
        rule.onAllNodesWithTag("viewer_counter", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
            ?.config?.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString { it.text }
    }.getOrNull()

    @Test
    fun musicPlayerWithRemote() {
        openTestFolder()
        open("melodia.wav")
        waitTag("music_card", 20_000)
        Thread.sleep(1500)
        checkReachable("50-music")
        // The seek bar: Right jumps 10 s.
        remote.focusOn(hasTestTag("seek_bar"), "seek_bar")
        remote.right()
        TestPrep.screenshot("tv-51-music-seek")
        remote.focusOn(hasTestTag("music_close"), "music_close")
        remote.ok()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("music_card", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        assertNoProblems()
    }

    private fun tagText(tag: String): String? = runCatching {
        rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
            ?.config?.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString { it.text }
    }.getOrNull()

    private fun seconds(t: String?): Int = t?.split(":")?.mapNotNull { it.trim().toIntOrNull() }?.fold(0) { a, b -> a * 60 + b } ?: -1

    @Test
    fun videoPlayerWithRemote() {
        openTestFolder()
        open("wideo.mp4")
        waitTag("video_player", 20_000)
        waitTag("video_play")
        TestPrep.screenshot("tv-80-video-controls")
        // The controls hide while playing; then Right jumps 10 s forward. The test clock moves 16 ms per frame, so the
        // 3.5 s delay takes over 200 frames: with a full-screen video on a software-drawn emulator that can be 20 s.
        val hidden = runCatching {
            rule.waitUntil(45_000) { rule.onAllNodesWithTag("video_play", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        }.isSuccess
        if (!hidden) TestPrep.screenshot("tv-80-fail-controls-stay")
        assertTrue("Controls did not hide, position ${tagText("video_position")}", hidden)
        remote.right()
        TestPrep.screenshot("tv-81-video-seek")
        remote.up()
        waitTag("video_position")
        val pos = seconds(tagText("video_position"))
        assertTrue("Right should jump 10 s, position $pos", pos >= 10)
        val f = remote.focused()
        assertTrue("Controls should take the focus (play), focus: ${f?.let(remote::label)}", f != null && remote.label(f).contains("video_play"))
        checkReachable("82-video-controls")
        // 2.6: Back first hides the controls, the next Back closes the video.
        if (rule.onAllNodesWithTag("video_play", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) remote.up()
        waitTag("video_play")
        remote.back()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("video_play", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        assertTrue("First Back closed the video", rule.onAllNodesWithTag("video_player", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        remote.back()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("video_player", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        assertNoProblems()
    }

    /** 2.5.5: subtitles and audio track lists at the top right, used with the arrows and OK. */
    @Test
    fun videoTracksWithRemote() {
        openTestFolder()
        open("sciezki.mkv")
        waitTag("video_player", 20_000)
        val polish = java.util.Locale("pl").getDisplayLanguage(java.util.Locale.getDefault()).replaceFirstChar { it.titlecase() }
        val english = java.util.Locale("en").getDisplayLanguage(java.util.Locale.getDefault()).replaceFirstChar { it.titlecase() }
        fun controls() {
            if (rule.onAllNodesWithTag("video_play", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
                remote.up()
                waitTag("video_play")
            }
        }
        controls()
        waitTag("video_subtitles", 20_000)
        remote.focusOn(hasTestTag("video_subtitles"), "subtitles button")
        remote.ok()
        waitTag("track_panel")
        TestPrep.screenshot("tv-83-video-subtitles")
        remote.focusOn(hasTestTag("track_option") and hasText(polish, substring = true), "polish subtitles")
        remote.ok()
        rule.waitUntil(15_000) { tagText("video_subtitle")?.startsWith("Napis polski") == true }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("track_panel", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        controls()
        remote.focusOn(hasTestTag("video_audio"), "audio button")
        remote.ok()
        waitTag("track_panel")
        remote.focusOn(hasTestTag("track_option") and hasText(english, substring = true), "english audio")
        TestPrep.screenshot("tv-84-video-audio")
        remote.ok()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("track_panel", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        // Back closes only the list.
        controls()
        remote.focusOn(hasTestTag("video_subtitles"), "subtitles button")
        remote.ok()
        waitTag("track_panel")
        remote.back()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("track_panel", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        assertTrue("Back closed the player", rule.onAllNodesWithTag("video_player", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        // Controls still shown: Back hides them first, then closes the video.
        repeat(2) { if (rule.onAllNodesWithTag("video_player", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) { remote.back(); remote.settle() } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("video_player", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
    }

    private fun focusedLabel(): String = remote.focused()?.let(remote::label) ?: "nothing"

    /** 2.6: Adrian's remote fixes (focus on the list, no keyboard on focus, sliders, video Back, TV switch). */
    @Test
    fun v26_remoteFixes() {
        // Home starts on the internal storage, not on ⋮.
        rule.waitUntil(5_000) { focusedLabel().contains(s(R.string.device_storage)) }

        // A folder opens with the first item focused; going up focuses the folder just left.
        open(s(R.string.device_storage))
        waitText(DIR.name)
        rule.waitUntil(5_000) { remote.focused()?.let { f -> f.boundsInWindow.top > 150f } == true }
        open(DIR.name)
        waitText("obraz_1.jpg")
        rule.waitUntil(5_000) { focusedLabel().contains("Filmy") }
        TestPrep.screenshot("tv-90-first-item")
        remote.ok()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("obraz_1.jpg").fetchSemanticsNodes().isEmpty() }
        remote.back()
        waitText("obraz_1.jpg")
        rule.waitUntil(5_000) { focusedLabel().contains("Filmy") }
        // Up from the first item reaches the top bar.
        repeat(3) { remote.up() }
        assertTrue("Up should reach the top bar, focus: ${focusedLabel()}", (remote.focused()?.boundsInWindow?.top ?: 999f) < 150f)
        TestPrep.screenshot("tv-91-top-button-ring")

        // Text field: focus alone does not open the keyboard, OK does.
        remote.menu()
        waitText(s(R.string.menu_new_folder))
        open(s(R.string.menu_new_folder))
        rule.waitUntil(5_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(1500)
        TestPrep.screenshot("tv-92-field-no-keyboard")
        assertTrue("Keyboard opened on focus", !remote.imeShown())
        remote.focusOn(hasSetTextAction(), "name field")
        remote.ok()
        val shown = runCatching { rule.waitUntil(5_000) { remote.imeShown() } }.isSuccess
        TestPrep.screenshot("tv-93-field-ok-keyboard")
        if (!shown) problems += "OK on the text field did not open the keyboard"
        remote.closeIme()
        remote.back()
        rule.waitUntil(5_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }

        // Sliders move with Left / Right (Settings → update frequency).
        resetUi()
        val before = runBlocking { TestPrep.container.settings.flow.first() }
        runBlocking { TestPrep.container.settings.setAutoCheckUpdates(true) }
        remote.menu()
        waitText(s(R.string.settings))
        open(s(R.string.settings))
        waitTag("settings_section_UPDATES")
        rule.waitUntil(5_000) { remote.focused() != null }
        remote.focusOn(hasTestTag("settings_section_UPDATES"), "updates section")
        remote.ok()
        waitTag("update_interval")
        remote.focusOn(hasTestTag("update_interval"), "update interval slider")
        val hours = runBlocking { TestPrep.container.settings.flow.first() }.updateIntervalHours
        remote.left()
        rule.waitUntil(5_000) { runBlocking { TestPrep.container.settings.flow.first() }.updateIntervalHours != hours }
        TestPrep.screenshot("tv-94-slider")
        remote.down()
        assertTrue("Down should leave the slider", remote.focused()?.let { remote.label(it).contains("update_interval") } != true)
        runBlocking {
            TestPrep.container.settings.setUpdateIntervalHours(before.updateIntervalHours)
            TestPrep.container.settings.setAutoCheckUpdates(before.autoCheckUpdates)
        }

        // The TV interface switch: on by itself on a TV, OK on the row turns it off.
        remote.back()
        waitTag("settings_section_APPEARANCE")
        remote.focusOn(hasTestTag("settings_section_APPEARANCE"), "appearance section")
        remote.ok()
        waitTag("settings_tv")
        remote.focusOn(hasTestTag("settings_tv"), "TV switch")
        TestPrep.screenshot("tv-95-tv-switch")
        remote.ok()
        rule.waitUntil(5_000) { runBlocking { TestPrep.container.settings.flow.first() }.tvInterface == false }
        runBlocking { TestPrep.container.settings.setTvInterface(null) }
        remote.settle()

        // Video: the play button has the focus right away; Back hides the controls, then closes.
        resetUi()
        openTestFolder()
        open("wideo.mp4")
        waitTag("video_player", 20_000)
        rule.waitUntil(5_000) { focusedLabel().contains("video_play") }
        assertNoProblems()
    }

    @Test
    fun splitViewWithRemote() {
        remote.menu()
        waitText(s(R.string.menu_split_view))
        open(s(R.string.menu_split_view))
        waitTag("split_divider")
        Thread.sleep(800)
        checkReachable("60-split")
        assertNoProblems()
    }

    @Test
    fun photoCleanerWithRemote() {
        // Left and Right on the card sort a photo, and the walk below presses them many times: with only a few
        // photos it would get to the summary before it has tried the buttons.
        val extra = File(Environment.getExternalStorageDirectory(), "AAA_PlikoTV_zdjecia")
        extra.mkdirs()
        val files = (1..40).map { i ->
            File(extra, "zdjecie_$i.jpg").also { f ->
                val bmp = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.HSVToColor(floatArrayOf(i * 9f, 0.5f, 0.9f)))
                FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            }
        }
        scan(files)
        try {
            cleanPhotosWithRemote()
        } finally {
            extra.deleteRecursively()
            scan(files)
        }
    }

    private fun scan(files: List<File>) {
        val left = java.util.concurrent.CountDownLatch(files.size)
        android.media.MediaScannerConnection.scanFile(rule.activity, files.map { it.path }.toTypedArray(), null) { _, _ -> left.countDown() }
        assertTrue("media scan", left.await(60, java.util.concurrent.TimeUnit.SECONDS))
    }

    private fun cleanPhotosWithRemote() {
        open(s(R.string.cat_photos))
        Thread.sleep(800)
        open(s(R.string.cleaner_title))
        Thread.sleep(1500)
        TestPrep.screenshot("tv-70-cleaner")
        if (rule.onAllNodesWithTag("swipe_card", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
            // Left = delete (like a swipe to the left).
            remote.focusOn(hasTestTag("swipe_card"), "swipe_card")
            remote.left()
            Thread.sleep(600)
            TestPrep.screenshot("tv-71-cleaner-after-left")
        }
        checkReachable("72-cleaner")
        assertNoProblems()
    }
}
