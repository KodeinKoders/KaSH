package app.kash.update

import app.kash.core.AppVersion
import app.kash.core.desktopString
import app.kash.core.execArgument
import app.kash.core.parseDesktopEntry
import app.kash.core.parseExec
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readLines
import kotlin.io.path.readText

/**
 * Where KaSH installs itself on Linux, as KaTTY does: [app], the folder of the application (next to its data, `KaSH`, and apart from it), and
 * [desktopEntry], its entry in the applications menu. Both are in the user's data folder (`XDG_DATA_HOME`, else `~/.local/share`), where a desktop
 * reads the entries of the user.
 */
internal class LinuxPlaces(val app: Path, val desktopEntry: Path) {
    companion object {
        fun of(environment: Map<String, String> = System.getenv(), home: Path = Paths.get(System.getProperty("user.home"))): LinuxPlaces {
            val data = environment["XDG_DATA_HOME"]?.takeIf { it.isNotBlank() }?.let { Paths.get(it) } ?: home.resolve(".local").resolve("share")
            return LinuxPlaces(data.resolve("KaSH-app"), data.resolve("applications").resolve(DESKTOP_ENTRY_FILE))
        }
    }
}

/** The file of KaSH's menu entry, whose name is the application's id for the desktop (the dock's badge names it: `application://kash.desktop`). */
internal const val DESKTOP_ENTRY_FILE = "kash.desktop"

/** A copy of KaSH as jpackage makes it: its [folder] (`bin/KaSH`, `lib/…`) and its [version], `null` when it cannot be read. */
internal data class LinuxCopy(val folder: Path, val version: AppVersion?) {
    val launcher: Path get() = launcherOf(folder)
    val icon: Path get() = folder.resolve("lib").resolve("KaSH.png")
}

internal fun launcherOf(folder: Path): Path = folder.resolve("bin").resolve("KaSH")

/** The copy of KaSH in [folder], `null` when it holds none: its launcher and the configuration that jpackage writes, which has its version. */
internal fun linuxCopyOf(folder: Path): LinuxCopy? {
    val configuration = folder.resolve("lib").resolve("app").resolve("KaSH.cfg")
    if (!launcherOf(folder).isRegularFile() || !configuration.isRegularFile()) return null
    val version = try {
        configuration.readLines().firstNotNullOfOrNull { line -> line.trim().removePrefix("java-options=-Djpackage.app-version=").takeIf { it != line.trim() } }
    } catch (_: IOException) {
        null
    }
    return LinuxCopy(folder, version?.let(AppVersion::parse))
}

/**
 * The copy that runs, from the path of its launcher that jpackage gives in `jpackage.app-path` (`…/bin/KaSH`), by its real path; `null` when the
 * application runs from Gradle or a jar.
 */
internal fun runningLinuxCopy(appPath: String? = System.getProperty("jpackage.app-path")): LinuxCopy? {
    val launcher = appPath?.takeIf { it.isNotBlank() }?.let { Paths.get(it) } ?: return null
    val folder = try {
        launcher.toRealPath().parent?.parent
    } catch (_: IOException) {
        null
    } ?: return null
    return linuxCopyOf(folder)
}

/** Where the copy that runs is, against the place of the installation. */
internal sealed interface LinuxInstallPlace {
    /** Not a copy that jpackage made (Gradle, a jar), or not Linux: nothing is offered. */
    data object None : LinuxInstallPlace

    /** The installed copy runs: it can be uninstalled. */
    data class Installed(val copy: LinuxCopy) : LinuxInstallPlace

    /** A copy that runs from elsewhere (an archive that was unpacked), and the copy that is installed, if there is one. */
    data class NotInstalled(val running: LinuxCopy, val installed: LinuxCopy?) : LinuxInstallPlace
}

internal fun linuxInstallPlace(running: LinuxCopy?, places: LinuxPlaces): LinuxInstallPlace {
    if (running == null) return LinuxInstallPlace.None
    val installed = places.app.takeIf { it.exists() }?.let { folder -> runCatching { folder.toRealPath() }.getOrNull() }
    if (installed != null && installed == running.folder) return LinuxInstallPlace.Installed(running)
    return LinuxInstallPlace.NotInstalled(running, installed?.let(::linuxCopyOf))
}

/**
 * Whether the copy that runs asks to be installed when it starts: when none is installed, or when it is newer than the one that is (a version
 * that cannot be read is not known to be newer, but one that is installed and cannot be read is taken for older).
 */
