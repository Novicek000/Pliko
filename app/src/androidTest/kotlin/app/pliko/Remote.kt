package app.pliko

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice

/**
 * A TV remote for the tests: real key events (arrows, OK, Back, Menu) through the system, like the remote
 * sends them, plus a focus explorer that proves every button of a screen can be reached with the arrows.
 */
class Remote(private val rule: ComposeTestRule) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)

    fun key(code: Int) {
        device.pressKeyCode(code)
        settle()
    }

    fun up() = key(KeyEvent.KEYCODE_DPAD_UP)
    fun down() = key(KeyEvent.KEYCODE_DPAD_DOWN)
    fun left() = key(KeyEvent.KEYCODE_DPAD_LEFT)
    fun right() = key(KeyEvent.KEYCODE_DPAD_RIGHT)
    fun ok() = key(KeyEvent.KEYCODE_DPAD_CENTER)
    fun back() = key(KeyEvent.KEYCODE_BACK)
    fun menu() = key(KeyEvent.KEYCODE_MENU)

    /** Holds OK like a long press on the remote. */
    fun longOk() {
        val down = SystemClock.uptimeMillis()
        instrumentation.sendKeySync(KeyEvent(down, down, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0))
        // The remote repeats the key while it is held.
        for (i in 1..8) {
            SystemClock.sleep(120)
            instrumentation.sendKeySync(
                KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, i,
                    0, 0, 0, if (i == 1) KeyEvent.FLAG_LONG_PRESS else 0),
            )
        }
        instrumentation.sendKeySync(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0))
        settle()
    }

    fun settle() {
        rule.waitForIdle()
        SystemClock.sleep(150)
        rule.waitForIdle()
    }

    /** The focused element of the top window (a dialog or menu over the screen wins). */
    fun focused(): SemanticsNode? {
        val all = runCatching { rule.onAllNodes(isFocused()).fetchSemanticsNodes() }.getOrNull().orEmpty()
        return all.lastOrNull { inOverlay.matches(it) } ?: all.lastOrNull()
    }

    fun allFocused(): String = runCatching { rule.onAllNodes(isFocused()).fetchSemanticsNodes() }.getOrNull().orEmpty().joinToString("; ") { label(it) }

    /** Is the on-screen keyboard open? (On a TV it takes the arrows until it is closed.) */
    fun imeShown(): Boolean = TestPrep.shell("dumpsys input_method").let { it.contains("mInputShown=true") || it.contains("isInputViewShown=true") }

    fun closeIme() {
        if (imeShown()) back()
    }

    fun label(n: SemanticsNode): String {
        val c = n.config
        val tag = c.getOrNull(SemanticsProperties.TestTag)
        // Only the first text (the title): sizes and counts next to it change while the tests run.
        val text = c.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
        val desc = c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
        val edit = c.getOrNull(SemanticsProperties.EditableText)?.text
        return listOfNotNull(tag, text?.takeIf { it.isNotBlank() }, desc, edit?.let { "field:$it" })
            .joinToString(" | ").ifBlank { describeUnlabeled(n) }
    }

    /** A name for an element without text: its role and what is inside, so the report says what it is. */
    private fun describeUnlabeled(n: SemanticsNode): String {
        val role = n.config.getOrNull(SemanticsProperties.Role)?.toString()
        val state = n.config.getOrNull(SemanticsProperties.ToggleableState)?.let { "switch" }
        val inner = n.children.firstNotNullOfOrNull { c ->
            c.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() ?: c.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
        }
        val b = n.boundsInWindow
        return listOfNotNull(role ?: state ?: "element", inner).joinToString(":") + "#${n.id}(${b.width.toInt()}x${b.height.toInt()})"
    }

    private fun isActionable(n: SemanticsNode) = focusable(n)

    /** Something a person would press or change: scroll containers are focusable too, but are not buttons. */
    private fun focusable(n: SemanticsNode) =
        n.config.contains(SemanticsActions.RequestFocus) &&
            (n.config.contains(SemanticsActions.OnClick) || n.config.contains(SemanticsActions.SetText) ||
                n.config.contains(SemanticsActions.SetProgress) || n.config.contains(SemanticsProperties.ToggleableState)) &&
            !n.config.contains(SemanticsProperties.Disabled) &&
            !n.config.contains(SemanticsProperties.InvisibleToUser) &&
            // Lists compose a few items ahead without placing them (they report position 0): not on screen.
            n.layoutInfo.isPlaced && n.layoutInfo.isAttached &&
            n.boundsInWindow.width > 1f && n.boundsInWindow.height > 1f

    private val inOverlay = hasAnyAncestor(isDialog()) or hasAnyAncestor(isPopup()) or isDialog() or isPopup() or
        hasAnyAncestor(androidx.compose.ui.test.hasTestTag("music_card"))

    /** Focusable nodes of the top layer: the open dialog or menu, else the screen. */
    fun candidates(): List<SemanticsNode> {
        val all = rule.onAllNodes(SemanticsMatcher("any") { true }).fetchSemanticsNodes().filter(::focusable)
        val overlay = all.filter { inOverlay.matches(it) }
        return overlay.ifEmpty { all }
    }

    private fun byId(id: Int) = rule.onNode(SemanticsMatcher("id $id") { it.id == id })

    private fun requestFocus(id: Int): Boolean = runCatching {
        byId(id).performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
        if (focused()?.config?.contains(SemanticsActions.SetText) == true) closeIme()
        focused()?.id == id
    }.getOrDefault(false)

    /** Makes sure something has focus (a TV shows nothing until the first arrow press, like a real remote). */
    fun ensureFocus() {
        if (focused() == null) down()
        if (focused() == null) right()
    }

    /**
     * Walks the focus graph of the current layer: from every focused element, each of the four arrows, so the
     * result is exactly what can be reached with the remote from where the screen starts. Returns the labels of
     * focusable elements that the arrows never reach.
     */
    /** Elements that took the focus in the last [unreachable] walk although they are not buttons (no visible focus). */
    var lastInvisible: List<String> = emptyList()

    fun unreachable(maxSteps: Int = 1200): List<String> {
        ensureFocus()
        val start = focused() ?: return candidates().map(::label)
        val seenLabels = linkedSetOf<String>()
        val reached = linkedSetOf(label(start))
        val queue = ArrayDeque(listOf(start.id))
        val invisible = linkedSetOf<String>()
        val done = HashSet<Int>()
        var steps = 0
        candidates().forEach { seenLabels += label(it) }
        val labels = HashMap<Int, String>()
        labels[start.id] = label(start)
        while (queue.isNotEmpty() && steps < maxSteps) {
            var id = queue.removeFirst()
            if (!done.add(id)) continue
            for (code in DIRECTIONS) {
                if (!requestFocus(id)) {
                    // Lists recreate items that scrolled away: find the element again by its name.
                    val again = labels[id]?.let { findByLabel(it) } ?: break
                    id = again
                    if (!requestFocus(id)) break
                }
                device.pressKeyCode(code)
                settle()
                steps++
                // A text field opens the TV keyboard; Back closes it (as a person would) and the arrows work again.
                if (focused()?.config?.contains(SemanticsActions.SetText) == true) closeIme()
                candidates().forEach { seenLabels += label(it) }
                val f = focused()
                val from = runCatching { label(byId(id).fetchSemanticsNode()) }.getOrDefault("#$id")
                android.util.Log.i("PlikoTv", "$from --${KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_DPAD_")}--> ${f?.let(::label)}")
                if (f == null) continue
                labels[f.id] = label(f)
                if (!isActionable(f)) invisible += label(f)
                if (reached.add(label(f)) || f.id !in done) queue.addLast(f.id)
            }
            if ((seenLabels - reached).isEmpty()) break
        }
        lastInvisible = invisible.toList()
        // Lists reuse their element ids while scrolling, so the walk can lose track of an element it did reach.
        // Try each one that is left once more, steering towards it with the arrows like a person would.
        val left = (seenLabels - reached).filter { l ->
            val ok = runCatching { focusOn(SemanticsMatcher("label $l") { label(it) == l }, l, screenshotOnFail = false) }.isSuccess
            android.util.Log.i("PlikoTv", "retry \"$l\": ${if (ok) "reached" else "NOT reached"}")
            !ok
        }
        return left
    }

    /** The id of the element named [l], scrolling the list with the arrows if it is not on screen. */
    private fun findByLabel(l: String): Int? {
        fun now() = candidates().firstOrNull { label(it) == l }?.id
        now()?.let { return it }
        for (code in intArrayOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP)) {
            repeat(25) {
                val before = focused()?.id
                device.pressKeyCode(code)
                settle()
                now()?.let { return it }
                if (focused()?.id == before) return@repeat
            }
        }
        return null
    }

    fun windowFocus(): String = TestPrep.shell("dumpsys window").lines().filter { "mCurrentFocus" in it || "mFocusedApp" in it }.joinToString(" / ") { it.trim() }

    /**
     * Moves the focus with the arrows (like a person would) until [target] has it. Throws if it cannot get there.
     */
    fun focusOn(target: SemanticsMatcher, what: String = target.description, screenshotOnFail: Boolean = true) {
        ensureFocus()
        var last: Rect? = null
        var stuck = 0
        var goUp = false
        repeat(80) {
            val f = focused()
            val t = runCatching { rule.onAllNodes(target).fetchSemanticsNodes() }.getOrNull()?.firstOrNull { focusable(it) }
            if (f != null && t != null && (f.id == t.id || target.matches(f))) return
            if (f != null && target.matches(f)) return
            val fb = f?.boundsInWindow ?: Rect.Zero
            // Not on screen: scroll down with the arrows, and up once the bottom is reached.
            // Stuck at the top too (e.g. in the side rail): step right into the content and scroll again.
            var sideStep = false
            if (t == null && f != null && last != null && f.boundsInWindow == last && stuck >= 3) {
                if (goUp) { sideStep = true; goUp = false; stuck = 0 } else goUp = true
            }
            val code = if (sideStep) KeyEvent.KEYCODE_DPAD_RIGHT else if (t == null) (if (goUp) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN) else {
                val tb = t.boundsInWindow
                when {
                    stuck % 2 == 1 && tb.center.x < fb.left -> KeyEvent.KEYCODE_DPAD_LEFT
                    stuck % 2 == 1 && tb.center.x > fb.right -> KeyEvent.KEYCODE_DPAD_RIGHT
                    tb.top >= fb.bottom - 1 -> KeyEvent.KEYCODE_DPAD_DOWN
                    tb.bottom <= fb.top + 1 -> KeyEvent.KEYCODE_DPAD_UP
                    tb.center.x < fb.center.x -> KeyEvent.KEYCODE_DPAD_LEFT
                    else -> KeyEvent.KEYCODE_DPAD_RIGHT
                }
            }
            android.util.Log.i("PlikoTv", "focusOn($what): at ${f?.let(::label)} target ${t?.boundsInWindow} key ${KeyEvent.keyCodeToString(code)}")
            device.pressKeyCode(code)
            settle()
            val now = focused()?.boundsInWindow
            if (now == last || now == fb) stuck++ else stuck = 0
            last = now
        }
        if (screenshotOnFail) TestPrep.screenshot("tv-fail-reach-" + what.take(24).replace(Regex("[^A-Za-z0-9]"), "_"))
        throw AssertionError("The remote could not reach \"$what\" (focus on: ${allFocused()}; window: ${windowFocus()})")
    }

    companion object {
        val DIRECTIONS = intArrayOf(
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT,
        )
    }
}
