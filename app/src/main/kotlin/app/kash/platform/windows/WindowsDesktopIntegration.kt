package app.kash.platform.windows

import app.kash.platform.DesktopIntegration
import app.kash.platform.LoginItem
import app.kash.platform.LoginItemStatus
import app.kash.platform.MarkReadButton
import app.kash.platform.NotificationAlertStyle
import app.kash.platform.NotificationAuthorization
import app.kash.platform.SystemNotifications
import app.kash.windows.StartupStatus
import app.kash.windows.ToastMarkRead
import app.kash.windows.ToastSetting
import app.kash.windows.WindowsNotifications
import app.kash.windows.WindowsStartup
import app.kash.windows.WindowsWindows
import app.kash.windows.windowsLibraryLoaded
import org.jetbrains.skiko.GraphicsApi
import org.slf4j.LoggerFactory
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.Taskbar
import java.awt.Window
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

private val logger = LoggerFactory.getLogger("app.kash.platform.windows.WindowsDesktopIntegration")

/** The name of KaSH's value in the Run key, which Windows' Startup apps show. */
private const val STARTUP_NAME = "KaSH"

/**
 * Windows: kash_windows.dll (the `windows` module) and what AWT has of the taskbar.
 *
 * KaSH is the installed application when jpackage's launcher started it (`KaSH.exe`, which sets `jpackage.app-path` to itself): only it has a
 * place that Windows can start at the next login.
 */