internal fun asksToInstallAtLaunch(place: LinuxInstallPlace): Boolean {
    if (place !is LinuxInstallPlace.NotInstalled) return false
    val installed = place.installed ?: return true
    val installedVersion = installed.version ?: return true
    val version = place.running.version ?: return false
    return version > installedVersion
}

/** Thrown when a copy cannot be installed, for [reason]. */
internal class LinuxInstallRefused(val reason: Reason, val path: Path) : Exception("$reason: $path") {
    enum class Reason {
        /** The place holds something that is not a copy of KaSH. */
        NOT_KASH,

        /** A KaSH runs from the place. */
        RUNNING,
    }
}

/**
 * Installs [running] in [places]: copied next to the place, on its file system, then moved in place, the copy that was there (if any) taken away
 * once the new one is in place; then the entry of the applications menu. Refused while a process runs from the installed copy (replacing the files
 * of a KaSH that runs could break it, and its Chromium), and when the place holds something that is not a copy of KaSH. Returns the installed copy.
 */
internal fun installLinuxCopy(
    running: LinuxCopy,
    places: LinuxPlaces,
    runsFrom: (Path) -> Boolean = { folder -> processesRunningFrom(folder).isNotEmpty() },
): LinuxCopy {
    val app = places.app
    if (app.exists(LinkOption.NOFOLLOW_LINKS)) {
        // The place is KaSH's by its name, but what is there and is no copy of KaSH is not deleted: it may be the user's.
        if (linuxCopyOf(app) == null) throw LinuxInstallRefused(LinuxInstallRefused.Reason.NOT_KASH, app)
        if (runsFrom(app)) throw LinuxInstallRefused(LinuxInstallRefused.Reason.RUNNING, app)
    }
    Files.createDirectories(app.parent)
    val staged = app.resolveSibling(".${app.name}.install")
    val old = app.resolveSibling(".${app.name}.old")
    deleteTree(staged)
    deleteTree(old)
    try {
        copyTree(running.folder, staged)
        if (app.exists(LinkOption.NOFOLLOW_LINKS)) {
            Files.move(app, old, StandardCopyOption.ATOMIC_MOVE)
            try {
                Files.move(staged, app, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: IOException) {
                // The copy that was installed is put back: there is always one.
                Files.move(old, app, StandardCopyOption.ATOMIC_MOVE)
                throw e
            }
            deleteTree(old)
        } else {
            Files.move(staged, app, StandardCopyOption.ATOMIC_MOVE)
        }
    } finally {
        deleteTree(staged)
    }
    val installed = LinuxCopy(app, running.version)
    writeDesktopEntry(places.desktopEntry, installed)
    return installed
}

/**
 * The class of KaSH's windows on X11: AWT names it after the class whose `main` started the program, its dots as dashes (`app-kash-MainKt`). The
 * dock puts the windows of that class under the entry that says it (`StartupWMClass`).
 */
internal const val WINDOW_CLASS = "app-kash-MainKt"

/**
 * The entry of the applications menu of [copy]: its launcher and its icon, by their absolute paths (an update replaces the folder in place, so they
 * stay right), and the class of its windows, by which the dock puts them under this entry.
 */
internal fun desktopEntryText(copy: LinuxCopy): String = buildString {
    appendLine("[Desktop Entry]")
    appendLine("Type=Application")
    appendLine("Name=KaSH")
    appendLine("GenericName=Messaging")
    appendLine("Comment=Your messaging services in one window")
    appendLine("Exec=${execArgument(copy.launcher.toString())}")
    appendLine("TryExec=${desktopString(copy.launcher.toString())}")
    appendLine("Icon=${desktopString(copy.icon.toString())}")
    appendLine("Terminal=false")
    appendLine("Categories=Network;InstantMessaging;Chat;")
    appendLine("Keywords=messages;chat;whatsapp;slack;")
    appendLine("StartupWMClass=$WINDOW_CLASS")
}

/** Writes [text] at [entry], through a file of its own moved in its place, so that a desktop never reads half of it. */
internal fun writeDesktopFile(entry: Path, text: String) {
    Files.createDirectories(entry.parent)
    val temporary = Files.createTempFile(entry.parent, ".kash", ".desktop.part")
    try {
        Files.writeString(temporary, text)
        Files.move(temporary, entry, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temporary)
    }
}

/** Writes the menu entry of [copy] at [entry]. */
internal fun writeDesktopEntry(entry: Path, copy: LinuxCopy) = writeDesktopFile(entry, desktopEntryText(copy))

/** Whether the entry at [entry] starts a launcher of [folder]: an entry that the user made, or another KaSH's, is not KaSH's to remove. */
internal fun desktopEntryLaunches(entry: Path, folder: Path): Boolean {
    val text = try {
        entry.takeIf { it.isRegularFile() }?.readText()
    } catch (_: IOException) {
        null
    } ?: return false
    val program = parseDesktopEntry(entry.name.removeSuffix(".desktop"), text)?.exec?.let(::parseExec)?.firstOrNull() ?: return false
    return try {
        Paths.get(program).normalize().startsWith(folder.normalize())
    } catch (_: InvalidPathException) {
        false
    }
}

/**
 * The processes whose executable is in [folder], other than [self]: the launcher of jpackage runs the JVM in its own process, and Chromium's
 * helpers are `jcef_helper` of the application's resources, so a KaSH that runs from a folder has its launcher as its executable (KaTTY measured
 * it: `/proc/<pid>/exe`). Only the processes of the user can be read, which are the ones that matter.
 */
internal fun processesRunningFrom(folder: Path, proc: Path = Paths.get("/proc"), self: Long = ProcessHandle.current().pid()): List<Long> {
    val real = runCatching { folder.toRealPath() }.getOrElse { folder.toAbsolutePath().normalize() }
    val entries = try {
        Files.newDirectoryStream(proc).use { it.toList() }
    } catch (_: IOException) {
        return emptyList()
    }
    // Chromium's helpers that this KaSH started (its zygote's renderers too) are its own, not another KaSH's.
    val own = if (self == ProcessHandle.current().pid()) ProcessHandle.current().descendants().map { it.pid() }.toList().toSet() else emptySet()
    return entries.mapNotNull { entry ->
        val pid = entry.name.toLongOrNull()?.takeIf { it != self && it !in own } ?: return@mapNotNull null
        val executable = try {
            Files.readSymbolicLink(entry.resolve("exe")).toString().removeSuffix(" (deleted)")
        } catch (_: Exception) {
            return@mapNotNull null
        }
        pid.takeIf { Paths.get(executable).startsWith(real) }
    }
}

/** Copies the tree at [source] to [target], which must not exist: with the permissions and times of its files, and its links as links. */
internal fun copyTree(source: Path, target: Path) {
    Files.walkFileTree(source, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
            Files.copy(dir, target.resolve(source.relativize(dir).toString()), StandardCopyOption.COPY_ATTRIBUTES)
            return FileVisitResult.CONTINUE
        }

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            val to = target.resolve(source.relativize(file).toString())
            if (attrs.isSymbolicLink) Files.createSymbolicLink(to, Files.readSymbolicLink(file))
            else Files.copy(file, to, StandardCopyOption.COPY_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS)
            return FileVisitResult.CONTINUE
        }
    })
}

