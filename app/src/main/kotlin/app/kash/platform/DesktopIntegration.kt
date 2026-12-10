package app.kash.platform

import org.jetbrains.skiko.GraphicsApi
import java.awt.Window
import java.nio.file.Path

/** The systems that KaSH runs on. */
enum class HostSystem { MACOS, WINDOWS, LINUX, OTHER }

/** The system that KaSH runs on, from `os.name`. */
val hostSystem: HostSystem = System.getProperty("os.name").let { name ->
    when {
        name.startsWith("Mac") -> HostSystem.MACOS
        name.startsWith("Windows") -> HostSystem.WINDOWS
        name.startsWith("Linux") -> HostSystem.LINUX
        else -> HostSystem.OTHER
    }
}

/** Whether the system's notifications let KaSH show its own. */
enum class NotificationAuthorization {
    /** The system has not asked the user yet: macOS does when KaSH starts using the Notification Center. */
    NOT_DETERMINED,
    DENIED,
    AUTHORIZED,

    /** Not available (not the application bundle on macOS), or the system did not answer. */
    UNAVAILABLE,
}

/** How macOS shows KaSH's notifications, as the user set it in System Settings › Notifications › KaSH (its alert style): KaSH cannot choose it. */
enum class NotificationAlertStyle {
    /** Not shown on the screen (only in the Notification Center's list). */
    NONE,

    /** Banners, which go away after a few seconds. */
    BANNERS,

    /** Alerts, which stay until they are closed. */
    ALERTS,

    /** Not available, or the system did not answer. */
    UNAVAILABLE,
}

/** The button "Mark as read" of a system's notification ([SystemNotifications.post]): none, its plugin's own, or by opening the conversation. */
enum class MarkReadButton { NONE, DIRECT, BY_OPENING }

/** Whether the system opens KaSH when the user logs in. */
enum class LoginItemStatus {
    NOT_REGISTERED,
    ENABLED,

    /**
     * Registered, but the user has to allow it (macOS's System Settings › General › Login Items; Windows' Task Manager › Startup apps; on Linux,
     * the desktop's startup applications turned it off).
     */
    REQUIRES_APPROVAL,

    /** Registered, but for another copy of KaSH, or macOS cannot find it. */
    NOT_FOUND,

    /** Not the installed application: there is nothing to register. */
    UNAVAILABLE,
}

/**
 * The notifications of the system: macOS's Notification Center, Windows' toasts and notification center, the desktop's on Linux. One notification per message
 * ([post]'s identifier), stacked by its group (a contact's, the thread), which a click gives back.
 */
interface SystemNotifications {
    /** Whether they can be used where KaSH runs (on macOS, only in KaSH.app). */
    val available: Boolean

    /** What [start]'s callback is given, before the group, when the button "Mark as read" of a notification was clicked. */
    val markReadPrefix: String get() = "mark-read:"

    /**
     * Starts receiving the clicks on KaSH's notifications, which [onClick] is given the group of, on a thread of the system (macOS asks the user
     * for the authorization the first time). False when they are unavailable.
     */
    fun start(onClick: (String) -> Unit): Boolean

    /** Whether the user lets KaSH show notifications. May wait for the system: not on Swing's thread. */
    fun authorization(): NotificationAuthorization

    /** How macOS shows them; [NotificationAlertStyle.UNAVAILABLE] elsewhere. May wait for the system: not on Swing's thread. */
    fun alertStyle(): NotificationAlertStyle

    /** Titles the buttons "Mark as read" of the notifications, in KaSH's language: its plugin's own ([direct]), or by opening the conversation. */
    fun setMarkReadTitles(direct: String, byOpening: String)

    /** Shows a notification [identifier] of the group [thread], whose image is [image] (a PNG, its service's icon), once [start] succeeded. */
    fun post(identifier: String, thread: String, title: String, subtitle: String, body: String, sound: Boolean, markRead: MarkReadButton, image: Path?)

    /** Takes the notifications of the group [thread] away, from the screen and from the system's list. */
    fun remove(thread: String)

    /** The groups of KaSH's notifications that the system still shows, those of the last launches too; null when it did not say. Not on Swing's thread. */
    fun delivered(): List<String>?

    /** Opens the system's settings of KaSH's notifications. */
    fun openSettings()
}

/** Whether the system opens KaSH when the user logs in, and making it so. */
interface LoginItem {
    /** May wait for the system: not on Swing's thread. */
    fun status(): LoginItemStatus

    /** False when it did not work. May wait for the system: not on Swing's thread. */
    fun set(enabled: Boolean): Boolean
}

/**
 * What KaSH asks of the system it runs on, which Java does not have: one implementation per system, chosen once ([desktopIntegration]), in
 * `platform/macos`, `platform/windows`, `platform/linux`, and one that knows nothing for the others.
 */
interface DesktopIntegration {
    /** Prepares the process for what the system does to it, at the start of `main`: before Chromium starts. */
    fun prepareProcess() = Unit

