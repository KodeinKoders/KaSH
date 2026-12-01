package app.kash.windows

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.ValueLayout
import java.nio.file.Path

/** Whether kash_windows.dll could be loaded: without it, the notifications of Windows, the login item and the non-activating windows are not there. */
public val windowsLibraryLoaded: Boolean by lazy {
    WindowsLibrary.function("kash_notifications_authorization", FunctionDescriptor.of(ValueLayout.JAVA_INT)) != null
}

/** Whether the user lets KaSH's toasts be shown (Settings › System › Notifications). */
public enum class ToastSetting {
    ENABLED,

    /** Turned off, for KaSH, for every application, or by a policy. */
    DISABLED,

    /** Not started, or Windows did not answer. */
    UNAVAILABLE,
}

/** The button "Mark as read" of a toast ([WindowsNotifications.post]): none, its plugin's own, or by opening the conversation. */
public enum class ToastMarkRead { NONE, DIRECT, BY_OPENING }

/** The notifications of Windows: toasts, which the notification center keeps once they are gone from the screen. */
public object WindowsNotifications {
    private val start = WindowsLibrary.function(
        "kash_notifications_start",
        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS),
    )
    private val authorization = WindowsLibrary.function("kash_notifications_authorization", FunctionDescriptor.of(ValueLayout.JAVA_INT))
    private val post = WindowsLibrary.function(
        "kash_notifications_post",
        FunctionDescriptor.ofVoid(
            ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
        ),
    )
    private val remove = WindowsLibrary.function("kash_notifications_remove", FunctionDescriptor.ofVoid(ValueLayout.ADDRESS))
    private val delivered = WindowsLibrary.function(
        "kash_notifications_delivered",
        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
    )
    private val markReadTitles = WindowsLibrary.function(
        "kash_notifications_set_mark_read_titles",
        FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.ADDRESS),
    )

    /** What [start]'s callback is given, before the group, when the button "Mark as read" of a toast was clicked. */
    public const val MARK_READ_PREFIX: String = "mark-read:"

    @Volatile
    private var started = false

    /**
     * Registers KaSH as the application [id] (its AppUserModelID), named [name] with the image [icon] in the toasts and Windows' settings, for the
     * current user (an application that is not an MSIX package must, to show toasts), and starts giving [onClick] the group of a toast that is
     * clicked, on a thread of Windows. False when the toasts are unavailable.
     */
    public fun start(id: String, name: String, icon: Path?, onClick: (String) -> Unit): Boolean {
        val function = start ?: return false
        Arena.ofConfined().use { arena ->
            started = (function.invoke(
                WindowsLibrary.cString(arena, id), WindowsLibrary.cString(arena, name), WindowsLibrary.cString(arena, icon?.toString().orEmpty()),
                WindowsLibrary.stringCallback(onClick),
            ) as Int) == 1
        }
        return started
    }

    /** Whether the user lets KaSH show toasts, once [start] succeeded. */
    public fun setting(): ToastSetting = when (authorization?.invoke() as Int?) {
        2 -> ToastSetting.ENABLED
        1 -> ToastSetting.DISABLED
        else -> ToastSetting.UNAVAILABLE
    }

    /** Titles the buttons of the toasts of a conversation ([post]'s `markRead`), in KaSH's language. */
    public fun setMarkReadTitles(direct: String, byOpening: String) {
        val function = markReadTitles ?: return
        Arena.ofConfined().use { arena -> function.invoke(WindowsLibrary.cString(arena, direct), WindowsLibrary.cString(arena, byOpening)) }
    }

    /**
     * Shows a toast [identifier] (one per message) of the group [thread] (a contact's), once [start] succeeded. [thread] is what [start]'s callback
     * is given when it is clicked, after [MARK_READ_PREFIX] when its button [markRead] is; [image] (a PNG, its service's icon) is shown at its left,
     * and has to stay there as long as the notification center shows it.
     */
    public fun post(
        identifier: String, thread: String, title: String, subtitle: String, body: String, sound: Boolean,
        markRead: ToastMarkRead = ToastMarkRead.NONE, image: Path? = null,
    ) {
        val function = post ?: return
        if (!started) return
        Arena.ofConfined().use { arena ->
            function.invoke(
                WindowsLibrary.cString(arena, identifier),
                WindowsLibrary.cString(arena, thread),
                WindowsLibrary.cString(arena, title),
                WindowsLibrary.cString(arena, subtitle),
                WindowsLibrary.cString(arena, body),
                if (sound) 1 else 0,
                markRead.ordinal,
                WindowsLibrary.cString(arena, image?.toString().orEmpty()),
            )
        }
    }

    /** Takes the toasts of the group [thread] away (every message's), from the screen and from the notification center, once [start] succeeded. */
    public fun remove(thread: String) {
        val function = remove ?: return
        if (!started) return
        Arena.ofConfined().use { arena -> function.invoke(WindowsLibrary.cString(arena, thread)) }
    }

    /** The groups of KaSH's toasts that the notification center still shows, those of the last launches too, once [start] succeeded; null when Windows did not say. */
    public fun delivered(): List<String>? {
        val function = delivered ?: return null
        if (!started) return null
        var size = 64 * 1024
        repeat(2) {
            Arena.ofConfined().use { arena ->
                val buffer = arena.allocate(size.toLong())
                val length = function.invoke(buffer, size) as Int
                if (length < 0) return null
                if (length < size) return buffer.getString(0).split('\u001F').filter(String::isNotEmpty).distinct()
                // More than the buffer: once more, with room for them.
                size = length + 1
            }
        }
        return null
    }
}