/** Deletes the tree at [path], whose links are deleted and not followed; nothing when it is not there. */
internal fun deleteTree(path: Path) {
    if (!path.exists(LinkOption.NOFOLLOW_LINKS)) return
    if (!path.isDirectory(LinkOption.NOFOLLOW_LINKS)) {
        Files.delete(path)
        return
    }
    Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            Files.delete(file)
            return FileVisitResult.CONTINUE
        }

        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
            if (exc != null) throw exc
            Files.delete(dir)
            return FileVisitResult.CONTINUE
        }
    })
}

/** What the process that outlives KaSH does once it has exited: open the installed copy, remove the installation, or finish an update. */
internal sealed interface LinuxExitStep {
    data class Open(val launcher: Path) : LinuxExitStep

    /** The folder of the application, and its menu entry and autostart entry when they are KaSH's ([desktopEntryLaunches]). */
    data class Remove(val folder: Path, val desktopEntry: Path?, val autostartEntry: Path? = null) : LinuxExitStep

    /** The previous version, which an update put aside ([old]), is deleted, and the new one opened when [launcher] is given. */
    data class Replace(val old: Path, val launcher: Path?) : LinuxExitStep
}

/**
 * Takes out of [environment] what the launcher of jpackage put in it: `_JPACKAGE_LAUNCHER`, and the folder of the jars that it appended to
 * `LD_LIBRARY_PATH` (`:<app>/lib/app` when it was not set: an empty entry, which is the current folder). A launcher that inherits both prints the
 * usage of `java` and stops (measured with KaTTY), so the copy that the finisher opens must not have them.
 */
