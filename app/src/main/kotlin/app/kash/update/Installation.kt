package app.kash.update

import app.kash.core.AppVersion
import app.kash.core.KashDirectories
import app.kash.core.UpdateTarget
import app.kash.core.UpdateFailure
import app.kash.core.UpdateUnavailable
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path

private val logger = LoggerFactory.getLogger("app.kash.update.Installation")

/**
 * What the [Updater] asks of the system to replace the application that runs: where a new version is downloaded, how it is checked and made to
 * wait, and how it takes the place of the application when it quits. The bundle of macOS ([MacBundleInstallation]), the installer of Windows
 * ([WindowsInstallation]) and the folder of Linux ([LinuxInstallation]) differ in all of it, and the rest of the updates is the same.
 */
internal interface Installation {
    /** The file of a release that updates this application, `null` when there is none. */
    val target: UpdateTarget?

    /** Why the application cannot update itself, `null` when it can. */
    val unavailable: UpdateUnavailable?

    /** Where the file of [version] is downloaded. The [Updater] deletes it once [stage] has returned or failed. */
    fun downloadPath(version: AppVersion): Path

    /**
     * The version that waits from an earlier run, when it is newer than [current] and still checks; what waits and is not that is deleted.
     * A version whose installation failed is not taken back, and [failure] says why.
     */
    fun takeBack(current: AppVersion?): AppVersion?

    /** The last installation, when it failed: said once, `null` when it did not fail. */
    fun failure(): InstallFailure? = null

    /**
     * Checks [download], the file of [version], and makes it the version that waits; throws [UpdateRejected] when it is refused. [signature] is the
     * one that the manifest gives apart from the file ([UpdateTarget.signedApart]), `null` for a file that is signed in itself.
     */
    fun stage(download: Path, version: AppVersion, signature: String?)

    /**
     * Puts the version that waits in the place of the application, which then exits, and opens it when [relaunch]. Called once everything is saved,
     * just before the application exits. False when nothing was done.
     */
    fun installAtExit(version: AppVersion, relaunch: Boolean): Boolean
}

/** An installation that failed: the version that was not installed ([version] `null` when it is not known), and why. */
internal data class InstallFailure(val version: AppVersion?, val reason: UpdateFailure)

/** The installation of the system that runs (its [UpdateTarget]), or none that can update itself. */
internal fun currentInstallation(directories: KashDirectories): Installation = when (val target = UpdateTarget.of()) {
    UpdateTarget.MACOS -> MacBundleInstallation(locateBundle(), UpdateVerifier(), directories.updates)
    UpdateTarget.WINDOWS_X64, UpdateTarget.WINDOWS_ARM64 -> WindowsInstallation(target, locateWindowsInstallation(), MsiVerifier(), directories.updates)
    UpdateTarget.LINUX_X64, UpdateTarget.LINUX_ARM64 -> LinuxInstallation(target, locateLinuxInstallation(), directories.updates)
    null -> NoInstallation
}

/** A system that KaSH does not update (another Unix, Windows on x86). */
internal object NoInstallation : Installation {
    override val target: UpdateTarget? = null
    override val unavailable = UpdateUnavailable.NOT_PACKAGED
    override fun downloadPath(version: AppVersion): Path = throw UnsupportedOperationException()
    override fun takeBack(current: AppVersion?): AppVersion? = null
    override fun stage(download: Path, version: AppVersion, signature: String?) = throw UnsupportedOperationException()
    override fun installAtExit(version: AppVersion, relaunch: Boolean) = false
}

/**
 * The bundle of macOS: the disk image is checked by [verifier] and the application in it is copied next to the one that runs
 * ([BundleLocation.Installed.staged]), which it is swapped with when the application quits ([swapBundles]); [finish], started before the swap
 * (see [startFinisher]), then deletes the old one and opens the new one when asked.
 */
internal class MacBundleInstallation(
    private val bundle: BundleLocation,
    private val verifier: UpdateVerifier,
    private val updates: Path,
    private val finish: (pid: Long, old: Path, app: Path, relaunch: Boolean, log: Path) -> Finisher =
        { pid, old, app, relaunch, log -> startFinisher(pid, old, app, relaunch, log) },
) : Installation {
    override val target = UpdateTarget.MACOS

    override val unavailable: UpdateUnavailable? get() = (bundle as? BundleLocation.Unavailable)?.reason

    override fun downloadPath(version: AppVersion): Path = updates.resolve(target.fileName(version))

    override fun takeBack(current: AppVersion?): AppVersion? {
        val installed = bundle as? BundleLocation.Installed ?: return null
        val staged = installed.staged
        if (!Files.exists(staged)) return null
        val version = runCatching { verifier.versionOf(staged) }.getOrNull()
        if (version != null && current != null && version > current && runCatching { verifier.verifyApp(staged, version) }.isSuccess) return version
        logger.info("Deleting {}: it is not a newer version that checks", staged)
        runCatching { deleteRecursively(staged) }
        return null
    }

    override fun stage(download: Path, version: AppVersion, signature: String?) {
        val installed = bundle as? BundleLocation.Installed ?: throw UpdateRejected("the application cannot update itself")
        verifier.verifyAndStage(download, version, installed.staged)
        logger.info("KaSH {} is ready in {}", version, installed.staged)
    }

    override fun installAtExit(version: AppVersion, relaunch: Boolean): Boolean {
        val installed = bundle as? BundleLocation.Installed ?: return false
        // Before the swap, from the runtime of the version that runs (see startFinisher); nothing is swapped when it cannot be started.
        val finisher = try {
            finish(ProcessHandle.current().pid(), installed.staged, installed.app, relaunch, updates.resolve("install.log"))
        } catch (e: Exception) {
            logger.warn("Could not install KaSH {}: the finisher could not be started", version, e)
            return false
        }
        return try {
            swapBundles(installed.staged, installed.app)
            logger.info("KaSH {} is installed in {}", version, installed.app)
            finisher.proceed()
            true
        } catch (e: Exception) {
            finisher.cancel()
            logger.warn("Could not install KaSH {}", version, e)
            false
        }
    }
}
