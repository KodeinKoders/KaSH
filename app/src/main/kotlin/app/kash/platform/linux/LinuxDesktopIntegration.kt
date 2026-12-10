package app.kash.platform.linux

import app.kash.core.desktopString
import app.kash.core.execArgument
import app.kash.core.parseDesktopEntry
import app.kash.platform.DesktopIntegration
import app.kash.platform.LoginItem
import app.kash.platform.LoginItemStatus
import app.kash.platform.MarkReadButton
import app.kash.platform.NotificationAlertStyle
import app.kash.platform.NotificationAuthorization
import app.kash.platform.SystemNotifications
import app.kash.ui.WindowButtonLayout
import app.kash.ui.parseButtonLayout
import app.kash.update.DESKTOP_ENTRY_FILE
import app.kash.update.LinuxInstallPlace
import app.kash.update.LinuxPlaces
import app.kash.update.desktopEntryLaunches
import app.kash.update.linuxInstallPlace
import app.kash.update.runningLinuxCopy
import app.kash.update.withoutLauncherVariables
import app.kash.update.writeDesktopFile
import kotlinx.coroutines.flow.Flow
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.jetbrains.skiko.GraphicsApi
import org.slf4j.LoggerFactory
import java.awt.Window
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

private val logger = LoggerFactory.getLogger("app.kash.platform.linux.LinuxDesktopIntegration")

/**
 * Linux, as KaTTY asks it of the desktop: through D-Bus, with dbus-java ([sessionBus]). The notifications are the desktop's
 * (`org.freedesktop.Notifications`: GNOME's, KDE's…), the badge is the dock's (`com.canonical.Unity.LauncherEntry`, which Ubuntu's dock and KDE's
 * task manager read), the login item an entry of XDG's autostart folder, the theme the settings portal's ([portalDarkAppearance]) and the folders
 * and files are chosen with the desktop's own dialog ([choosePortalFile]).
 *
 * KaSH is the installed application when it runs from where it installs itself (`~/.local/share/KaSH-app`, see `LinuxInstall.kt`): only that copy
 * has a menu entry, which the dock's badge and the notifications name, and a place that the login item can start.
 */
object LinuxDesktopIntegration : DesktopIntegration {
    private val places = LinuxPlaces.of()

    // Read once: the copy that runs does not move while it runs.
    private val place: LinuxInstallPlace by lazy { linuxInstallPlace(runningLinuxCopy(), places) }

    override val installedApplication: Boolean get() = place is LinuxInstallPlace.Installed

    /** From Gradle KaSH knows it is not installed; an archive unpacked elsewhere is a copy that is neither, which is refused what the installed one is. */
    override val knowsInstallation: Boolean get() = place !is LinuxInstallPlace.NotInstalled

    @Volatile
    private var opaqueWindows = true

    override val transparentWindows: Boolean get() = !opaqueWindows

    /**
     * Skia draws a transparent window only with a GPU: its software renderers do not keep the transparency off macOS (as on Windows, see
     * `WindowsDesktopIntegration`), and in the VM where KaSH was ported Skiko had no OpenGL and drew in software. A window is transparent only
     * when the main window is drawn with OpenGL (not tried: no OpenGL was seen).
     */
    override fun mainWindowRenderApi(api: GraphicsApi) {
        val opaque = api != GraphicsApi.OPENGL
        if (opaque != opaqueWindows) logger.info("The main window is drawn with {}: KaSH's other windows are {}", api, if (opaque) "opaque" else "transparent")
        opaqueWindows = opaque
    }

    // One connection for the notifications and the badge, made on first use (off Swing's thread: it may wait for the bus), kept while KaSH runs.
    private val bus: DBusConnection? by lazy {
        try {
            sessionBus()
        } catch (e: Throwable) {
            logger.info("No session bus: the desktop's notifications, the dock's badge and the theme are not available ({})", e.toString())
            null
        }
    }

    override val notifications: SystemNotifications = FreedesktopNotifications(::bus) { if (installedApplication) DESKTOP_ENTRY_FILE.removeSuffix(".desktop") else null }

    override val loginItem: LoginItem = AutostartLoginItem(
        entry = autostartEntry(),
        launcher = { (place as? LinuxInstallPlace.Installed)?.copy?.launcher },
        folder = places.app,
    )

    /** KaSH's own notifications are not focusable (`focusable = false`, which AWT gives X11 as the hint that the window takes no input). */
    override fun makeNonactivating(title: String) = Unit

