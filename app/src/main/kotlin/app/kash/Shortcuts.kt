package app.kash

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import app.kash.browser.BrowserShortcut
import app.kash.platform.HostSystem
import app.kash.platform.hostSystem

// The keys of the digits, by their place (AWT's key codes on macOS: the key of 1 on an AZERTY keyboard, which types `&`, is One).
private val DIGITS = listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)

/** Where a shortcut of KaSH's came from: one of its windows ([windowShortcutOf]), or a page (`PageShortcuts`, before the page). */
enum class ShortcutSource { WINDOW, PAGE }

// How long after a shortcut its twin from the other source can come: both come from the same key press, a few milliseconds apart; a key held
// down repeats every 30 ms at the fastest, from each source.
private const val TWIN_NANOS = 150_000_000L

/**
 * Lets a shortcut through once when a key press brings it from both sources: a key with ⌘ pressed in a page goes to KaSH's window (AppKit gives it
 * to AWT's view first, which Chromium's is inside, and AWT gives it to Compose) and to the page's `onPreKeyEvent`. Without it, ⇧⌘K opened the
 * search and closed it at once. One that comes from one source only (a key that only one of them reads, the search's own window) goes through.
 * On Swing's thread.
 */
class ShortcutTwins(private val clock: () -> Long = System::nanoTime) {
    private var last: Triple<BrowserShortcut, ShortcutSource, Long>? = null

    /** Whether [shortcut], from [source], is to be done: not when it is the twin of the one before. */
    fun admit(shortcut: BrowserShortcut, source: ShortcutSource): Boolean {
        val now = clock()
        val before = last
        if (before != null && before.first == shortcut && before.second != source && now - before.third < TWIN_NANOS) {
            last = null
            return false
        }
        last = Triple(shortcut, source, now)
        return true
    }
}

/** Whether KaSH's shortcuts are macOS's (⌘), or Windows' (Ctrl), as Chrome's on each. */
val usesCommandKey: Boolean = hostSystem == HostSystem.MACOS

/**
 * Whether [this] is a press with the shortcuts' modifier (⌘ on macOS, Ctrl elsewhere) and exactly [shift] and [alt] besides: not the other one
 * (Ctrl on macOS, the Windows key elsewhere), nor AltGr (Ctrl and Alt on Windows), which types characters.
 */
fun KeyEvent.isShortcut(shift: Boolean = false, alt: Boolean = false, mac: Boolean = usesCommandKey): Boolean {
    if (type != KeyEventType.KeyDown) return false
    val primary = if (mac) isMetaPressed else isCtrlPressed
    val other = if (mac) isCtrlPressed else isMetaPressed
    return primary && !other && isShiftPressed == shift && isAltPressed == alt
}

/**
 * The label of a shortcut, as KaSH shows it (its menus, its tooltips, the search): [mac]'s symbols (`⌘⇧K`) on macOS, [windows]' words
 * (`Ctrl+Shift+K`) elsewhere.
 */
fun shortcutLabel(mac: String, windows: String): String = if (usesCommandKey) mac else windows

/**
 * KaSH's shortcut of a key press in one of its windows, or null: the same as a page's (`PageShortcuts`, which takes them before the page),
 * the search's ([isSearchShortcut]), the Unread tab's and the services' of the rail (⌘0 to ⌘9, Ctrl+0 to Ctrl+9), the zoom of the service shown
 * (⌘+ and ⌘−, Ctrl++ and Ctrl+−), and Chrome's for its page: reload (⌘R; Ctrl+R, F5), back and forward (⌘[ and ⌘]; Alt+← and Alt+→), the
 * developer tools (⌥⌘I; Ctrl+Shift+I, F12).
 */
fun windowShortcutOf(event: KeyEvent, mac: Boolean = usesCommandKey): BrowserShortcut? {
    if (isSearchShortcut(event, mac)) return BrowserShortcut.Search
    if (event.type != KeyEventType.KeyDown) return null
    // ⌘+ (or ⌘=, with ⇧ or not) and ⌘−, as Chrome's, and the keypad's.
    if (event.isShortcut(shift = false, mac = mac) || event.isShortcut(shift = true, mac = mac)) {
        when (event.key) {
            Key.Equals, Key.Plus, Key.NumPadAdd -> return BrowserShortcut.ZoomIn
            Key.Minus, Key.NumPadSubtract -> return BrowserShortcut.ZoomOut
        }
    }
    if (!mac) {
        val bare = !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed && !event.isShiftPressed
        val altOnly = event.isAltPressed && !event.isCtrlPressed && !event.isMetaPressed && !event.isShiftPressed
        when {
            bare && event.key == Key.F5 -> return BrowserShortcut.Reload
            bare && event.key == Key.F12 -> return BrowserShortcut.DevTools
            altOnly && event.key == Key.DirectionLeft -> return BrowserShortcut.Back
            altOnly && event.key == Key.DirectionRight -> return BrowserShortcut.Forward
            event.isShortcut(shift = true, mac = false) && event.key == Key.I -> return BrowserShortcut.DevTools
        }
    }
    if (mac && event.isShortcut(alt = true, mac = true)) return if (event.key == Key.I) BrowserShortcut.DevTools else null
    if (!event.isShortcut(mac = mac)) return null
    return when (val digit = DIGITS.indexOf(event.key)) {
        -1 -> when (event.key) {
            Key.R -> BrowserShortcut.Reload
            Key.LeftBracket -> if (mac) BrowserShortcut.Back else null
            Key.RightBracket -> if (mac) BrowserShortcut.Forward else null
            else -> null
        }
        0 -> BrowserShortcut.Inbox
        else -> BrowserShortcut.Service(digit - 1)
    }
}