object WindowsDesktopIntegration : DesktopIntegration {
    /** The launcher that started KaSH (`…\KaSH\KaSH.exe`), when it is the installed application. */
    private val launcher: Path? = System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }

    override val installedApplication: Boolean get() = launcher != null

    // The JVM of Windows ARM64 took the exceptions that Chromium's threads raise and catch at its start for crashes, and stopped KaSH
    // (WindowsJvm.filterExceptions).
    override fun prepareProcess() {
        when (app.kash.windows.WindowsJvm.filterExceptions()) {
            1 -> logger.info("The JVM's handler of exceptions only sees the processor's faults (JDK-8348862)")
            -1 -> logger.warn("The JVM's handler of exceptions could not be filtered: an exception that Chromium catches may stop KaSH (JDK-8348862)")
        }
    }

    @Volatile
    private var opaqueWindows = false

    override val transparentWindows: Boolean get() = !opaqueWindows

    /**
     * Skia draws a transparent window only with DirectX here: without a DirectX 12 device (a Windows ARM64 VM, where every window falls back to
     * SOFTWARE_FAST: ANGLE is not shipped, and OpenGL is not tried on ARM64), SOFTWARE_FAST draws nothing in it (KaSH's menus, the search, the
     * tooltips, its own notifications: invisible, though they took the clicks), and SOFTWARE_COMPAT clears it with opaque black (Skiko's
     * `SoftwareRedrawer` supports a transparent background on macOS only): both measured. Once the main window is drawn with anything but DirectX
     * (OpenGL on x64 among them, not measured), the windows after it are opaque. That DirectX draws a transparent one (Compose's own case) is
     * assumed, not tried.
     */
    override fun mainWindowRenderApi(api: GraphicsApi) {
        // UNKNOWN: not chosen yet (DIRECT3D, the first one tried, until it fails).
        val opaque = api != GraphicsApi.DIRECT3D && api != GraphicsApi.UNKNOWN
        if (opaque == opaqueWindows) return
        opaqueWindows = opaque
        if (opaque) logger.info("The main window is drawn with {}, not DirectX: KaSH's other windows are opaque, without shadows nor rounded corners", api)
    }

    // jpackage's launcher says it whatever the DLL does.
    override val knowsInstallation: Boolean get() = true

    /**
     * The application's identity in the notifications (its AppUserModelID): the installed application's, or the one of the build (`./gradlew
     * :app:run`), which Windows' settings list apart, as macOS has `app.kash.dev`.
     */
    private val applicationId get() = if (installedApplication) "app.kash" else "app.kash.dev"

    override val notifications: SystemNotifications = object : SystemNotifications {
        // Toasts of an application that is not packaged need only its identity in the registry, which `start` writes: the build has them too.
        override val available: Boolean get() = windowsLibraryLoaded
        override val markReadPrefix = WindowsNotifications.MARK_READ_PREFIX

        override fun start(onClick: (String) -> Unit): Boolean {
            val name = if (installedApplication) "KaSH" else "KaSH (dev)"
            return WindowsNotifications.start(applicationId, name, notificationIcon(), onClick)
        }

        // Windows never asks: KaSH's notifications are on until the user turns them off.
        override fun authorization() = when (WindowsNotifications.setting()) {
            ToastSetting.ENABLED -> NotificationAuthorization.AUTHORIZED
            ToastSetting.DISABLED -> NotificationAuthorization.DENIED
            ToastSetting.UNAVAILABLE -> NotificationAuthorization.UNAVAILABLE
        }

        override fun alertStyle() = NotificationAlertStyle.UNAVAILABLE

        override fun setMarkReadTitles(direct: String, byOpening: String) = WindowsNotifications.setMarkReadTitles(direct, byOpening)

        override fun post(identifier: String, thread: String, title: String, subtitle: String, body: String, sound: Boolean, markRead: MarkReadButton, image: Path?) {
            val button = when (markRead) {
                MarkReadButton.NONE -> ToastMarkRead.NONE
                MarkReadButton.DIRECT -> ToastMarkRead.DIRECT
                MarkReadButton.BY_OPENING -> ToastMarkRead.BY_OPENING
            }
            WindowsNotifications.post(identifier, thread, title, subtitle, body, sound, button, image)
        }

        override fun remove(thread: String) = WindowsNotifications.remove(thread)

        override fun delivered() = WindowsNotifications.delivered()

        // Windows' settings of the notifications (Settings › System › Notifications), where KaSH is listed once it showed one.
        override fun openSettings() {
            Thread {
                try {
                    ProcessBuilder("explorer.exe", "ms-settings:notifications").start()
                } catch (e: Exception) {
                    logger.warn("Cannot open the notification settings of Windows", e)
                }
            }.start()
        }
    }

    override val loginItem: LoginItem = object : LoginItem {
        // The launcher, quoted: its folder may have spaces (`C:\Users\…\AppData\Local\KaSH\KaSH.exe` has none, another one may).
        private val command get() = launcher?.let { "\"$it\"" }

        override fun status(): LoginItemStatus {
            val command = command ?: return LoginItemStatus.UNAVAILABLE
            return when (WindowsStartup.status(STARTUP_NAME, command)) {
                StartupStatus.NOT_REGISTERED -> LoginItemStatus.NOT_REGISTERED
                StartupStatus.ENABLED -> LoginItemStatus.ENABLED
                StartupStatus.DISABLED_BY_USER -> LoginItemStatus.REQUIRES_APPROVAL
                StartupStatus.OTHER_PROGRAM -> LoginItemStatus.NOT_FOUND
                StartupStatus.UNAVAILABLE -> LoginItemStatus.UNAVAILABLE
            }
        }

        override fun set(enabled: Boolean): Boolean {
            val command = command ?: return false
            return WindowsStartup.set(STARTUP_NAME, command, enabled).also { if (!it) logger.warn("The login item could not be {}", if (enabled) "registered" else "removed") }
        }
    }

    override fun makeNonactivating(title: String) {
        WindowsWindows.makeNonactivating(title)
    }

    override fun bringToFront(window: Window) {
        // A minimized window is shown first; Windows lets a process take the foreground only when it has the user's last input (WindowsWindows).
        if (window is java.awt.Frame && window.extendedState and java.awt.Frame.ICONIFIED != 0) {
            window.extendedState = window.extendedState and java.awt.Frame.ICONIFIED.inv()
        }
        window.toFront()
        val title = (window as? java.awt.Frame)?.title ?: (window as? java.awt.Dialog)?.title
        if (title == null || !WindowsWindows.toFront(title)) window.requestFocus()
    }

    // AWT's dialog of files cannot take a folder on Windows: Windows' own dialog of folders does.
    override fun choose(window: Window?, title: String, folder: Boolean): String? =
        if (folder && app.kash.windows.WindowsDialogs.canChooseFolder) app.kash.windows.WindowsDialogs.chooseFolder(title)
        else app.kash.platform.chooseWithAwt(window, title, folder)

    override fun showBadge(window: Window?, badge: String?) {
        if (window == null) return
        val supported = Taskbar.isTaskbarSupported() && Taskbar.getTaskbar().isSupported(Taskbar.Feature.ICON_BADGE_IMAGE_WINDOW)
        logger.debug("Taskbar badge: {}{}", badge, if (supported) "" else " (not supported)")
        if (!supported) return
        runCatching { Taskbar.getTaskbar().setWindowIconBadge(window, badge?.let(::badgeImage)) }
            .onFailure { logger.warn("The taskbar badge could not be shown", it) }
    }

    /**
     * The overlay of KaSH's button in the taskbar (Windows draws it at 16 by 16 pixels, at the bottom right of the icon): a red disc with the count,
     * or without anything for a dot (an empty badge).
     */
    private fun badgeImage(badge: String): BufferedImage {
        val size = 32
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            graphics.color = Color(0xE5, 0x48, 0x4D)
            graphics.fillOval(0, 0, size, size)
            val text = badge.trim()
            if (text.isNotEmpty() && text != "•") {
                graphics.color = Color.WHITE
                graphics.font = Font(Font.SANS_SERIF, Font.BOLD, if (text.length <= 2) 20 else 14)
                val metrics = graphics.fontMetrics
                graphics.drawString(text, (size - metrics.stringWidth(text)) / 2, (size - metrics.height) / 2 + metrics.ascent)
            }
        } finally {
            graphics.dispose()
        }
        return image
    }

    // The icon of the notifications in Windows' settings and its toasts (`IconUri`): a PNG that has to stay where it is, in the support
    // directory, written again at each launch.
    private fun notificationIcon(): Path? = runCatching {
        val resource = WindowsDesktopIntegration::class.java.getResourceAsStream("/app/kash/icon.png") ?: return null
        val file = Files.createDirectories(app.kash.core.KashDirectories.default().support).resolve("notification-icon.png")
        resource.use { Files.copy(it, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
        file
    }.onFailure { logger.warn("The icon of the notifications could not be written", it) }.getOrNull()
}