    override fun bringToFront(window: Window) {
        if (window is java.awt.Frame && window.extendedState and java.awt.Frame.ICONIFIED != 0) {
            window.extendedState = window.extendedState and java.awt.Frame.ICONIFIED.inv()
        }
        window.toFront()
        window.requestFocus()
    }

    override fun choose(window: Window?, title: String, folder: Boolean): String? =
        when (val choice = choosePortalFile(title, null, directory = folder)) {
            null -> app.kash.platform.chooseWithAwt(window, title, folder)
            else -> choice.path
        }

    /**
     * The count of the dock's icon, through Unity's launcher API: a signal that names the application by its menu entry
     * (`application://kash.desktop`), so only the installed copy has one. A dot is a count that is not a number: the API has none, so it shows
     * nothing.
     */
    override fun showBadge(window: Window?, badge: String?) {
        if (!installedApplication) return
        val count = badge?.trim()?.toLongOrNull()
        Thread.ofVirtual().name("kash-badge").start {
            val connection = bus ?: return@start
            runCatching {
                val properties = mapOf<String, Variant<*>>("count" to Variant(count ?: 0L), "count-visible" to Variant(count != null && count > 0))
                connection.sendMessage(LauncherEntry.Update(LAUNCHER_PATH, "application://$DESKTOP_ENTRY_FILE", properties))
                logger.debug("Dock badge: {}", badge)
            }.onFailure { logger.warn("The dock's badge could not be shown", it) }
        }
    }

    override fun systemDark(): Flow<Boolean> = portalDarkAppearance()

    /** GNOME's layout of the buttons (`button-layout`), read with `gsettings`; the three on the right when it says nothing. */
    override fun windowButtonLayout(): WindowButtonLayout {
        val output = try {
            val builder = ProcessBuilder("gsettings", "get", "org.gnome.desktop.wm.preferences", "button-layout")
                .redirectErrorStream(true).redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
            withoutLauncherVariables(builder.environment())
            val process = builder.start()
            val text = process.inputStream.bufferedReader().readText()
            if (!process.waitFor(GSETTINGS_TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)) {
                process.destroyForcibly()
                null
            } else {
                text.takeIf { process.exitValue() == 0 }
            }
        } catch (_: Exception) {
            null
        }
        if (output == null) {
            logger.debug("No button layout from gsettings: the buttons of the windows are on the right")
            return WindowButtonLayout.DEFAULT
        }
        return parseButtonLayout(output)
    }

    /** The autostart entry of KaSH: `$XDG_CONFIG_HOME/autostart/kash.desktop`. */
    fun autostartEntry(environment: Map<String, String> = System.getenv(), home: Path = Paths.get(System.getProperty("user.home"))): Path {
        val config = environment["XDG_CONFIG_HOME"]?.takeIf { it.isNotBlank() }?.let { Paths.get(it) } ?: home.resolve(".config")
        return config.resolve("autostart").resolve(DESKTOP_ENTRY_FILE)
    }

    /** Opens the desktop's settings of the notifications: GNOME's (`gnome-control-center notifications`), KDE's (`kcmshell6 kcm_notifications`). */
    internal fun openNotificationSettings() {
        val commands = listOf(listOf("gnome-control-center", "notifications"), listOf("systemsettings", "kcm_notifications"), listOf("kcmshell6", "kcm_notifications"))
        val path = (System.getenv("PATH") ?: "/usr/bin:/bin").split(':')
        val command = commands.firstOrNull { command -> path.any { File(it, command[0]).canExecute() } } ?: return
        runCatching {
            val builder = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
            withoutLauncherVariables(builder.environment())
            builder.start()
        }.onFailure { logger.warn("The settings of the notifications could not be opened", it) }
    }

    private const val GSETTINGS_TIMEOUT_S = 2L
    private const val LAUNCHER_PATH = "/app/kash/LauncherEntry"
}

/** Unity's launcher API, of which only the signal that sets the count of the dock's icon. */
@DBusInterfaceName("com.canonical.Unity.LauncherEntry")
internal interface LauncherEntry : DBusInterface {
    class Update(path: String, val appUri: String, val properties: Map<String, @JvmSuppressWildcards Variant<*>>) : DBusSignal(path, appUri, properties)
}

/** The notifications of the desktop, as the Desktop Notifications Specification has them, of which only what KaSH calls. */
@DBusInterfaceName("org.freedesktop.Notifications")
@Suppress("FunctionName") // D-Bus's names.
internal interface DesktopNotifications : DBusInterface {
    fun GetCapabilities(): List<String>