/** Whether Windows starts KaSH when the user logs in. */
public enum class StartupStatus {
    NOT_REGISTERED,
    ENABLED,

    /** Registered, but turned off by the user (Task Manager › Startup apps, Settings › Apps › Startup). */
    DISABLED_BY_USER,

    /** Registered for another program than this one (another copy of KaSH). */
    OTHER_PROGRAM,

    /** kash_windows.dll is not there. */
    UNAVAILABLE,
}

/** KaSH as a program that Windows starts when the user logs in: a value of the current user's Run key. */
public object WindowsStartup {
    private val status = WindowsLibrary.function("kash_login_item_status", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
    private val set = WindowsLibrary.function(
        "kash_login_item_set",
        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
    )

    /** Whether Windows starts [command] (the program and its arguments, as a command line) under the name [name]. */
    public fun status(name: String, command: String): StartupStatus {
        val function = status ?: return StartupStatus.UNAVAILABLE
        val result = Arena.ofConfined().use { arena -> function.invoke(WindowsLibrary.cString(arena, name), WindowsLibrary.cString(arena, command)) as Int }
        return when (result) {
            0 -> StartupStatus.NOT_REGISTERED
            1 -> StartupStatus.ENABLED
            2 -> StartupStatus.DISABLED_BY_USER
            3 -> StartupStatus.OTHER_PROGRAM
            else -> StartupStatus.UNAVAILABLE
        }
    }

    /** Makes Windows start [command] under the name [name] when the user logs in, or not. False when it did not work. */
    public fun set(name: String, command: String, enabled: Boolean): Boolean {
        val function = set ?: return false
        return Arena.ofConfined().use { arena ->
            function.invoke(WindowsLibrary.cString(arena, name), WindowsLibrary.cString(arena, command), if (enabled) 1 else 0) as Int
        } == 1
    }
}

/** KaSH's windows, as Windows has them. */
public object WindowsWindows {
    private val nonactivating = WindowsLibrary.function("kash_window_make_nonactivating", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS))
    private val toFront = WindowsLibrary.function("kash_window_to_front", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS))

    /**
     * Makes KaSH's windows titled [title] not activate KaSH when they are clicked (`WS_EX_NOACTIVATE`), and keeps them out of the taskbar: the
     * number of windows that changed.
     */
    public fun makeNonactivating(title: String): Int {
        val function = nonactivating ?: return 0
        return Arena.ofConfined().use { arena -> function.invoke(WindowsLibrary.cString(arena, title)) as Int }
    }

    /** Brings KaSH's window titled [title] to the front, though another program has it. False when it could not. */
    public fun toFront(title: String): Boolean {
        val function = toFront ?: return false
        return Arena.ofConfined().use { arena -> function.invoke(WindowsLibrary.cString(arena, title)) as Int } == 1
    }
}

/** Windows' own dialogs. */
public object WindowsDialogs {
    private val chooseFolder = WindowsLibrary.function(
        "kash_choose_folder",
        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
    )

    /** Whether [chooseFolder] can show Windows' dialog. */
    public val canChooseFolder: Boolean get() = chooseFolder != null

    /**
     * The folder that the user chooses in Windows' own dialog titled [title], over KaSH's window in front; null when they cancel or the dialog
     * cannot be shown. Waits for the user.
     */
    public fun chooseFolder(title: String): String? {
        val function = chooseFolder ?: return null
        var size = 4096
        repeat(2) {
            Arena.ofConfined().use { arena ->
                val buffer = arena.allocate(size.toLong())
                val length = function.invoke(WindowsLibrary.cString(arena, title), buffer, size) as Int
                if (length <= 0) return null
                if (length < size) return buffer.getString(0)
                size = length + 1
            }
        }
        return null
    }
}

/** What KaSH changes of the JVM's behaviour on Windows. */
public object WindowsJvm {
    private val filterExceptions = WindowsLibrary.function("kash_filter_jvm_exceptions", FunctionDescriptor.of(ValueLayout.JAVA_INT))

    /**
     * Keeps the JVM of Windows ARM64 from stopping KaSH at an exception that a library raises and catches itself (JDK-8348862: its handler reports
     * every exception of an error's severity as a crash, before the code that raised it can catch it; Chromium's threads raise some at its
     * start). Before Chromium starts. 1 when it was done, 0 when there was nothing to do (not ARM64, or another JVM), -1 when it failed.
     */
    public fun filterExceptions(): Int = filterExceptions?.invoke() as Int? ?: 0
}
