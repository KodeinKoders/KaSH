package app.kash.update

import app.kash.core.AppVersion
import app.kash.core.MinisignPublicKey
import app.kash.core.UpdateTarget
import app.kash.core.UpdateUnavailable
import org.junit.Assume.assumeTrue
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The updates of Linux, as KaTTY's: a signed archive unpacked next to the installed copy, exchanged with it when KaSH quits. */
class LinuxUpdateTest {
    private val root = createTempDirectory("kash-update").toRealPath()
    private val places = LinuxPlaces.of(mapOf("XDG_DATA_HOME" to root.resolve("share").toString()), root)
    private val installed = LinuxLocation.Installed(places.app, places.desktopEntry)
    private val updates = root.resolve("support/updates")
    private val v123 = AppVersion.parse("1.2.3")!!

    @AfterTest
    fun clean() = deleteTree(root)

    private fun resource(name: String): Path {
        val file = root.resolve("downloads").resolve(name)
        Files.createDirectories(file.parent)
        checkNotNull(javaClass.getResourceAsStream("/app/kash/update/linux/$name")) { "no $name" }
            .use { Files.copy(it, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
        return file
    }

    private fun text(name: String) = resource(name).readText()

    // The archives of these tests are signed by a key made for them (`minisign -G -E -W`), not KaSH's.
    private val key = MinisignPublicKey.parse(text("test.pub").lines()[1])

    private val steps = mutableListOf<LinuxExitStep>()

    // The version installed when the finisher was started: it has to be before the exchange (the runtime's jspawnhelper, see startLinuxFinisher).
    private val installedWhenFinisherStarted = mutableListOf<AppVersion?>()

    private fun installation(location: LinuxLocation = installed, target: UpdateTarget = UpdateTarget.LINUX_X64, othersRun: Boolean = false, key: MinisignPublicKey = this.key) =
        LinuxInstallation(target, location, updates, key, othersRunFrom = { othersRun }, finish = { _, step, _ ->
            steps += step
            installedWhenFinisherStarted += linuxCopyOf(places.app)?.version
            Finisher(ProcessBuilder("true").start())
        })

    private fun installedCopy(version: String): LinuxCopy {
        Files.createDirectories(places.app.resolve("bin"))
        Files.createDirectories(places.app.resolve("lib/app"))
        places.app.resolve("bin/KaSH").writeText("#!/bin/sh\n")
        Files.setPosixFilePermissions(places.app.resolve("bin/KaSH"), PosixFilePermissions.fromString("rwxr-xr-x"))
        places.app.resolve("lib/app/KaSH.cfg").writeText("[JavaOptions]\njava-options=-Djpackage.app-version=$version\n")
        return linuxCopyOf(places.app)!!
    }

    @Test
    fun onlyTheInstalledCopyUpdatesItself() {
        val installedCopy = installedCopy("1.2.0")
        assertEquals(installed, locateLinuxInstallation(linuxCopyOf(places.app.toRealPath()), places))
        val elsewhere = root.resolve("Downloads/KaSH-1.2.0")
        Files.createDirectories(elsewhere)
        copyTree(installedCopy.folder, elsewhere.resolve("x"))
        assertEquals(LinuxLocation.Unavailable(UpdateUnavailable.NOT_PACKAGED), locateLinuxInstallation(linuxCopyOf(elsewhere.resolve("x")), places))
        assertEquals(LinuxLocation.Unavailable(UpdateUnavailable.NOT_PACKAGED), locateLinuxInstallation(null, places), "Gradle")
        assertEquals(UpdateUnavailable.NOT_PACKAGED, installation(LinuxLocation.Unavailable(UpdateUnavailable.NOT_PACKAGED)).unavailable)
        assertNull(installation().unavailable)
        assertEquals(updates.resolve("KaSH-1.2.3-linux-x64.tar.gz"), installation().downloadPath(v123))
    }

    @Test
    fun aSignedArchiveIsUnpackedNextToTheInstalledCopyAndWaitsThere() {
        installedCopy("1.2.0")
        val archive = resource("KaSH-1.2.3-linux-x64.tar.gz")
        installation().stage(archive, v123, text("KaSH-1.2.3-linux-x64.tar.gz.minisig"))

        val staged = linuxCopyOf(installed.staged)
        assertEquals(v123, staged?.version)
        assertTrue(staged!!.launcher.isExecutable(), "the launcher stays executable")
        assertTrue(installed.staged.resolve("lib/runtime/legal/link").isSymbolicLink(), "a link stays a link")
        assertFalse(places.app.resolveSibling(".KaSH-app.unpack").exists(), "what was unpacked is moved, then nothing is left")
        assertEquals(AppVersion.parse("1.2.0"), linuxCopyOf(places.app)?.version, "the installed copy is not touched")

        // A launch takes back what waits when it is newer, and deletes it otherwise.
        assertEquals(v123, installation().takeBack(AppVersion.parse("1.2.0")))
        assertNull(installation().takeBack(v123))
        assertFalse(installed.staged.exists())
    }

    @Test
    fun anArchiveThatTheSignatureDoesNotVouchForIsRefused() {
        installedCopy("1.2.0")
        val name = "KaSH-1.2.3-linux-x64.tar.gz"
        val signature = text("$name.minisig")
        fun refused(block: () -> Unit) = assertFailsWith<UpdateRejected>(block = block).message!!

        assertEquals("the archive has no signature", refused { installation().stage(resource(name), v123, null) })

        val changed = resource(name).also { Files.write(it, Files.readAllBytes(it).also { bytes -> bytes[bytes.size - 1] = (bytes[bytes.size - 1] + 1).toByte() }) }
        assertEquals("the archive is not signed by Kodein (the signature does not match the file)", refused { installation().stage(changed, v123, signature) })
        deleteTree(changed)

        // Signed, but by the key of the tests, not KaSH's.
        assertEquals(
            "the archive is not signed by Kodein (the signature is not of KaSH's key)",
            refused { LinuxInstallation(UpdateTarget.LINUX_X64, installed, updates).stage(resource(name), v123, signature) },
        )

        // The archive of x64, offered to an ARM64: its trusted comment names it.
        assertEquals(
            "the signature is the one of $name, not of KaSH-1.2.3-linux-arm64.tar.gz",
            refused { installation(target = UpdateTarget.LINUX_ARM64).stage(resource(name), v123, signature) },
        )

        // Signed as the archive of 1.2.3, but holding 1.2.4.
        assertEquals("the archive does not hold KaSH 1.2.3", refused { installation().stage(resource("other-version.tar.gz"), v123, text("other-version.tar.gz.minisig")) })

        assertFalse(installed.staged.exists(), "nothing waits")
        assertFalse(places.app.resolveSibling(".KaSH-app.unpack").exists())
    }

    @Test
    fun theNewVersionTakesThePlaceOfTheInstalledCopyWhenKashQuits() {
        installedCopy("1.2.0")
        writeDesktopEntry(places.desktopEntry, linuxCopyOf(places.app)!!)
        places.desktopEntry.writeText(places.desktopEntry.readText().replace("Name=KaSH", "Name=KaSH of an older version"))
        installation().stage(resource("KaSH-1.2.3-linux-x64.tar.gz"), v123, text("KaSH-1.2.3-linux-x64.tar.gz.minisig"))

        // Not while another KaSH runs from the installed copy.
        assertFalse(installation(othersRun = true).installAtExit(v123, relaunch = false))
        assertEquals(AppVersion.parse("1.2.0"), linuxCopyOf(places.app)?.version)
        assertEquals(emptyList(), steps)

        assertTrue(installation().installAtExit(v123, relaunch = true))
        assertEquals(v123, linuxCopyOf(places.app)?.version)
        assertEquals(AppVersion.parse("1.2.0"), linuxCopyOf(installed.staged)?.version, "the previous version waits to be deleted")
        assertEquals(listOf<LinuxExitStep>(LinuxExitStep.Replace(installed.staged, places.app.resolve("bin/KaSH"))), steps)
        assertEquals(listOf(AppVersion.parse("1.2.0")), installedWhenFinisherStarted, "the finisher is started before the folders are exchanged")
        assertTrue(places.desktopEntry.readText().contains("Name=KaSH\n"), "the menu entry is written again by the new version")

        // Without a restart, nothing is opened.
        installation().stage(resource("KaSH-1.2.3-linux-x64.tar.gz"), v123, text("KaSH-1.2.3-linux-x64.tar.gz.minisig"))
        installation().installAtExit(v123, relaunch = false)
        assertEquals(LinuxExitStep.Replace(installed.staged, null), steps.last())
    }

    @Test
    fun aFailedExchangeChangesNothing() {
        installedCopy("1.2.0")
        installation().stage(resource("KaSH-1.2.3-linux-x64.tar.gz"), v123, text("KaSH-1.2.3-linux-x64.tar.gz.minisig"))
        // EACCES: not a refusal of the file system to exchange two names, which two renames would do instead.
        val failing = LinuxInstallation(UpdateTarget.LINUX_X64, installed, updates, key, othersRunFrom = { false }, finish = { _, step, _ ->
            steps += step
            Finisher(ProcessBuilder("true").start())
        }, exchange = { _, _ -> 13 })
        assertFalse(failing.installAtExit(v123, relaunch = true))
        assertEquals(AppVersion.parse("1.2.0"), linuxCopyOf(places.app)?.version)
        assertEquals(v123, linuxCopyOf(installed.staged)?.version)
    }

    @Test
    fun renameat2ExchangesTwoFoldersAtOnce() {
        assumeTrue("renameat2 is Linux's", System.getProperty("os.name").startsWith("Linux"))
        val a = Files.createDirectories(root.resolve("a")).also { it.resolve("file").writeText("a") }
        val b = Files.createDirectories(root.resolve("b")).also { it.resolve("file").writeText("b") }
        assertEquals(0, renameExchange(a, b))
        assertEquals("b", a.resolve("file").readText())
        assertEquals("a", b.resolve("file").readText())
    }

    @Test
    fun theFinisherDeletesThePreviousVersionAndOpensTheNewOneOnceToldToGoOn() {
        val old = Files.createDirectories(root.resolve(".KaSH-app.update/bin"))
        val marker = root.resolve("opened")
        val launcher = root.resolve("launcher")
        launcher.writeText("#!/bin/sh\necho opened > '$marker'\n")
        Files.setPosixFilePermissions(launcher, PosixFilePermissions.fromString("rwxr-xr-x"))
        val kash = ProcessBuilder("sleep", "0.5").start()
        val log = root.resolve("install.log")
        val finisher = startLinuxFinisher(kash.pid(), LinuxExitStep.Replace(old.parent, launcher), log)
        finisher.proceed()
        assertTrue(finisher.process.waitFor(10, TimeUnit.SECONDS), log.readText())
        assertFalse(old.parent.exists())
        assertEquals("opened", marker.readText().trim())
    }

    @Test
    fun aFinisherThatIsToldToStopChangesNothing() {
        val old = Files.createDirectories(root.resolve(".KaSH-app.update/bin"))
        val log = root.resolve("install.log")
        val finisher = startLinuxFinisher(ProcessHandle.current().pid(), LinuxExitStep.Replace(old.parent, null), log)
        finisher.cancel()
        assertTrue(finisher.process.waitFor(10, TimeUnit.SECONDS), log.readText())
        assertTrue(old.exists())
        assertTrue(log.readText().contains("Nothing to finish"))
    }
}
