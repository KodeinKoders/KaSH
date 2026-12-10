package app.kash.update

import app.kash.core.AppVersion
import app.kash.core.parseDesktopEntry
import app.kash.core.parseExec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.isExecutable
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinuxInstallTest {
    private val root = createTempDirectory("kash-install").toRealPath()
    private val data = root.resolve("share")
    private val places = LinuxPlaces.of(mapOf("XDG_DATA_HOME" to data.toString()), root)

    @AfterTest
    fun clean() = deleteTree(root)

    // A copy as jpackage makes it: an executable launcher, the configuration that has the version, and a link as the runtime's legal notices have.
    private fun copy(at: Path, version: String): LinuxCopy {
        Files.createDirectories(at.resolve("bin"))
        Files.createDirectories(at.resolve("lib/app"))
        Files.createDirectories(at.resolve("lib/runtime/legal/java.desktop"))
        at.resolve("bin/KaSH").writeText("#!/bin/sh\necho $version\n")
        Files.setPosixFilePermissions(at.resolve("bin/KaSH"), PosixFilePermissions.fromString("rwxr-xr-x"))
        at.resolve("lib/app/KaSH.cfg").writeText("[Application]\napp.mainclass=app.kash.MainKt\n\n[JavaOptions]\njava-options=-Djpackage.app-version=$version\n")
        at.resolve("lib/KaSH.png").writeText("png")
        at.resolve("lib/runtime/LICENSE").writeText("license")
        Files.createSymbolicLink(at.resolve("lib/runtime/legal/java.desktop/LICENSE"), Path.of("../../LICENSE"))
        return linuxCopyOf(at)!!
    }

    @Test
    fun theVersionOfACopyIsTheOneThatJpackageGivesItsLauncher() {
        assertEquals(AppVersion.parse("1.1.417"), copy(root.resolve("KaSH-1.1.417"), "1.1.417").version)
        assertNull(linuxCopyOf(root), "a folder that has no launcher is no copy")
        val launcher = root.resolve("KaSH-1.1.417/bin/KaSH")
        assertEquals(root.resolve("KaSH-1.1.417"), runningLinuxCopy(launcher.toString())?.folder)
        assertNull(runningLinuxCopy(null), "Gradle gives no launcher")
    }

    @Test
    fun aCopyThatRunsElsewhereAsksToBeInstalledUnlessTheInstalledOneIsAsRecent() {
        val running = copy(root.resolve("KaSH-1.1.420"), "1.1.420")
        assertIs<LinuxInstallPlace.None>(linuxInstallPlace(null, places))
        val alone = linuxInstallPlace(running, places)
        assertIs<LinuxInstallPlace.NotInstalled>(alone)
        assertTrue(asksToInstallAtLaunch(alone))

        copy(places.app, "1.1.400")
        val older = linuxInstallPlace(running, places)
        assertIs<LinuxInstallPlace.NotInstalled>(older)
        assertEquals(AppVersion.parse("1.1.400"), older.installed?.version)
        assertTrue(asksToInstallAtLaunch(older), "a newer copy offers to replace the installed one")
        assertFalse(asksToInstallAtLaunch(linuxInstallPlace(copy(root.resolve("KaSH-1.1.390"), "1.1.390"), places)), "an older one does not")
        assertFalse(asksToInstallAtLaunch(linuxInstallPlace(copy(root.resolve("KaSH-1.1.400"), "1.1.400"), places)), "nor the same version")

        assertIs<LinuxInstallPlace.Installed>(linuxInstallPlace(linuxCopyOf(places.app), places))
        assertFalse(asksToInstallAtLaunch(linuxInstallPlace(linuxCopyOf(places.app), places)))
    }

    @Test
    fun installingCopiesTheFolderWithItsPermissionsAndLinksAndWritesTheMenuEntry() {
        val running = copy(root.resolve("KaSH-1.1.420"), "1.1.420")
        val installed = installLinuxCopy(running, places) { false }
        assertEquals(places.app, installed.folder)
        assertTrue(places.app.resolve("bin/KaSH").isExecutable(), "the launcher stays executable")
        assertTrue(places.app.resolve("lib/runtime/legal/java.desktop/LICENSE").isSymbolicLink(), "a link stays a link")
        assertEquals("license", places.app.resolve("lib/runtime/legal/java.desktop/LICENSE").readText())
        assertTrue(running.folder.resolve("bin/KaSH").exists(), "the copy that runs is left as it is")
        val entry = parseDesktopEntry("kash", places.desktopEntry.readText())!!
        assertEquals(listOf(places.app.resolve("bin/KaSH").toString()), parseExec(entry.exec!!))
        assertTrue(desktopEntryLaunches(places.desktopEntry, places.app))
        assertFalse(root.resolve("share/.KaSH-app.install").exists(), "nothing is left beside it")
    }

    @Test
    fun replacingPutsTheNewCopyInPlaceAndTakesTheOldOneAway() {
        copy(places.app, "1.1.400")
        places.app.resolve("lib/app/old.jar").writeText("old")
        installLinuxCopy(copy(root.resolve("KaSH-1.1.420"), "1.1.420"), places) { false }
        assertEquals(AppVersion.parse("1.1.420"), linuxCopyOf(places.app)?.version)
        assertFalse(places.app.resolve("lib/app/old.jar").exists(), "nothing of the old copy is mixed with the new one")
        assertFalse(data.resolve(".KaSH-app.old").exists())
    }

    @Test
    fun aCopyIsNotReplacedWhileAKashRunsFromItNorWhatIsNotACopy() {
        copy(places.app, "1.1.400")
        val running = copy(root.resolve("KaSH-1.1.420"), "1.1.420")
        val refused = assertFailsWith<LinuxInstallRefused> { installLinuxCopy(running, places) { folder -> folder == places.app } }
        assertEquals(LinuxInstallRefused.Reason.RUNNING, refused.reason)
        assertEquals(AppVersion.parse("1.1.400"), linuxCopyOf(places.app)?.version)
        assertFalse(places.desktopEntry.exists())

        deleteTree(places.app)
        Files.createDirectories(places.app)
        places.app.resolve("notes.txt").writeText("mine")
        assertEquals(LinuxInstallRefused.Reason.NOT_KASH, assertFailsWith<LinuxInstallRefused> { installLinuxCopy(running, places) { false } }.reason)
        assertEquals("mine", places.app.resolve("notes.txt").readText(), "what the user keeps there is not deleted")
    }

    @Test
    fun theMenuEntryGivesTheLauncherBackWhateverItsPathHasAndNamesTheClassOfTheWindows() {
        val folder = root.resolve("a \"strange\" \$HOME %u `x` \\ folder")
        val written = LinuxCopy(folder, null)
        val text = desktopEntryText(written)
        val entry = parseDesktopEntry("kash", text)!!
        assertEquals(listOf(folder.resolve("bin/KaSH").toString()), parseExec(entry.exec!!), text)
        assertTrue("TryExec=${folder.resolve("bin/KaSH").toString().replace("\\", "\\\\")}" in text.lines(), text)
        val lines = text.lines()
        // As the specification writes it: in double quotes with `"`, `` ` ``, `$` and `\` escaped and `%` doubled, then the backslashes doubled
        // again for the file (a reader that is not this one, GLib's, does not forgive what this one would).
        val quoted = "\"" + folder.resolve("bin/KaSH").toString()
            .replace("\\", "\\\\").replace("\"", "\\\"").replace("`", "\\`").replace("$", "\\$").replace("%", "%%") + "\""
        assertTrue("Exec=${quoted.replace("\\", "\\\\")}" in lines, text)
        assertTrue("Icon=${folder.resolve("lib/KaSH.png").toString().replace("\\", "\\\\")}" in lines, text)
        // The class that the windows have (measured with xprop: AWT names it after the main class), which the dock matches the entry with.
        assertTrue("StartupWMClass=app-kash-MainKt" in lines, text)
    }

    @Test
    fun theClassOfTheWindowsIsTheOneThatAwtMakesOfTheMainClass() {
        // AWT names the class of the windows after the class whose `main` started the program, its dots as dashes.
        assertEquals(WINDOW_CLASS, "app.kash.MainKt".replace('.', '-'))
        // That class has a main: renaming it changes the class of the windows, and the entry with it.
        Class.forName("app.kash.MainKt").getMethod("main", Array<String>::class.java)
    }

    @Test
    fun anEntryThatStartsAnotherProgramIsNotKashs() {
        Files.createDirectories(places.desktopEntry.parent)
        places.desktopEntry.writeText("[Desktop Entry]\nType=Application\nName=Mine\nExec=/usr/bin/mine %U\n")
        assertFalse(desktopEntryLaunches(places.desktopEntry, places.app))
        assertFalse(desktopEntryLaunches(data.resolve("missing.desktop"), places.app))
    }

    @Test
    fun theProcessesOfAFolderAreTheOnesWhoseExecutableIsInIt() {
        val proc = root.resolve("proc")
        val launcher = copy(places.app, "1.1.400").launcher
        fun process(pid: Long, executable: String) {
            Files.createDirectories(proc.resolve("$pid"))
            Files.createSymbolicLink(proc.resolve("$pid/exe"), Path.of(executable))
        }
        process(10, launcher.toString())
        process(11, "/usr/bin/bash")
        process(12, "$launcher (deleted)")
        process(13, launcher.toString())
        Files.createDirectories(proc.resolve("self"))
        Files.createDirectories(proc.resolve("14"))
        assertEquals(listOf(10L, 12L), processesRunningFrom(places.app, proc, self = 13).sorted())
        assertEquals(emptyList(), processesRunningFrom(places.app, root.resolve("nothing"), self = 13))
    }

    @Test
    fun theFinisherOpensTheInstalledCopyOnceKashHasExited() {
        val marker = root.resolve("opened")
        val launcher = root.resolve("launcher")
        launcher.writeText("#!/bin/sh\necho opened > '$marker'\n")
        Files.setPosixFilePermissions(launcher, PosixFilePermissions.fromString("rwxr-xr-x"))
        val kash = ProcessBuilder("sleep", "1").start()
        val log = root.resolve("updates/install.log")
        val finisher = startLinuxFinisher(kash.pid(), LinuxExitStep.Open(launcher), log)
        finisher.proceed()
        Thread.sleep(300)
        assertFalse(marker.exists(), "nothing is opened while KaSH runs")
        assertTrue(finisher.process.waitFor(10, TimeUnit.SECONDS), log.readText())
        assertEquals("opened", marker.readText().trim())
    }

    @Test
    fun theFinisherRemovesTheInstallationOnceKashHasExited() {
        copy(places.app, "1.1.400")
        writeDesktopEntry(places.desktopEntry, linuxCopyOf(places.app)!!)
        val kash = ProcessBuilder("sleep", "0.5").start()
        val autostart = root.resolve("config/autostart/kash.desktop")
        writeDesktopEntry(autostart, linuxCopyOf(places.app)!!)
        val finisher = startLinuxFinisher(kash.pid(), LinuxExitStep.Remove(places.app, places.desktopEntry, autostart), root.resolve("install.log"))
        finisher.proceed()
        assertTrue(finisher.process.waitFor(10, TimeUnit.SECONDS))
        assertFalse(places.app.exists())
        assertFalse(places.desktopEntry.exists())
        assertFalse(autostart.exists(), "the login item goes with it")
        assertTrue(data.exists(), "the data folder stays")
    }

    @Test
    fun theFinisherDoesNothingWhenKashStillRunsAfterItsWait() {
        copy(places.app, "1.1.400")
        val kash = ProcessBuilder("sleep", "30").start()
        try {
            val log = root.resolve("install.log")
            val finisher = startLinuxFinisher(kash.pid(), LinuxExitStep.Remove(places.app, null), log, waitSeconds = 1)
            finisher.proceed()
            assertTrue(finisher.process.waitFor(10, TimeUnit.SECONDS))
            assertEquals(1, finisher.process.exitValue())
            assertTrue(places.app.exists(), "a copy that runs is not removed")
            assertTrue(log.readText().contains("still runs after 1 s"), log.readText())
        } finally {
            kash.destroyForcibly()
        }
    }

    private val steps = mutableListOf<LinuxExitStep>()

    private fun installer(running: LinuxCopy?, quit: () -> Unit, install: (LinuxCopy, LinuxPlaces) -> LinuxCopy = { copy, at -> installLinuxCopy(copy, at) { false } }, othersRunFrom: (Path) -> Boolean = { false }) =
        LinuxInstaller(
            places, running, CoroutineScope(Dispatchers.IO), root.resolve("install.log"), data.resolve("KaSH"), root.resolve("config/autostart/kash.desktop"),
            quit = quit, install = install,
            finish = { _, step, _ -> steps += step; Finisher(ProcessBuilder("true").start()) },
            othersRunFrom = othersRunFrom,
        )

    @Test
    fun theInstallerInstallsThenQuitsAndOpensTheInstalledCopyAtExit() = runBlocking {
        val running = copy(root.resolve("KaSH-1.1.420"), "1.1.420")
        val quit = CompletableDeferred<Unit>()
        val installer = installer(running, quit = { quit.complete(Unit) })
        // Nothing to finish before it was asked.
        installer.finishAtExit()
        assertEquals(emptyList(), steps)
        installer.install()
        withTimeout(10_000) { quit.await() }
        assertTrue(installer.status.value.installed)
        installer.finishAtExit()
        assertEquals(listOf<LinuxExitStep>(LinuxExitStep.Open(places.app.resolve("bin/KaSH"))), steps)
    }

    @Test
    fun aFailedInstallationSaysWhy() = runBlocking {
        copy(places.app, "1.1.400")
        val installer = installer(copy(root.resolve("KaSH-1.1.420"), "1.1.420"), quit = { error("no quit when it failed") }, install = { copy, at -> installLinuxCopy(copy, at) { true } })
        installer.install()
        val failed = withTimeout(10_000) { installer.status.first { it.failure != null } }
        assertEquals(InstallFailureReason.Running(places.app), failed.failure)
        assertFalse(failed.working)
    }

    @Test
    fun uninstallingRemovesTheFolderAndKashsEntriesOnlyOnceItHasQuit() {
        val installed = copy(places.app, "1.1.400")
        writeDesktopEntry(places.desktopEntry, installed)
        val autostart = root.resolve("config/autostart/kash.desktop")
        writeDesktopEntry(autostart, installed)
        var quits = 0
        val installer = installer(linuxCopyOf(places.app.toRealPath()), quit = { quits++ })
        assertIs<LinuxInstallPlace.Installed>(installer.status.value.place)
        installer.uninstall()
        assertEquals(1, quits)
        assertTrue(places.app.exists(), "nothing is removed while it runs")
        installer.finishAtExit()
        assertEquals(listOf<LinuxExitStep>(LinuxExitStep.Remove(places.app, places.desktopEntry, autostart)), steps)

        // Entries that are not KaSH's stay.
        places.desktopEntry.writeText("[Desktop Entry]\nType=Application\nName=Mine\nExec=/usr/bin/mine\n")
        Files.delete(autostart)
        installer.uninstall()
        installer.finishAtExit()
        assertEquals(LinuxExitStep.Remove(places.app, null, null), steps.last())
    }

    @Test
    fun anUpdateIsNotInstalledWhenTheCopyIsRemovedButIsOtherwise() {
        copy(places.app, "1.1.400")
        val installer = installer(linuxCopyOf(places.app.toRealPath()), quit = {})
        var updates = 0
        installer.finishAtExit { updates++ }
        assertEquals(1, updates, "nothing asked: the update that waits is installed")
        installer.uninstall()
        installer.finishAtExit { updates++ }
        assertEquals(1, updates, "a copy that is removed is not updated, and its finisher was started before any exchange")
        assertEquals(1, steps.size)
    }

    @Test
    fun uninstallingIsRefusedWhileAnotherKashRunsFromTheInstalledCopy() {
        copy(places.app, "1.1.400")
        var quits = 0
        val installer = installer(linuxCopyOf(places.app.toRealPath()), quit = { quits++ }, othersRunFrom = { it == places.app })
        installer.uninstall()
        installer.finishAtExit()
        assertEquals(0, quits, "it does not quit")
        assertEquals(emptyList(), steps)
        assertEquals(InstallFailureReason.Running(places.app), installer.status.value.failure)
    }

    @Test
    fun theFailuresAreSaidWithTheHomeAsATilde() {
        val home = root
        assertEquals("~/share/KaSH-app", displayPath(places.app, home))
        assertEquals("/elsewhere", displayPath(Path.of("/elsewhere"), home))
    }
}
