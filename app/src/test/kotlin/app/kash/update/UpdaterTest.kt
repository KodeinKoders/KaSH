package app.kash.update

import app.kash.core.UpdateFailure
import app.kash.core.AppVersion
import app.kash.core.KashDirectories
import app.kash.core.ManagedUpdates
import app.kash.core.Settings
import app.kash.core.UpdateAction
import app.kash.core.UpdateCheck
import app.kash.core.UpdateState
import app.kash.core.UpdateTarget
import app.kash.core.UpdateUnavailable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import kotlin.io.path.createTempDirectory
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** The updater with a manifest and a disk image in files, and a verifier that stages what it is given: what is tested is what it decides. */
class UpdaterTest {
    private val folder = createTempDirectory("kash-updater")
    private val directories = KashDirectories(folder.resolve("support"))
    private val app = folder.resolve("Applications/KaSH.app").also { Files.createDirectories(it.resolve("Contents")); it.resolve("Contents/version").writeText("1.0.10") }
    private val bundle = BundleLocation.Installed(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var settings = Settings()
    private var managed = ManagedUpdates.NONE
    private val finished = mutableListOf<Boolean>()

    /** Stages a folder that says the version, which is how [versionOf] reads it back. */
    private val verifier = object : UpdateVerifier() {
        var refuse = false

        override fun verifyAndStage(dmg: Path, expected: AppVersion, staged: Path) {
            if (refuse) throw UpdateRejected("the disk image is not signed by Kodein")
            Files.createDirectories(staged.resolve("Contents"))
            staged.resolve("Contents/version").writeText(expected.toString())
        }

        override fun verifyApp(app: Path, expected: AppVersion?) {}

        override fun versionOf(app: Path): AppVersion? = runCatching { AppVersion.parse(app.resolve("Contents/version").readText()) }.getOrNull()
    }

    @AfterTest
    fun clean() {
        // Once its work has ended: the updater deletes its download after it said the state (a refusal, a failure), and on Windows that
        // deletion and this one, at once, refused to delete the file (AccessDeniedException, seen on the CI's x64 machine).
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        deleteRecursively(folder)
    }

    /** A release of [version]: its disk image and its manifest, in files. */
    private fun release(version: String): java.net.URI {
        val dmg = folder.resolve("releases/KaSH-$version.dmg").also { Files.createDirectories(it.parent) }
        val bytes = "disk image of $version".toByteArray()
        dmg.writeBytes(bytes)
        val sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        val manifest = folder.resolve("releases/latest.json")
        manifest.writeText("""{"version":"$version","dmg":"${dmg.toUri()}","size":${bytes.size},"sha256":"$sha"}""")
        return manifest.toUri()
    }

    private fun updater(feed: java.net.URI, location: BundleLocation = bundle, current: String = "1.0.10") = Updater(
        directories, AppVersion.parse(current), { settings }, scope, UpdateHttp("1.0.10"),
        managed = { managed },
        installation = MacBundleInstallation(location, verifier, directories.updates, finish = { _, _, _, relaunch, _ -> finished += relaunch; Finisher(ProcessBuilder("cat").redirectOutput(ProcessBuilder.Redirect.DISCARD).start()) }),
        feedOverride = feed, firstCheckDelay = 0.milliseconds,
    )

    private fun Updater.awaitState(predicate: (UpdateState) -> Boolean): UpdateState = runBlocking {
        withTimeout(10_000) { state.first(predicate) }
    }

    @Test
    fun aNewerVersionIsDownloadedAndInstalledOnQuit() {
        val updater = updater(release("1.0.11"))
        updater.checkNow()
        val ready = assertIs<UpdateState.Ready>(updater.awaitState { it is UpdateState.Ready || it is UpdateState.Failed })
        assertEquals(AppVersion.parse("1.0.11"), ready.version)
        assertFalse(Files.list(directories.updates).use { files -> files.anyMatch { it.fileName.toString().endsWith(".dmg") } }, "the disk image is kept")
        assertTrue(Files.exists(Path.of(directories.updates.resolve("last-check").toString())))

        assertTrue(updater.installsAtExit(relaunch = false))
        assertTrue(updater.installAtExit(relaunch = false))
        assertEquals("1.0.11", app.resolve("Contents/version").readText())
        assertEquals("1.0.10", bundle.staged.resolve("Contents/version").readText())
        assertEquals(listOf(false), finished)
    }

    @Test
    fun aVersionThatIsNotNewerIsNothing() {
        val updater = updater(release("1.0.10"))
        updater.checkNow()
        assertIs<UpdateState.UpToDate>(updater.awaitState { it is UpdateState.UpToDate || it is UpdateState.Failed })
        assertFalse(updater.installAtExit(relaunch = true))
        assertFalse(Files.exists(bundle.staged))
    }

    @Test
    fun toNotifyIsToSayAndToDownloadOnlyWhenAsked() {
        settings = Settings(updateAction = UpdateAction.NOTIFY)
        val updater = updater(release("1.0.12"))
        updater.checkNow()
        val available = assertIs<UpdateState.Available>(updater.awaitState { it is UpdateState.Available || it is UpdateState.Failed })
        assertEquals(AppVersion.parse("1.0.12"), available.manifest.version)
        assertFalse(Files.exists(bundle.staged))

        updater.downloadAvailable()
        assertIs<UpdateState.Ready>(updater.awaitState { it is UpdateState.Ready || it is UpdateState.Failed })
        // Notify only: quitting does not install, a restart that the user asks for does.
        assertFalse(updater.installsAtExit(relaunch = false))
        assertTrue(updater.installsAtExit(relaunch = true))
    }

    @Test
    fun toDownloadIsNotToInstallOnQuit() {
        settings = Settings(updateAction = UpdateAction.DOWNLOAD)
        val updater = updater(release("1.0.12"))
        updater.checkNow()
        assertIs<UpdateState.Ready>(updater.awaitState { it is UpdateState.Ready || it is UpdateState.Failed })
        assertFalse(updater.installsAtExit(relaunch = false))
        assertTrue(updater.installsAtExit(relaunch = true))
    }

    @Test
    fun aVersionThatTheVerifierRefusesIsAFailureAndNothingIsStaged() {
        verifier.refuse = true
        val updater = updater(release("1.0.11"))
        updater.checkNow()
        val failed = assertIs<UpdateState.Failed>(updater.awaitState { it is UpdateState.Failed || it is UpdateState.Ready })
        assertEquals(UpdateFailure.Refused("the disk image is not signed by Kodein"), failed.reason)
        assertFalse(Files.exists(bundle.staged))
    }

    @Test
    fun aManifestThatCannotBeReadIsAFailureWhenTheUserAsked() {
        val updater = updater(folder.resolve("nothing.json").toUri())
        updater.checkNow()
        assertIs<UpdateState.Failed>(updater.awaitState { it is UpdateState.Failed })
    }

    @Test
    fun theOrganizationCanTurnTheUpdatesOff() {
        managed = ManagedUpdates(disabled = true)
        val updater = updater(release("1.0.11"))
        updater.checkNow()
        assertEquals(UpdateState.Unavailable(UpdateUnavailable.DISABLED_BY_ADMIN), updater.awaitState { it is UpdateState.Unavailable })
    }

    @Test
    fun theOrganizationCanImposeTheAction() {
        managed = ManagedUpdates(action = UpdateAction.NOTIFY)
        val updater = updater(release("1.0.11"))
        updater.checkNow()
        assertIs<UpdateState.Available>(updater.awaitState { it is UpdateState.Available || it is UpdateState.Ready })
    }

    @Test
    fun anApplicationThatCannotBeReplacedSaysWhy() {
        val updater = updater(release("1.0.11"), BundleLocation.Unavailable(UpdateUnavailable.TRANSLOCATED))
        updater.checkNow()
        assertEquals(UpdateState.Unavailable(UpdateUnavailable.TRANSLOCATED, RELEASES_PAGE), updater.awaitState { it is UpdateState.Unavailable })
    }

    @Test
    fun aVersionThatWasReadyAtTheLastQuitIsReadyAgain() {
        Files.createDirectories(bundle.staged.resolve("Contents"))
        bundle.staged.resolve("Contents/version").writeText("1.0.11")
        settings = Settings(updateCheck = UpdateCheck.MANUALLY)
        val updater = updater(release("1.0.11"))
        updater.start()
        assertEquals(AppVersion.parse("1.0.11"), assertIs<UpdateState.Ready>(updater.awaitState { it is UpdateState.Ready }).version)
    }

    @Test
    fun aStagedVersionThatIsNotNewerIsDeletedAtStart() {
        Files.createDirectories(bundle.staged.resolve("Contents"))
        bundle.staged.resolve("Contents/version").writeText("1.0.10")
        settings = Settings(updateCheck = UpdateCheck.MANUALLY)
        val updater = updater(release("1.0.10"))
        updater.start()
        runBlocking { withTimeout(10_000) { while (Files.exists(bundle.staged)) kotlinx.coroutines.delay(20) } }
        assertEquals(UpdateState.Idle, updater.state.value)
    }

    @Test
    fun aCheckThatIsDueIsMadeAtStart() {
        Files.createDirectories(directories.updates)
        directories.updates.resolve("last-check").writeText(Instant.now().minusSeconds(2 * 86_400).toString())
        val updater = updater(release("1.0.11"))
        updater.start()
        assertIs<UpdateState.Ready>(updater.awaitState { it is UpdateState.Ready || it is UpdateState.Failed })
    }

    @Test
    fun aCheckThatIsNotDueIsNotMade() {
        Files.createDirectories(directories.updates)
        directories.updates.resolve("last-check").writeText(Instant.now().minusSeconds(3600).toString())
        val updater = updater(release("1.0.11"))
        updater.start()
        Thread.sleep(500)
        assertEquals(UpdateState.Idle, updater.state.value)
    }

    /** An installation whose last installation of 1.0.11 failed, which counts what it stages. */
    private inner class FailedInstallation : Installation {
        val staged = mutableListOf<AppVersion>()
        private var failure: InstallFailure? = InstallFailure(AppVersion.parse("1.0.11"), UpdateFailure.InstallFailed(AppVersion.parse("1.0.11"), "1603", "install-msi.log"))
        override val target = UpdateTarget.MACOS
        override val unavailable: UpdateUnavailable? = null
        override fun downloadPath(version: AppVersion): Path = directories.updates.resolve("download-$version").also { Files.createDirectories(it.parent) }
        override fun takeBack(current: AppVersion?): AppVersion? = null
        override fun failure(): InstallFailure? = failure.also { failure = null }
        override fun stage(download: Path, version: AppVersion, signature: String?) { staged += version }
        override fun installAtExit(version: AppVersion, relaunch: Boolean) = false
    }

    @Test
    fun aVersionWhoseInstallationFailedIsSaidAndOnlyDownloadedAgainWhenTheUserAsks() {
        val installation = FailedInstallation()
        val feed = release("1.0.11")
        val updater = Updater(
            directories, AppVersion.parse("1.0.10"), { settings }, scope, UpdateHttp("1.0.10"),
            managed = { managed }, installation = installation, feedOverride = feed, firstCheckDelay = 0.milliseconds,
        )
        updater.start()
        val failed = assertIs<UpdateState.Failed>(updater.awaitState { it is UpdateState.Failed })
        assertEquals(UpdateFailure.InstallFailed(AppVersion.parse("1.0.11"), "1603", "install-msi.log"), failed.reason)
        // The look that the launch makes finds it again, and does not download it.
        runBlocking { withTimeout(10_000) { while (!Files.exists(directories.updates.resolve("last-check"))) kotlinx.coroutines.delay(20) } }
        Thread.sleep(300)
        assertIs<UpdateState.Failed>(updater.state.value)
        assertTrue(installation.staged.isEmpty(), "it was downloaded again")
        updater.checkNow()
        assertIs<UpdateState.Ready>(updater.awaitState { it is UpdateState.Ready })
        assertEquals(listOf(AppVersion.parse("1.0.11")), installation.staged)
    }
}
