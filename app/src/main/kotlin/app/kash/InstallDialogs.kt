package app.kash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import app.kash.ui.Hint
import app.kash.ui.Kash
import app.kash.ui.SectionTitle
import app.kash.ui.Strings
import app.kash.ui.strings
import app.kash.update.InstallControls
import app.kash.update.InstallFailureReason
import app.kash.update.LinuxInstallPlace
import app.kash.update.displayPath
import org.jetbrains.jewel.ui.component.DefaultButton
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.Text

/**
 * The installation on Linux as the windows see it: its [controls], and the questions that install or uninstall the copy that runs, which the main
 * window asks in dialogs of their own ([InstallDialog], [UninstallDialog]). Nothing on the other systems, nor for a copy that runs from Gradle.
 */
internal class InstallUi(val controls: InstallControls, val askInstall: () -> Unit, val askUninstall: () -> Unit) {
    companion object {
        val NONE = InstallUi(InstallControls.NONE, {}, {})
    }
}

/** What Settings › General shows of the installation: [Kash]'s, given to every window. */
internal val LocalInstall = staticCompositionLocalOf { InstallUi.NONE }

/** Why the installation or the uninstallation failed, in a sentence of [strings]. */
internal fun installFailureText(strings: Strings, reason: InstallFailureReason, uninstalling: Boolean = false): String = when (reason) {
    is InstallFailureReason.NotKash -> strings.installNotKash(displayPath(reason.path))
    is InstallFailureReason.Running -> if (uninstalling) strings.uninstallRunning(displayPath(reason.path)) else strings.installRunning(displayPath(reason.path))
    is InstallFailureReason.CopyFailed -> strings.installCopyFailed(displayPath(reason.path), reason.detail)
}

/**
 * The question that a copy that is not installed asks (at its start, as KaTTY's, or from Settings): install it, or replace the copy that is
 * installed. Its answer copies it, which the dialog says until KaSH quits to open the installed one, or says why it could not.
 */
@Composable
internal fun InstallDialog(controls: InstallControls, onDismiss: () -> Unit) {
    val s = strings
    val status = controls.status.collectAsState().value
    val place = status.place as? LinuxInstallPlace.NotInstalled ?: return
    // A failure of an earlier answer is Settings' to say: this dialog says the one of its own.
    var answered by remember { mutableStateOf(false) }
    val app = displayPath(controls.app)
    val failure = status.failure.takeIf { answered }
    when {
        status.working || status.installed -> MessageDialog(s.installingTitle, s.installingBody(app), onDismiss = {}) {}
        failure != null -> MessageDialog(s.installFailedTitle, installFailureText(s, failure), onDismiss) {
            DefaultButton(onClick = onDismiss) { Text(s.ok) }
        }
        else -> {
            val replacing = place.installed != null
            val title = if (replacing) s.replaceTitle else s.installTitle
            val body = if (replacing) {
                s.replaceBody(place.installed?.version?.toString(), place.running.version?.toString(), app)
            } else {
                s.installBody(displayPath(place.running.folder), app)
            }
            MessageDialog(title, body, onDismiss) {
                OutlinedButton(onClick = onDismiss) { Text(s.notNow) }
                DefaultButton(onClick = { answered = true; controls.onInstall() }) { Text(if (replacing) s.replace else s.install) }
            }
        }
    }
}

/** The confirmation of uninstalling the installed copy, which quits KaSH; or why it cannot be (another KaSH runs from it). */
@Composable
internal fun UninstallDialog(controls: InstallControls, onDismiss: () -> Unit) {
    val s = strings
    val status = controls.status.collectAsState().value
    if (status.place !is LinuxInstallPlace.Installed) return
    var answered by remember { mutableStateOf(false) }
    val failure = status.failure.takeIf { answered }
    if (failure != null) {
        MessageDialog(s.uninstallTitle, installFailureText(s, failure, uninstalling = true), onDismiss) {
            DefaultButton(onClick = onDismiss) { Text(s.ok) }
        }
        return
    }
    MessageDialog(s.uninstallTitle, s.uninstallBody(displayPath(controls.app), controls.data?.let(::displayPath)), onDismiss) {
        OutlinedButton(onClick = onDismiss) { Text(s.cancel) }
        DefaultButton(onClick = { answered = true; controls.onUninstall() }) { Text(s.uninstallConfirm) }
    }
}

/**
 * Settings › General › Installation, on Linux: where the copy that runs is installed, with the button that uninstalls it; or that it is not, with
 * the one that installs it (or replaces the copy that is installed). Nothing on the other systems, nor for a copy that runs from Gradle.
 */
@Composable
internal fun InstallationSection(install: InstallUi) {
    val s = strings
    val status = install.controls.status.collectAsState().value
    val place = status.place
    if (place == LinuxInstallPlace.None) return
    val app = displayPath(install.controls.app)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(s.installation)
        val text = when {
            status.working || status.installed -> s.installingBody(app)
            place is LinuxInstallPlace.Installed -> s.installedIn(app)
            place is LinuxInstallPlace.NotInstalled -> s.notInstalled(displayPath(place.running.folder))
            else -> ""
        }
        Text(text)
        status.failure?.let { Text(installFailureText(s, it, uninstalling = place is LinuxInstallPlace.Installed), color = Kash.colors.error) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when (place) {
                is LinuxInstallPlace.Installed -> OutlinedButton(onClick = install.askUninstall) { Text(s.uninstallKash) }
                is LinuxInstallPlace.NotInstalled -> if (!status.installed) {
                    DefaultButton(onClick = install.askInstall, enabled = !status.working) { Text(if (place.installed == null) s.installKash else s.replaceKash) }
                }
                LinuxInstallPlace.None -> Unit
            }
        }
        if (place is LinuxInstallPlace.NotInstalled && place.installed != null) Hint(s.replaceBody(place.installed.version?.toString(), place.running.version?.toString(), app))
    }
}
