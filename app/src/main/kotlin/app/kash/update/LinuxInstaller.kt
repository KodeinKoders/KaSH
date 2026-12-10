package app.kash.update

import app.kash.core.KashDirectories
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicReference

private val logger = LoggerFactory.getLogger("app.kash.update.LinuxInstaller")

/** Why installing or uninstalling failed, which the windows say in KaSH's language. */
internal sealed interface InstallFailureReason {
    /** [path] holds something that is not a copy of KaSH. */
    data class NotKash(val path: Path) : InstallFailureReason

    /** A KaSH runs from [path]. */
    data class Running(val path: Path) : InstallFailureReason

    /** The copy to [path] failed, for [detail] (what the code said, in English). */
    data class CopyFailed(val path: Path, val detail: String) : InstallFailureReason
}

/**
 * Where the copy that runs is ([place]), and what is being done with it: [working] while it is copied, [failure] when that failed, [installed]
 * once it was installed, when this copy quits and opens the installed one.
 */
internal data class InstallStatus(
    val place: LinuxInstallPlace,
    val working: Boolean = false,
    val failure: InstallFailureReason? = null,
    val installed: Boolean = false,
)

/**
 * What the windows show of the installation on Linux and what they can do with it: install the copy that runs, or uninstall it. [places] are
 * where it installs, and [data] the folder of its data, which uninstalling keeps.
 */
internal class InstallControls(
    val status: StateFlow<InstallStatus>,
    val onInstall: () -> Unit,
    val onUninstall: () -> Unit,
    internal val places: LinuxPlaces = LinuxPlaces.of(),
    val data: Path? = null,
) {
    /** The folder that KaSH installs itself in. */
    val app: Path get() = places.app

    companion object {
        /** Another system, a test, or a copy that runs from Gradle: nothing to install. */
        val NONE = InstallControls(MutableStateFlow(InstallStatus(LinuxInstallPlace.None)), {}, {})
    }
}

/**
 * The installation of KaSH on Linux, as KaTTY's: the copy that runs ([running], `null` from Gradle) is installed in [places] off Swing's thread,
 * then the application quits ([quit]) and the installed copy is opened by a process that waits for it to have exited ([finishAtExit]);
 * uninstalling removes the installed copy (and its menu and autostart entries) the same way, once it has quit. The data stays.
 */
internal class LinuxInstaller(
    private val places: LinuxPlaces,
    private val running: LinuxCopy?,
    private val scope: CoroutineScope,
    private val log: Path,
    private val data: Path,
    private val autostartEntry: Path?,
    private val quit: () -> Unit,
    private val install: (LinuxCopy, LinuxPlaces) -> LinuxCopy = { copy, at -> installLinuxCopy(copy, at) },
    private val finish: (pid: Long, LinuxExitStep, log: Path) -> Finisher = { pid, step, at -> startLinuxFinisher(pid, step, at) },
    /** Whether another process than this one runs from a folder: the installed copy is not removed from under it. */
    private val othersRunFrom: (Path) -> Boolean = { processesRunningFrom(it).isNotEmpty() },
) {
    private val state = MutableStateFlow(InstallStatus(place()))
    val status: StateFlow<InstallStatus> = state

    // What is done once the application has exited, set when the user asked for it.
    private val atExit = AtomicReference<LinuxExitStep?>(null)

    val controls = InstallControls(status, ::install, ::uninstall, places, data)

    private fun place() = linuxInstallPlace(running, places)

    /** Installs the copy that runs, then quits so that the installed one opens. */
    fun install() {
        val current = state.value
        val place = current.place as? LinuxInstallPlace.NotInstalled ?: return
        if (current.working) return
        state.value = InstallStatus(place, working = true)
        scope.launch(Dispatchers.IO) {
            val installed = try {
                install(place.running, places)
            } catch (e: Exception) {
                logger.warn("Could not install KaSH in {}", places.app, e)
                state.value = InstallStatus(place(), failure = installFailure(e, places))
                return@launch
            }
            logger.info("Installed KaSH {} in {}", installed.version, installed.folder)
            atExit.set(LinuxExitStep.Open(installed.launcher))
            state.value = InstallStatus(place(), installed = true)
            launch(Dispatchers.Main) { quit() }
        }
    }

    /** Quits, then removes the installed copy, which runs, and its menu entry. */
    fun uninstall() {
        if (state.value.place !is LinuxInstallPlace.Installed) return
        if (othersRunFrom(places.app)) {
            state.value = state.value.copy(failure = InstallFailureReason.Running(places.app))
            return
        }
        state.value = state.value.copy(failure = null)
        val entry = places.desktopEntry.takeIf { desktopEntryLaunches(it, places.app) }
        val autostart = autostartEntry?.takeIf { desktopEntryLaunches(it, places.app) }
        atExit.set(LinuxExitStep.Remove(places.app, entry, autostart))
        quit()
    }

    /**
     * Called just before the application exits, once everything is saved and Chromium stopped: starts what was asked for, if anything, and
     * [otherwise] when nothing was (the update that waits). Never both: the finisher has to be started before an update exchanges the folders
     * (the runtime's `jspawnhelper` refuses a JVM of another build, see [startLinuxFinisher]), and a copy that is removed is not updated.
     */
    fun finishAtExit(otherwise: () -> Unit = {}) {
        val step = atExit.getAndSet(null) ?: return otherwise()
        try {
            finish(ProcessHandle.current().pid(), step, log).proceed()
        } catch (e: Exception) {
            logger.warn("Could not start what finishes {}", step, e)
        }
    }

    companion object {
        /** The installation of the copy that runs. */
        fun current(directories: KashDirectories, scope: CoroutineScope, autostartEntry: Path?, quit: () -> Unit): LinuxInstaller =
            LinuxInstaller(LinuxPlaces.of(), runningLinuxCopy(), scope, directories.updates.resolve("install.log"), directories.support, autostartEntry, quit)
    }
}

/** Why the installation failed. */
internal fun installFailure(e: Exception, places: LinuxPlaces): InstallFailureReason = when {
    e is LinuxInstallRefused && e.reason == LinuxInstallRefused.Reason.NOT_KASH -> InstallFailureReason.NotKash(e.path)
    e is LinuxInstallRefused -> InstallFailureReason.Running(e.path)
    else -> InstallFailureReason.CopyFailed(places.app, e.message ?: e.javaClass.simpleName)
}

/** A path as the user reads it: their home as `~`. */
internal fun displayPath(path: Path, home: Path = Paths.get(System.getProperty("user.home"))): String =
    // Joined with slashes whatever the system: the paths are Linux's, and the tests that run on Windows read them the same.
    if (path.startsWith(home) && path != home) "~/" + home.relativize(path).joinToString("/") else path.toString()
