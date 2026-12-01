package app.kash.browser

import org.cef.handler.CefKeyboardHandler.CefKeyEvent.EventType
import org.cef.misc.EventFlags
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PageShortcutsTest {
    private val command = EventFlags.EVENTFLAG_COMMAND_DOWN
    private val control = EventFlags.EVENTFLAG_CONTROL_DOWN
    private val shift = EventFlags.EVENTFLAG_SHIFT_DOWN
    private val alt = EventFlags.EVENTFLAG_ALT_DOWN
    private val down = EventType.KEYEVENT_RAWKEYDOWN

    // macOS's shortcuts, whatever system runs the tests; Windows' are `windows`.
    private fun editCommandOf(type: EventType, modifiers: Int, character: Char) = app.kash.browser.editCommandOf(type, modifiers, character, mac = true)

    private fun browserShortcutOf(type: EventType, modifiers: Int, character: Char, keyCode: Int = 0) =
        app.kash.browser.browserShortcutOf(type, modifiers, character, keyCode, mac = true)

    // Windows' shortcuts: Chromium gives no character with a key press there, only its code.
    private fun windows(modifiers: Int, keyCode: Int, type: EventType = down) = app.kash.browser.browserShortcutOf(type, modifiers, '\u0000', keyCode, mac = false)

    @Test
    fun windowsShortcutsAreCtrlsAndChromes() {
        assertEquals(BrowserShortcut.Search, windows(control or shift, 0x4B))
        assertEquals(BrowserShortcut.Inbox, windows(control, 0x30))
        assertEquals(BrowserShortcut.Service(0), windows(control, 0x31))
        assertEquals(BrowserShortcut.Service(8), windows(control, 0x39))
        assertEquals(BrowserShortcut.ZoomIn, windows(control, 0xBB))
        assertEquals(BrowserShortcut.ZoomIn, windows(control or shift, 0xBB))
        assertEquals(BrowserShortcut.ZoomIn, windows(control, 0x6B))
        assertEquals(BrowserShortcut.ZoomOut, windows(control, 0xBD))
        assertEquals(BrowserShortcut.ZoomOut, windows(control, 0x6D))
        assertEquals(BrowserShortcut.Reload, windows(control, 0x52))
        assertEquals(BrowserShortcut.Reload, windows(0, 0x74))
        assertEquals(BrowserShortcut.Back, windows(alt, 0x25))
        assertEquals(BrowserShortcut.Forward, windows(alt, 0x27))
        assertEquals(BrowserShortcut.DevTools, windows(control or shift, 0x49))
        assertEquals(BrowserShortcut.DevTools, windows(0, 0x7B))
        // ⌘ (the Windows key) is not Ctrl, AltGr (Ctrl and Alt) types characters, and Ctrl+K is the page's (Slack's quick switcher).
        assertNull(windows(command or shift, 0x4B))
        assertNull(windows(control or alt, 0x30))
        assertNull(windows(control or alt or shift, 0x4B))
        assertNull(windows(control, 0x4B))
        assertNull(windows(control, 0x43))
        // Only the press.
        assertNull(windows(control, 0x52, EventType.KEYEVENT_KEYUP))
        // Chromium copies and pastes itself on Windows.
        assertNull(app.kash.browser.editCommandOf(down, control, 'c', mac = false))
        assertNull(app.kash.browser.editCommandOf(down, command, 'c', mac = false))
    }

    @Test
    fun theShortcutsOfTheEditMenuAreItsCommands() {
        assertEquals(EditCommand.COPY, editCommandOf(down, command, 'c'))
        assertEquals(EditCommand.PASTE, editCommandOf(down, command, 'v'))
        assertEquals(EditCommand.CUT, editCommandOf(down, command, 'x'))
        assertEquals(EditCommand.SELECT_ALL, editCommandOf(down, command, 'a'))
        assertEquals(EditCommand.UNDO, editCommandOf(down, command, 'z'))
        assertEquals(EditCommand.REDO, editCommandOf(down, command or EventFlags.EVENTFLAG_SHIFT_DOWN, 'z'))
    }

    @Test
    fun capsLockAndTheSideOfTheKeyChangeNothing() {
        val flags = command or EventFlags.EVENTFLAG_CAPS_LOCK_ON or EventFlags.EVENTFLAG_IS_LEFT
        assertEquals(EditCommand.COPY, editCommandOf(down, flags, 'C'))
    }

    @Test
    fun otherKeysModifiersAndEventsAreNotCommands() {
        assertNull(editCommandOf(down, command, 'q'))
        // ⇧⌘V (paste and match style in some applications) and ⌥⌘C are the page's.
        assertNull(editCommandOf(down, command or EventFlags.EVENTFLAG_SHIFT_DOWN, 'v'))
        assertNull(editCommandOf(down, command or EventFlags.EVENTFLAG_ALT_DOWN, 'c'))
        assertNull(editCommandOf(down, EventFlags.EVENTFLAG_CONTROL_DOWN, 'c'))
        assertNull(editCommandOf(down, EventFlags.EVENTFLAG_NONE, 'c'))
        // Only the press: the release and the character would run it again.
        assertNull(editCommandOf(EventType.KEYEVENT_KEYUP, command, 'c'))
        assertNull(editCommandOf(EventType.KEYEVENT_CHAR, command, 'c'))
    }

    @Test
    fun shiftCommandKIsTheSearchWhateverTheLayoutAndCapsLock() {
        val shifted = command or EventFlags.EVENTFLAG_SHIFT_DOWN
        assertEquals(BrowserShortcut.Search, browserShortcutOf(down, shifted, 'k'))
        assertEquals(BrowserShortcut.Search, browserShortcutOf(down, shifted or EventFlags.EVENTFLAG_CAPS_LOCK_ON, 'K'))
        // ⌘K is the page's own (Slack's quick switcher), ⌥⇧⌘K and ⌃⇧K are not KaSH's.
        assertNull(browserShortcutOf(down, command, 'k'))
        assertNull(browserShortcutOf(down, shifted or EventFlags.EVENTFLAG_ALT_DOWN, 'k'))
        assertNull(browserShortcutOf(down, EventFlags.EVENTFLAG_CONTROL_DOWN or EventFlags.EVENTFLAG_SHIFT_DOWN, 'k'))
        assertNull(browserShortcutOf(down, shifted, 'f'))
        assertNull(browserShortcutOf(EventType.KEYEVENT_KEYUP, shifted, 'k'))
        assertNull(browserShortcutOf(EventType.KEYEVENT_CHAR, shifted, 'k'))
    }

    @Test
    fun commandAndADigitAreTheUnreadTabAndTheServicesByTheKeysPlace() {
        // The key of 1, whatever it types (`&` on an AZERTY keyboard).
        assertEquals(BrowserShortcut.Service(0), browserShortcutOf(down, command, '&', 0x31))
        assertEquals(BrowserShortcut.Service(8), browserShortcutOf(down, command, '9', 0x39))
        assertEquals(BrowserShortcut.Inbox, browserShortcutOf(down, command, '0', 0x30))
        // With another modifier, or without ⌘, they are the page's.
        assertNull(browserShortcutOf(down, command or EventFlags.EVENTFLAG_SHIFT_DOWN, '1', 0x31))
        assertNull(browserShortcutOf(down, command or EventFlags.EVENTFLAG_ALT_DOWN, '1', 0x31))
        assertNull(browserShortcutOf(down, EventFlags.EVENTFLAG_NONE, '1', 0x31))
        assertNull(browserShortcutOf(down, command, 'a', 0x41))
        assertNull(browserShortcutOf(EventType.KEYEVENT_KEYUP, command, '1', 0x31))
    }

    @Test
    fun commandPlusAndMinusZoomThePage() {
        assertEquals(BrowserShortcut.ZoomIn, browserShortcutOf(down, command, '=', 0xBB))
        assertEquals(BrowserShortcut.ZoomIn, browserShortcutOf(down, command or EventFlags.EVENTFLAG_SHIFT_DOWN, '+', 0xBB))
        assertEquals(BrowserShortcut.ZoomOut, browserShortcutOf(down, command, '-', 0xBD))
        // The keypad's.
        assertEquals(BrowserShortcut.ZoomIn, browserShortcutOf(down, command, '+', 0x6B))
        assertEquals(BrowserShortcut.ZoomOut, browserShortcutOf(down, command, '-', 0x6D))
        // Not without ⌘, nor with ⌥.
        assertNull(browserShortcutOf(down, EventFlags.EVENTFLAG_NONE, '=', 0xBB))
        assertNull(browserShortcutOf(down, command or EventFlags.EVENTFLAG_ALT_DOWN, '-', 0xBD))
    }

    @Test
    fun chromesShortcutsOfThePageAreKashs() {
        assertEquals(BrowserShortcut.Reload, browserShortcutOf(down, command, 'r', 0x52))
        assertEquals(BrowserShortcut.Back, browserShortcutOf(down, command, '[', 0xDB))
        assertEquals(BrowserShortcut.Forward, browserShortcutOf(down, command, ']', 0xDD))
        // On an AZERTY keyboard, the keys at the places of `[` and `]` (`^` and `$`), and the characters typed with ⌥ elsewhere.
        assertEquals(BrowserShortcut.Back, browserShortcutOf(down, command, '^', 0xDB))
        assertEquals(BrowserShortcut.Forward, browserShortcutOf(down, command, '$', 0xDD))
        assertEquals(BrowserShortcut.DevTools, browserShortcutOf(down, command or EventFlags.EVENTFLAG_ALT_DOWN, 'i', 0x49))
        // ⇧⌘R, ⌘I (a page's italic) and ⌥R are the page's.
        assertNull(browserShortcutOf(down, command or EventFlags.EVENTFLAG_SHIFT_DOWN, 'r', 0x52))
        assertNull(browserShortcutOf(down, command, 'i', 0x49))
        assertNull(browserShortcutOf(down, EventFlags.EVENTFLAG_ALT_DOWN, 'r', 0x52))
    }
}
