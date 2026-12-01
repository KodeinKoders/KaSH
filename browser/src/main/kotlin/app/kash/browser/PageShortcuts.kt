package app.kash.browser

import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefKeyboardHandler.CefKeyEvent
import org.cef.handler.CefKeyboardHandlerAdapter
import org.cef.misc.BoolRef
import org.cef.misc.EventFlags
import javax.swing.SwingUtilities

/** An editing command of a page, as macOS's Edit menu has them. */
internal enum class EditCommand(val run: (CefFrame) -> Unit) {
    UNDO(CefFrame::undo),
    REDO(CefFrame::redo),
    CUT(CefFrame::cut),
    COPY(CefFrame::copy),
    PASTE(CefFrame::paste),
    SELECT_ALL(CefFrame::selectAll),
}

// The modifiers that make a shortcut: the others (caps lock, the side of the key, the mouse buttons) do not change it. AltGr, on Windows, is Ctrl and
// Alt together: a shortcut of Ctrl alone is not one of AltGr (the characters that it types on an AZERTY keyboard, `@`, `#`, `[`).
private const val MODIFIERS =
    EventFlags.EVENTFLAG_COMMAND_DOWN or EventFlags.EVENTFLAG_SHIFT_DOWN or EventFlags.EVENTFLAG_CONTROL_DOWN or EventFlags.EVENTFLAG_ALT_DOWN

/** Whether KaSH runs on macOS, whose shortcuts are ⌘'s; Ctrl's elsewhere (Windows), as Chrome's. */
internal val IS_MAC: Boolean = System.getProperty("os.name").startsWith("Mac")

/**
 * The editing command of a key press, or null: ⌘Z, ⇧⌘Z, ⌘X, ⌘C, ⌘V, ⌘A, on macOS ([mac]) only: Chromium does them itself on Windows (Ctrl+C…),
 * where they are no menu's.
 *
 * [character] is the key's character without its modifiers, in the keyboard's layout: ⌘A is the key that types `a`, wherever it is (AZERTY,
 * QWERTY).
 */
internal fun editCommandOf(type: CefKeyEvent.EventType, modifiers: Int, character: Char, mac: Boolean = IS_MAC): EditCommand? {
    if (!mac || type != CefKeyEvent.EventType.KEYEVENT_RAWKEYDOWN) return null
    val command = EventFlags.EVENTFLAG_COMMAND_DOWN
    val shifted = command or EventFlags.EVENTFLAG_SHIFT_DOWN
    return when (modifiers and MODIFIERS) {
        command -> when (character.lowercaseChar()) {
            'z' -> EditCommand.UNDO
            'x' -> EditCommand.CUT
            'c' -> EditCommand.COPY
            'v' -> EditCommand.PASTE
            'a' -> EditCommand.SELECT_ALL
            else -> null
        }
        shifted -> if (character.lowercaseChar() == 'z') EditCommand.REDO else null
        else -> null
    }
}

/**
 * A shortcut of KaSH's that a page does not get: KaSH takes it whatever the page shows ([BrowserEngine.onShortcut]). The keys are macOS's, then
 * Windows' (Chrome's on each).
 */
public sealed interface BrowserShortcut {
    /** ⇧⌘K, Ctrl+Shift+K: the search of the contacts and topics. */
    public data object Search : BrowserShortcut

    /** ⌘0, Ctrl+0: the Unread tab. */
    public data object Inbox : BrowserShortcut

    /** ⌘1 to ⌘9, Ctrl+1 to Ctrl+9: the service at [index] (from 0) of the rail. */
    public data class Service(val index: Int) : BrowserShortcut

    /** ⌘+ (or ⌘=), Ctrl++ (or Ctrl+=): the page's zoom one step up. */
    public data object ZoomIn : BrowserShortcut

    /** ⌘−, Ctrl+−: the page's zoom one step down. */
    public data object ZoomOut : BrowserShortcut

    /** ⌘R, Ctrl+R or F5: the page loaded again. */
    public data object Reload : BrowserShortcut

    /** ⌘[, Alt+←: the page before. */
    public data object Back : BrowserShortcut

    /** ⌘], Alt+→: the page after. */
    public data object Forward : BrowserShortcut

    /** ⌥⌘I, Ctrl+Shift+I or F12: the developer tools of the page. */
    public data object DevTools : BrowserShortcut
}

// The key codes of the keypad's + and −, Windows'.
private const val KEY_ADD = 0x6B
private const val KEY_SUBTRACT = 0x6D