    /** Told the API that Skia draws the main window with ([api]), once it is known and whenever it changes: it decides [transparentWindows]. */
    fun mainWindowRenderApi(api: GraphicsApi) = Unit

    /**
     * Whether a window that KaSH opens now can be transparent: its menus' and tooltips' shadows, the search's veil and the notifications' rounded
     * corners are drawn in a transparent margin. Otherwise they are opaque, as big as what they show, with square corners.
     */
    val transparentWindows: Boolean get() = true

    /**
     * Whether KaSH runs as the application that the user installed (KaSH.app, KaSH.exe), not from the build (`./gradlew :app:run`): only it has
     * the login item, and it never opens Chromium's remote debugging.
     */
    val installedApplication: Boolean

    /** Whether KaSH can tell [installedApplication]: when it cannot, what must not be in the installed application is refused too. */
    val knowsInstallation: Boolean

    val notifications: SystemNotifications

    val loginItem: LoginItem

    /**
     * Makes KaSH's window titled [title] not activate KaSH when it is clicked, as the system's notifications do not (KaSH's own notifications),
     * once it is shown.
     */
    fun makeNonactivating(title: String)

    /** Brings [window] to the front and activates KaSH, though another application is in front (a click on one of KaSH's notifications). */
    fun bringToFront(window: Window)

    /** Shows [badge] (a count, a dot, or nothing for null) on KaSH's icon in the Dock or the taskbar, whose button is [window]'s. */
    fun showBadge(window: Window?, badge: String?)

    /**
     * Whether the system is dark, now and whenever it changes, when the system says it; null when Skiko's reading of it ([currentSystemTheme],
     * polled) is the one to follow (macOS, Windows). Skiko reads nothing on Linux.
     */
    fun systemDark(): kotlinx.coroutines.flow.Flow<Boolean>? = null

    /** Where the desktop puts the buttons of the windows (Linux's title bars draw them: [app.kash.ui.KashTitleBar]); may start a program. */
    fun windowButtonLayout(): app.kash.ui.WindowButtonLayout = app.kash.ui.WindowButtonLayout.DEFAULT

    /**
     * The path of a zip ([folder] false) or of a folder that the user chooses in the system's own dialog titled [title], over [window], or null.
     * Waits for the user: on Swing's thread, as AWT's dialogs.
     */
    fun choose(window: Window?, title: String, folder: Boolean): String? = chooseWithAwt(window, title, folder)
}

/** The path of a zip ([folder] false) or a folder chosen in AWT's dialog of files ([DesktopIntegration.choose]), or null. */
internal fun chooseWithAwt(window: Window?, title: String, folder: Boolean, folderProperty: String? = null): String? {
    val dialog = java.awt.FileDialog(window as? java.awt.Frame, title, java.awt.FileDialog.LOAD)
    if (!folder) {
        // macOS's dialog takes the filter; Windows' only takes a pattern as the file's name.
        dialog.setFilenameFilter { _, name -> name.endsWith(".zip", ignoreCase = true) }
        if (hostSystem == HostSystem.WINDOWS) dialog.file = "*.zip"
    }
    if (folder && folderProperty != null) System.setProperty(folderProperty, "true")
    try {
        dialog.isVisible = true
    } finally {
        if (folder && folderProperty != null) System.clearProperty(folderProperty)
    }
    val name = dialog.file ?: return null
    return java.io.File(dialog.directory, name).absolutePath
}

/** The integration of the system that KaSH runs on. */
val desktopIntegration: DesktopIntegration by lazy {
    when (hostSystem) {
        HostSystem.MACOS -> app.kash.platform.macos.MacosDesktopIntegration
        HostSystem.WINDOWS -> app.kash.platform.windows.WindowsDesktopIntegration
        HostSystem.LINUX -> app.kash.platform.linux.LinuxDesktopIntegration
        HostSystem.OTHER -> UnknownDesktopIntegration
    }
}

/** A system that KaSH knows nothing of: no notifications of its own, no login item, and windows as AWT makes them. */
object UnknownDesktopIntegration : DesktopIntegration {
    override val installedApplication = false
    override val knowsInstallation = false
    override val notifications = object : SystemNotifications {
        override val available = false
        override fun start(onClick: (String) -> Unit) = false
        override fun authorization() = NotificationAuthorization.UNAVAILABLE
        override fun alertStyle() = NotificationAlertStyle.UNAVAILABLE
        override fun setMarkReadTitles(direct: String, byOpening: String) = Unit
        override fun post(identifier: String, thread: String, title: String, subtitle: String, body: String, sound: Boolean, markRead: MarkReadButton, image: Path?) = Unit
        override fun remove(thread: String) = Unit
        override fun delivered(): List<String>? = null
        override fun openSettings() = Unit
    }
    override val loginItem = object : LoginItem {
        override fun status() = LoginItemStatus.UNAVAILABLE
        override fun set(enabled: Boolean) = false
    }

    override fun makeNonactivating(title: String) = Unit

    override fun bringToFront(window: Window) {
        window.toFront()
        window.requestFocus()
    }

    override fun showBadge(window: Window?, badge: String?) = Unit
}