internal fun withoutLauncherVariables(environment: MutableMap<String, String>, appPath: String? = System.getProperty("jpackage.app-path")) {
    environment.remove("_JPACKAGE_LAUNCHER")
    val jars = appPath?.let { path ->
        try {
            Path.of(path).toAbsolutePath().normalize().parent?.parent?.resolve("lib")?.resolve("app")
        } catch (_: InvalidPathException) {
            null
        }
    } ?: return
    val libraries = environment["LD_LIBRARY_PATH"] ?: return
    val kept = libraries.split(':').filter { entry ->
        entry.isNotEmpty() && try { Path.of(entry).toAbsolutePath().normalize() != jars } catch (_: InvalidPathException) { true }
    }
    // What the launcher made of no `LD_LIBRARY_PATH` (`:<jars>`) is none again; an empty entry of the user's own goes with it.
    if (kept.isEmpty()) environment.remove("LD_LIBRARY_PATH") else environment["LD_LIBRARY_PATH"] = kept.joinToString(":")
}

/**
 * Starts the process that waits for KaSH ([pid]) to exit, then does [step]: KaSH cannot delete the folder it runs from, and the copy it opens must
 * not find the support directory locked by this one. Its output goes to [log].
 *
 * It is started **before** an update exchanges the folders, as on macOS (see `startFinisher`): once they are, the runtime that runs would start a
 * process with the `jspawnhelper` of the new version's runtime, which refuses a JVM of another build. It does nothing until it is told
 * ([Finisher.proceed]), and ends changing nothing on anything else ([Finisher.cancel], or the end of its input when KaSH ends first).
 */
internal fun startLinuxFinisher(pid: Long, step: LinuxExitStep, log: Path, shell: String = "/bin/sh", waitSeconds: Int = 120): Finisher {
    Files.createDirectories(log.parent)
    // The hang-up is ignored while it waits (a KaSH started from a terminal that closes), and given back to what it opens. A KaSH that still runs
    // when the wait is over (a quit that hangs) is left as it is: the copy it runs from is neither opened twice nor removed from under it.
    val script = """
        trap '' HUP
        read -r decision
        if [ "${'$'}decision" != go ]; then echo "Nothing to finish"; exit 0; fi
        i=0
        while kill -0 "${'$'}1" 2>/dev/null && [ ${'$'}i -lt ${'$'}((${'$'}2 * 5)) ]; do sleep 0.2; i=${'$'}((i + 1)); done
        if kill -0 "${'$'}1" 2>/dev/null; then echo "KaSH ${'$'}1 still runs after ${'$'}2 s: nothing is done"; exit 1; fi
        echo "KaSH ${'$'}1 has exited"
        case "${'$'}3" in
            open) trap - HUP; echo "Opening ${'$'}4"; exec "${'$'}4" </dev/null >/dev/null 2>&1 ;;
            remove)
                echo "Removing ${'$'}4"; rm -rf -- "${'$'}4"
                if [ -n "${'$'}5" ]; then rm -f -- "${'$'}5"; fi
                if [ -n "${'$'}6" ]; then rm -f -- "${'$'}6"; fi ;;
            replace)
                echo "Deleting the previous version, ${'$'}4"; rm -rf -- "${'$'}4"
                if [ -n "${'$'}5" ]; then trap - HUP; echo "Opening ${'$'}5"; exec "${'$'}5" </dev/null >/dev/null 2>&1; fi ;;
        esac
    """.trimIndent()
    val arguments = when (step) {
        is LinuxExitStep.Open -> listOf("open", step.launcher.toString())
        is LinuxExitStep.Remove -> listOf("remove", step.folder.toString(), step.desktopEntry?.toString().orEmpty(), step.autostartEntry?.toString().orEmpty())
        is LinuxExitStep.Replace -> listOf("replace", step.old.toString(), step.launcher?.toString().orEmpty())
    }
    val builder = ProcessBuilder(listOf(shell, "-c", script, "kash-finisher", pid.toString(), waitSeconds.toString()) + arguments)
        // Its input is a pipe from this process: what it is told, or its end when this process ends first.
        .redirectInput(ProcessBuilder.Redirect.PIPE)
        .redirectErrorStream(true)
        .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()))
    // What the launcher of this KaSH added to its environment would make the one it opens fail to start.
    withoutLauncherVariables(builder.environment())
    return Finisher(builder.start())
}