// The key codes of the keys of `[` and `]` on a QWERTY keyboard, Windows' (`VK_OEM_4`, `VK_OEM_6`), of the key's place, which Chromium gives for a
// key that is not a letter nor a digit: ⌘[ and ⌘] are those keys too where `[` and `]` are typed with ⌥ (AZERTY, whose keys there are `^` and `$`).
private const val KEY_OPEN_BRACKET = 0xDB
private const val KEY_CLOSE_BRACKET = 0xDD

// The key codes of the digits, Windows' (which Chromium gives on every platform), of the key's place: the key of `1` on an AZERTY keyboard,
// which types `&`, is 1, as Chrome reads its own ⌘1.
private const val KEY_0 = 0x30
private const val KEY_9 = 0x39

// Windows' key codes of the keys that its shortcuts are: a letter's is its capital (of the keyboard's layout: the key that types `k`), the
// `=` and `-` keys' are VK_OEM_PLUS and VK_OEM_MINUS (wherever they are), and the function keys', the arrows' and the keys of a keyboard's
// browser buttons. On Windows, Chromium gives no character with a key press (only with the character that follows it): they are read by their
// codes there.
private const val KEY_I = 0x49
private const val KEY_K = 0x4B
private const val KEY_R = 0x52
private const val KEY_OEM_PLUS = 0xBB
private const val KEY_OEM_MINUS = 0xBD
private const val KEY_F5 = 0x74
private const val KEY_F12 = 0x7B
private const val KEY_LEFT = 0x25
private const val KEY_RIGHT = 0x27
private const val KEY_BROWSER_BACK = 0xA6
private const val KEY_BROWSER_FORWARD = 0xA7
private const val KEY_BROWSER_REFRESH = 0xA8

/**
 * KaSH's shortcut of a key press, or null: ⇧⌘K (the key that types `k`, [character] being read as [editCommandOf]'s), ⌘0 to ⌘9 (by
 * [keyCode], the key's place: the digits are shifted on some layouts), ⌘+ and ⌘− (the keys that type `=` or `+`, `-`, with ⇧ or not, as Chrome's,
 * or the keypad's), and Chrome's for the page: ⌘R, ⌘[ and ⌘] (the keys that type them, or their places on a QWERTY keyboard), ⌥⌘I.
 */
internal fun browserShortcutOf(type: CefKeyEvent.EventType, modifiers: Int, character: Char, keyCode: Int = 0, mac: Boolean = IS_MAC): BrowserShortcut? {
    if (type != CefKeyEvent.EventType.KEYEVENT_RAWKEYDOWN) return null
    if (!mac) return windowsShortcutOf(modifiers, keyCode)
    val command = EventFlags.EVENTFLAG_COMMAND_DOWN
    val pressed = modifiers and MODIFIERS
    if (pressed == command || pressed == command or EventFlags.EVENTFLAG_SHIFT_DOWN) {
        if (character == '=' || character == '+' || keyCode == KEY_ADD) return BrowserShortcut.ZoomIn
        if (character == '-' || keyCode == KEY_SUBTRACT) return BrowserShortcut.ZoomOut
    }
    return when (pressed) {
        command or EventFlags.EVENTFLAG_SHIFT_DOWN -> if (character.lowercaseChar() == 'k') BrowserShortcut.Search else null
        command or EventFlags.EVENTFLAG_ALT_DOWN -> if (character.lowercaseChar() == 'i') BrowserShortcut.DevTools else null
        command -> when {
            keyCode == KEY_0 -> BrowserShortcut.Inbox
            keyCode in KEY_0 + 1..KEY_9 -> BrowserShortcut.Service(keyCode - KEY_0 - 1)
            character.lowercaseChar() == 'r' -> BrowserShortcut.Reload
            character == '[' || keyCode == KEY_OPEN_BRACKET -> BrowserShortcut.Back
            character == ']' || keyCode == KEY_CLOSE_BRACKET -> BrowserShortcut.Forward
            else -> null
        }
        else -> null
    }
}

/**
 * KaSH's shortcut of a key press on Windows, or null, read by its [keyCode] (Windows': Chromium gives no character with a key press there):
 * Ctrl+Shift+K, Ctrl+0 to Ctrl+9 (the keys of the top row), Ctrl++ and Ctrl+− (the keys of `=` and `-`, with Shift or not, and the keypad's), and
 * Chrome's for the page: Ctrl+R and F5, Alt+← and Alt+→, Ctrl+Shift+I and F12, and the browser buttons of a keyboard.
 */