    fun Notify(
        appName: String,
        replacesId: UInt32,
        appIcon: String,
        summary: String,
        body: String,
        actions: List<String>,
        hints: Map<String, @JvmSuppressWildcards Variant<*>>,
        expireTimeout: Int,
    ): UInt32

    fun CloseNotification(id: UInt32)

    /** A button of the notification [id], or the notification itself (`default`), was clicked. */
    class ActionInvoked(path: String, val id: UInt32, val actionKey: String) : DBusSignal(path, id, actionKey)

    /** The notification [id] went: expired (1), closed by the user (2), by a call (3). */
    class NotificationClosed(path: String, val id: UInt32, val reason: UInt32) : DBusSignal(path, id, reason)
}

/**
 * The desktop's notifications: one per message (the desktop stacks those of KaSH), each knowing its group (the thread, a contact's), which a click
 * on it or on its button "Mark as read" gives back. The desktop keeps no list that KaSH can read: [delivered] is not known.
 *
 * Every call to the desktop is a round trip on D-Bus, which KaSH makes on a thread of its own ([worker], in their order), never on Swing's, where
 * [available], [post] and [remove] are called: [available] says what the connection, made when KaSH starts, found.
 */
internal class FreedesktopNotifications(
    private val bus: () -> DBusConnection?,
    /** The id of KaSH's menu entry (`kash`) when it has one: the desktop then shows its name and icon, and groups the notifications under it. */
    private val desktopEntry: () -> String?,
) : SystemNotifications {
    private val threads = ConcurrentHashMap<Long, String>()
    @Volatile
    private var server: DesktopNotifications? = null
    @Volatile
    private var capabilities: Set<String> = emptySet()
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "kash-notifications").apply { isDaemon = true } }

    init {
        // At once: Settings and the first notification read [available].
        worker.execute { remote() }
    }
    private var direct = "Mark as read"
    private var byOpening = "Mark as read (by opening it)"

    override val available: Boolean get() = server != null

    @Synchronized
    private fun remote(): DesktopNotifications? {
        server?.let { return it }
        val connection = bus() ?: return null
        return try {
            val remote = connection.getRemoteObject(BUS_NAME, PATH, DesktopNotifications::class.java)
            capabilities = remote.GetCapabilities().toSet()
            logger.info("The desktop's notifications can: {}", capabilities.sorted().joinToString())
            server = remote
            remote
        } catch (e: Throwable) {
            logger.info("The desktop has no notification service ({})", e.toString())
            null
        }
    }

    override fun start(onClick: (String) -> Unit): Boolean {
        if (server == null) return false
        worker.execute { listen(onClick) }
        return true
    }

    private fun listen(onClick: (String) -> Unit) {
        val connection = bus() ?: return
        try {
            connection.addSigHandler(DesktopNotifications.ActionInvoked::class.java) { signal ->
                val thread = threads[signal.id.toLong()] ?: return@addSigHandler
                when (signal.actionKey) {
                    ACTION_DEFAULT -> onClick(thread)
                    ACTION_MARK_READ -> onClick(markReadPrefix + thread)
                }
            }
            connection.addSigHandler(DesktopNotifications.NotificationClosed::class.java) { signal -> threads.remove(signal.id.toLong()) }
        } catch (e: Throwable) {
            logger.warn("The clicks on the desktop's notifications cannot be received", e)
        }
    }

    /** The desktop's settings say whether KaSH may notify, which it does not tell: a desktop that has the service lets KaSH ask. */
    override fun authorization() = if (remote() != null) NotificationAuthorization.AUTHORIZED else NotificationAuthorization.UNAVAILABLE

    override fun alertStyle() = NotificationAlertStyle.UNAVAILABLE

    override fun setMarkReadTitles(direct: String, byOpening: String) {
        this.direct = direct
        this.byOpening = byOpening
    }

    override fun post(identifier: String, thread: String, title: String, subtitle: String, body: String, sound: Boolean, markRead: MarkReadButton, image: Path?) {
        worker.execute { notify(thread, title, subtitle, body, sound, markRead, image) }
    }

    private fun notify(thread: String, title: String, subtitle: String, body: String, sound: Boolean, markRead: MarkReadButton, image: Path?) {
        val remote = remote() ?: return
        val actions = buildList {
            add(ACTION_DEFAULT)
            add("")
            if (ACTION_CAPABILITY in capabilities && markRead != MarkReadButton.NONE) {
                add(ACTION_MARK_READ)
                add(if (markRead == MarkReadButton.BY_OPENING) byOpening else direct)
            }
        }
        val hints = buildMap<String, Variant<*>> {
            put("category", Variant("im.received"))
            desktopEntry()?.let { put("desktop-entry", Variant(it)) }
            image?.let { put("image-path", Variant(it.toUri().toString())) }
            if (sound) put("sound-name", Variant("message-new-instant")) else put("suppress-sound", Variant(true))
        }
        // The service and the count (`WhatsApp · 3 unread`) on a line of their own, as the subtitle of macOS's notifications.
        val text = listOf(subtitle, body).filter { it.isNotBlank() }.joinToString("\n")
        try {
            val id = remote.Notify(APP_NAME, UInt32(0), "", title, if (MARKUP_CAPABILITY in capabilities) escapeMarkup(text) else text, actions, hints, -1)
            threads[id.toLong()] = thread
        } catch (e: Throwable) {
            logger.warn("The desktop's notification could not be shown", e)
        }
    }

    override fun remove(thread: String) {
        worker.execute { close(thread) }
    }

    private fun close(thread: String) {
        val remote = remote() ?: return
        for ((id, group) in threads.entries.toList()) {
            if (group != thread) continue
            threads.remove(id)
            runCatching { remote.CloseNotification(UInt32(id)) }
        }
    }

    override fun delivered(): List<String>? = null

    override fun openSettings() = LinuxDesktopIntegration.openNotificationSettings()

    private companion object {
        const val BUS_NAME = "org.freedesktop.Notifications"
        const val PATH = "/org/freedesktop/Notifications"
        const val APP_NAME = "KaSH"
        const val ACTION_DEFAULT = "default"
        const val ACTION_MARK_READ = "mark-read"
        const val ACTION_CAPABILITY = "actions"
        const val MARKUP_CAPABILITY = "body-markup"
    }
}

