package app.kash.platform.macos

import app.kash.macos.MacosLoginItem
import app.kash.macos.MacosNotifications
import app.kash.macos.MacosWindows
import app.kash.macos.inAppBundle
import app.kash.macos.macosLibraryLoaded
import app.kash.platform.DesktopIntegration
import app.kash.platform.LoginItem
import app.kash.platform.LoginItemStatus
import app.kash.platform.MarkReadButton
import app.kash.platform.NotificationAlertStyle
import app.kash.platform.NotificationAuthorization
import app.kash.platform.SystemNotifications
import org.slf4j.LoggerFactory
import java.awt.Desktop
import java.awt.Taskbar
import java.awt.Window
import java.nio.file.Path
import app.kash.macos.LoginItemStatus as MacosLoginItemStatus
import app.kash.macos.MarkReadButton as MacosMarkReadButton
import app.kash.macos.NotificationAlertStyle as MacosAlertStyle
import app.kash.macos.NotificationAuthorization as MacosAuthorization

private val logger = LoggerFactory.getLogger("app.kash.platform.macos.MacosDesktopIntegration")

/** macOS: libkash_macos.dylib (the `macos` module) and what AWT has of AppKit. */
object MacosDesktopIntegration : DesktopIntegration {
    override val installedApplication: Boolean get() = inAppBundle
    override val knowsInstallation: Boolean get() = macosLibraryLoaded

    override val notifications: SystemNotifications = object : SystemNotifications {
        // The Notification Center only knows application bundles.
        override val available: Boolean get() = inAppBundle
        override val markReadPrefix = MacosNotifications.MARK_READ_PREFIX

        override fun start(onClick: (String) -> Unit) = inAppBundle && MacosNotifications.start(onClick)

        override fun authorization() = when (MacosNotifications.authorization()) {
            MacosAuthorization.NOT_DETERMINED -> NotificationAuthorization.NOT_DETERMINED
            MacosAuthorization.DENIED -> NotificationAuthorization.DENIED
            MacosAuthorization.AUTHORIZED -> NotificationAuthorization.AUTHORIZED
            MacosAuthorization.UNAVAILABLE -> NotificationAuthorization.UNAVAILABLE
        }

        override fun alertStyle() = when (MacosNotifications.alertStyle()) {
            MacosAlertStyle.NONE -> NotificationAlertStyle.NONE
            MacosAlertStyle.BANNERS -> NotificationAlertStyle.BANNERS
            MacosAlertStyle.ALERTS -> NotificationAlertStyle.ALERTS
            MacosAlertStyle.UNAVAILABLE -> NotificationAlertStyle.UNAVAILABLE
        }

        override fun setMarkReadTitles(direct: String, byOpening: String) = MacosNotifications.setMarkReadTitles(direct, byOpening)

        override fun post(identifier: String, thread: String, title: String, subtitle: String, body: String, sound: Boolean, markRead: MarkReadButton, image: Path?) {
            val button = when (markRead) {
                MarkReadButton.NONE -> MacosMarkReadButton.NONE
                MarkReadButton.DIRECT -> MacosMarkReadButton.DIRECT
                MarkReadButton.BY_OPENING -> MacosMarkReadButton.BY_OPENING
            }
            MacosNotifications.post(identifier, thread, title, subtitle, body, sound, button, image)
        }

        override fun remove(thread: String) = MacosNotifications.remove(thread)

        override fun delivered() = MacosNotifications.delivered()

        // KaSH's Notification settings (System Settings › Notifications › KaSH: its bundle's identifier, `bundleID` in app/build.gradle.kts), or
        // the Notification settings when the address of an application's is not understood.
        override fun openSettings() {
            Thread {
                try {
                    val process = ProcessBuilder("open", "x-apple.systempreferences:com.apple.Notifications-Settings.extension?id=app.kash").start()
                    if (process.waitFor() != 0) ProcessBuilder("open", "x-apple.systempreferences:com.apple.Notifications-Settings.extension").start()
                } catch (e: Exception) {
                    logger.warn("Cannot open the Notification settings of macOS", e)
                }
            }.start()
        }
    }

    override val loginItem: LoginItem = object : LoginItem {
        override fun status() = when (MacosLoginItem.status()) {
            MacosLoginItemStatus.NOT_REGISTERED -> LoginItemStatus.NOT_REGISTERED
            MacosLoginItemStatus.ENABLED -> LoginItemStatus.ENABLED
            MacosLoginItemStatus.REQUIRES_APPROVAL -> LoginItemStatus.REQUIRES_APPROVAL
            MacosLoginItemStatus.NOT_FOUND -> LoginItemStatus.NOT_FOUND
            MacosLoginItemStatus.UNAVAILABLE -> LoginItemStatus.UNAVAILABLE
        }

        override fun set(enabled: Boolean) = MacosLoginItem.set(enabled)
    }

    override fun makeNonactivating(title: String) = MacosWindows.makeNonactivating(title)

    override fun bringToFront(window: Window) {
        // toFront does not activate KaSH when another application is in front.
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_REQUEST_FOREGROUND)) {
            Desktop.getDesktop().requestForeground(true)
        }
        window.toFront()
        window.requestFocus()
    }

    // A folder is chosen with the dialog of files, told to take folders.
    override fun choose(window: Window?, title: String, folder: Boolean) =
        app.kash.platform.chooseWithAwt(window, title, folder, folderProperty = "apple.awt.fileDialogForDirectories")

    override fun showBadge(window: Window?, badge: String?) {
        val supported = Taskbar.isTaskbarSupported() && Taskbar.getTaskbar().isSupported(Taskbar.Feature.ICON_BADGE_TEXT)
        logger.debug("Dock badge: {}{}", badge, if (supported) "" else " (not supported)")
        if (supported) Taskbar.getTaskbar().setIconBadge(badge)
    }
}