private fun windowsShortcutOf(modifiers: Int, keyCode: Int): BrowserShortcut? {
    val control = EventFlags.EVENTFLAG_CONTROL_DOWN
    val shift = EventFlags.EVENTFLAG_SHIFT_DOWN
    val pressed = modifiers and MODIFIERS
    if (pressed == control || pressed == control or shift) {
        if (keyCode == KEY_OEM_PLUS || keyCode == KEY_ADD) return BrowserShortcut.ZoomIn
        if (keyCode == KEY_OEM_MINUS || keyCode == KEY_SUBTRACT) return BrowserShortcut.ZoomOut
    }
    return when (pressed) {
        0 -> when (keyCode) {
            KEY_F5, KEY_BROWSER_REFRESH -> BrowserShortcut.Reload
            KEY_F12 -> BrowserShortcut.DevTools
            KEY_BROWSER_BACK -> BrowserShortcut.Back
            KEY_BROWSER_FORWARD -> BrowserShortcut.Forward
            else -> null
        }
        control or shift -> when (keyCode) {
            KEY_K -> BrowserShortcut.Search
            KEY_I -> BrowserShortcut.DevTools
            else -> null
        }
        EventFlags.EVENTFLAG_ALT_DOWN -> when (keyCode) {
            KEY_LEFT -> BrowserShortcut.Back
            KEY_RIGHT -> BrowserShortcut.Forward
            else -> null
        }
        control -> when (keyCode) {
            KEY_0 -> BrowserShortcut.Inbox
            in KEY_0 + 1..KEY_9 -> BrowserShortcut.Service(keyCode - KEY_0 - 1)
            KEY_R -> BrowserShortcut.Reload
            else -> null
        }
        else -> null
    }
}

/**
 * The shortcuts of the pages, the client's only keyboard handler (a `CefClient` keeps the first one that it is given, and ignores the others).
 *
 * - KaSH's own ([browserShortcutOf]: ⇧⌘K, ⌘0 to ⌘9, ⌘+ and ⌘−, ⌘R, ⌘[ and ⌘], ⌥⌘I), in a service's page ([isTab]: not in DevTools nor a popup), before the page sees them (`onPreKeyEvent`): they go to [onShortcut], on Swing's thread, whatever the
 *   service does with them, and the page never gets them (Chromium drops the key's release too). JetBrains' JCEF never called `onPreKeyEvent`
 *   (its native code read the value of the `BoolRef` that it made for checking that it was made): `jcef-native/patches/on-pre-key-event.patch`
 *   fixes it. AppKit gives a key with ⌘ to KaSH's window too (AWT's view, which Chromium's is inside): KaSH lets the twin through once
 *   (`ShortcutTwins`).
 * - The editing shortcuts of macOS ([editCommandOf]: ⌘C, ⌘V, ⌘X, ⌘A, ⌘Z, ⇧⌘Z), which do nothing in them otherwise. In Chrome, they are the Edit
 *   menu's: macOS gives a shortcut to the menu bar, whose item sends `copy:` to the focused view. KaSH's menu bar has no Edit menu, and Chromium's
 *   view only gets the key press, which the page does not handle: once the page had its chance (a page that handles the shortcut itself keeps
 *   it), the command is run on the focused frame, as Chrome's menu would.
 */
internal class PageShortcuts(
    private val isTab: (CefBrowser) -> Boolean,
    private val onShortcut: (BrowserShortcut) -> Unit,
) : CefKeyboardHandlerAdapter() {
    override fun onPreKeyEvent(browser: CefBrowser, event: CefKeyEvent, isKeyboardShortcut: BoolRef): Boolean {
        // Only in a service's page: DevTools and the popups are the client's browsers too, where ⌘[ changes DevTools' panel, ⌘R reloads the
        // popup, and KaSH's shortcuts acted on the service of the main window instead.
        if (!isTab(browser)) return false
        val shortcut = browserShortcutOf(event.type, event.modifiers, event.unmodified_character, event.windows_key_code) ?: return false
        // Chromium's thread: KaSH's state is Swing's.
        SwingUtilities.invokeLater { onShortcut(shortcut) }
        return true
    }

    override fun onKeyEvent(browser: CefBrowser, event: CefKeyEvent): Boolean {
        val command = editCommandOf(event.type, event.modifiers, event.unmodified_character) ?: return false
        val frame = browser.focusedFrame ?: browser.mainFrame ?: return false
        command.run(frame)
        return true
    }
}