/** The text of a notification whose body is read as markup (`body-markup`): what it says is not markup. */
internal fun escapeMarkup(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

/**
 * The login item of Linux: an entry of XDG's autostart folder ([entry]) that starts the installed copy's [launcher]. A desktop turns it off by
 * hiding it (`Hidden=true`, KDE) or with `X-GNOME-Autostart-enabled=false` (GNOME's Tweaks), which is [LoginItemStatus.REQUIRES_APPROVAL]: set
 * again, it is written again, on.
 */
internal class AutostartLoginItem(private val entry: Path, private val launcher: () -> Path?, private val folder: Path) : LoginItem {
    override fun status(): LoginItemStatus {
        if (launcher() == null) return LoginItemStatus.UNAVAILABLE
        if (!entry.isRegularFile()) return LoginItemStatus.NOT_REGISTERED
        val text = runCatching { entry.readText() }.getOrNull() ?: return LoginItemStatus.NOT_FOUND
        val parsed = parseDesktopEntry(entry.fileName.toString().removeSuffix(".desktop"), text) ?: return LoginItemStatus.NOT_FOUND
        if (!desktopEntryLaunches(entry, folder)) return LoginItemStatus.NOT_FOUND
        val gnomeOff = text.lineSequence().any { it.trim().replace(" ", "") == "X-GNOME-Autostart-enabled=false" }
        return if (parsed.hidden || gnomeOff) LoginItemStatus.REQUIRES_APPROVAL else LoginItemStatus.ENABLED
    }

    override fun set(enabled: Boolean): Boolean = try {
        if (enabled) {
            val launcher = launcher() ?: return false
            writeDesktopFile(entry, autostartEntryText(launcher))
        } else if (entry.isRegularFile() && desktopEntryLaunches(entry, folder)) {
            Files.delete(entry)
        }
        true
    } catch (e: Exception) {
        logger.warn("The login item could not be {}", if (enabled) "written" else "removed", e)
        false
    }
}

/** The autostart entry that starts [launcher] when the user logs in. */
internal fun autostartEntryText(launcher: Path): String = buildString {
    appendLine("[Desktop Entry]")
    appendLine("Type=Application")
    appendLine("Name=KaSH")
    appendLine("Exec=${execArgument(launcher.toString())}")
    appendLine("TryExec=${desktopString(launcher.toString())}")
    appendLine("Icon=${desktopString(launcher.parent.resolveSibling("lib").resolve("KaSH.png").toString())}")
    appendLine("Terminal=false")
    appendLine("X-GNOME-Autostart-enabled=true")
}
