@file:OptIn(ExperimentalTestApi::class)

package app.kash

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.kash.core.AppVersion
import app.kash.core.ManagedUpdates
import app.kash.core.Settings
import app.kash.core.UpdateAction
import app.kash.core.UpdateCheck
import app.kash.core.UpdateFailure
import app.kash.core.UpdateManifest
import app.kash.core.UpdateState
import app.kash.core.UpdateUnavailable
import app.kash.core.updatePolicy
import app.kash.ui.English
import app.kash.ui.French
import app.kash.ui.Kash
import app.kash.ui.KashTheme
import app.kash.ui.LocalStrings
import app.kash.ui.Strings
import app.kash.update.UpdateControls
import app.kash.update.updateStatus
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.net.URI
import java.time.Instant
import java.time.ZoneOffset
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

class UpdatesUiTest {
    private val v = AppVersion.parse("1.0.42")!!
    private val notes = URI("https://github.com/KodeinKoders/KaSH/releases/tag/v1.0.42")
    private val manifest = UpdateManifest(v, URI("https://github.com/KodeinKoders/KaSH/releases/download/v1.0.42/KaSH-1.0.42.dmg"), 1, "a".repeat(64), notes)

    private fun controls(
        state: UpdateState,
        managed: ManagedUpdates = ManagedUpdates.NONE,
        onCheck: () -> Unit = {},
        onDownload: () -> Unit = {},
        onRestart: () -> Unit = {},
        onOpen: (URI) -> Unit = {},
    ) = UpdateControls("1.0.41", MutableStateFlow(state), { updatePolicy(Settings(), managed) }, onCheck, onDownload, onRestart, onOpen)

    @Test
    fun theStatusIsSaidInKashsLanguage() {
        val zone = ZoneOffset.UTC
        val now = Instant.parse("2026-12-03T15:00:00Z")
        val checked = UpdateState.UpToDate(Instant.parse("2026-12-03T14:05:00Z"))
        assertEquals("KaSH is up to date (checked: 2:05 PM).", updateStatus(English, checked, UpdateAction.INSTALL_ON_QUIT, zone, now))
        assertEquals("KaSH est à jour (vérifié : 14:05).", updateStatus(French, checked, UpdateAction.INSTALL_ON_QUIT, zone, now))
        assertEquals(
            "KaSH 1.0.42 est prêt : il sera installé quand vous quitterez KaSH, ou redémarrez maintenant.",
            updateStatus(French, UpdateState.Ready(v, notes), UpdateAction.INSTALL_ON_QUIT),
        )
        assertEquals("KaSH 1.0.42 is ready: restart KaSH to install it.", updateStatus(English, UpdateState.Ready(v, notes), UpdateAction.DOWNLOAD))
        assertEquals(
            "La mise à jour a échoué : le serveur des mises à jour est injoignable.",
            updateStatus(French, UpdateState.Failed(UpdateFailure.Unreachable), UpdateAction.DOWNLOAD),
        )
        assertEquals(
            "The update failed: the new version was refused (the disk image is not signed by Kodein).",
            updateStatus(English, UpdateState.Failed(UpdateFailure.Refused("the disk image is not signed by Kodein")), UpdateAction.DOWNLOAD),
        )
    }

    @Test
    fun aVersionThatWasFoundIsDownloadedWhenAsked() = runComposeUiTest {
        var downloads = 0
        var opened: URI? = null
        val updates = controls(UpdateState.Available(manifest), onDownload = { downloads++ }, onOpen = { opened = it })
        setContent { KashTheme(false) { UpdatesSection(Settings(updateAction = UpdateAction.NOTIFY), updates) {} } }

        onNodeWithText("KaSH 1.0.42 is available.").assertExists()
        onNodeWithText("Version 1.0.41").assertExists()
        onNodeWithText("Download now").performClick()
        assertEquals(1, downloads)
        onNodeWithText("Release notes").performClick()
        assertEquals(notes, opened)
    }

    @Test
    fun aVersionThatIsReadyIsInstalledByARestart() = runComposeUiTest {
        var restarts = 0
        val updates = controls(UpdateState.Ready(v, notes), onRestart = { restarts++ })
        setContent { KashTheme(false) { UpdatesSection(Settings(), updates) {} } }

        onNodeWithText("Restart to update").performClick()
        assertEquals(1, restarts)
    }

    @Test
    fun theFrequencyAndTheActionGoToTheDraft() = runComposeUiTest {
        var draft by mutableStateOf(Settings())
        setContent { KashTheme(false) { UpdatesSection(draft, controls(UpdateState.Idle)) { draft = it } } }

        onNodeWithText("Weekly").performClick()
        onNodeWithText("Notify").performClick()
        assertEquals(UpdateCheck.WEEKLY, draft.updateCheck)
        assertEquals(UpdateAction.NOTIFY, draft.updateAction)
    }

    @Test
    fun whatTheOrganizationImposesIsShownAndCannotBeChanged() = runComposeUiTest {
        var draft by mutableStateOf(Settings())
        val updates = controls(UpdateState.Idle, ManagedUpdates(check = UpdateCheck.WEEKLY, action = UpdateAction.NOTIFY))
        setContent { KashTheme(false) { UpdatesSection(draft, updates) { draft = it } } }

        // The imposed values are the ones shown, whatever the user's settings say.
        onAllNodesWithText("Set by your organization.").assertCountEquals(2)
        onNode(hasText("Weekly") and hasClickAction()).assertIsNotEnabled()
        onNode(hasText("Notify") and hasClickAction()).assertIsNotEnabled()
        onNodeWithText("Check now").assertIsEnabled()
    }

    @Test
    fun aKashThatDoesNotUpdateItselfSaysWhereToDownloadIt() = runComposeUiTest {
        val releases = URI("https://github.com/KodeinKoders/KaSH/releases/latest")
        var opened: URI? = null
        val updates = controls(UpdateState.Unavailable(UpdateUnavailable.TRANSLOCATED, releases), onOpen = { opened = it })
        setContent { KashTheme(false) { UpdatesSection(Settings(), updates) {} } }

        onNodeWithText("Move KaSH to the Applications folder to get updates.").assertExists()
        onNodeWithText("Check now").assertIsNotEnabled()
        onNodeWithText("Releases page").performClick()
        assertEquals(releases, opened)
    }

    @Test
    fun theSectionIsDrawnInBothLanguagesAndThemes() {
        val states = mapOf("available" to UpdateState.Available(manifest), "ready" to UpdateState.Ready(v, notes))
        for ((name, state) in states) for ((language, strings) in listOf<Pair<String, Strings>>("en" to English, "fr" to French)) for (dark in listOf(false, true)) {
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalStrings provides strings) {
                        KashTheme(dark) {
                            // At the width of the page in Settings.
                            Box(Modifier.width(700.dp).background(Kash.colors.background).padding(28.dp)) { UpdatesSection(Settings(), controls(state)) {} }
                        }
                    }
                }
                // To look at: build/renders/settings-updates-<state>-<language>-<theme>.png.
                File("build/renders").mkdirs()
                val file = File("build/renders/settings-updates-$name-$language-${if (dark) "dark" else "light"}.png")
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
            }
        }
    }
}
