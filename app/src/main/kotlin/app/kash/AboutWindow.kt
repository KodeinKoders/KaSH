package app.kash

import androidx.compose.runtime.collectAsState
import app.kash.core.UpdateState
import app.kash.core.UpdateUnavailable
import app.kash.update.UpdateControls
import app.kash.update.canCheck
import app.kash.update.updateStatus
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogModalityType
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import app.kash.platform.HostSystem
import app.kash.platform.hostSystem
import app.kash.ui.Kash
import app.kash.ui.KashColors
import app.kash.ui.LocalUiScale
import app.kash.ui.UiScaled
import app.kash.ui.Strings
import app.kash.ui.strings
import org.jetbrains.jewel.ui.component.Text
import org.slf4j.LoggerFactory
import java.awt.Desktop
import java.awt.EventQueue
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

private val logger = LoggerFactory.getLogger("app.kash.AboutWindow")

/** Where the credits of the About window link to. */
internal const val KODEIN_KODERS_URL = "https://kodein-koders.com"

/** What the About window says of the version: the project's, and the commit it was built from (see `buildConfig` in `app/build.gradle.kts`). */
internal fun versionText(strings: Strings, version: String = BuildConfig.VERSION, commit: String = BuildConfig.GIT_COMMIT): String =
    if (commit.isEmpty() || commit == "unknown") strings.aboutVersion(version) else strings.aboutVersion("$version ($commit)")

/**
 * What the About window says of the branch it was built on (see `buildConfig` in `app/build.gradle.kts`): `Branch feature/x`, and `null` for main,
 * which is what is distributed, and for a build of no branch, which is not shown.
 */
internal fun branchText(strings: Strings, branch: String = BuildConfig.GIT_BRANCH): String? =
    if (branch.isEmpty() || branch == "main") null else strings.aboutBranch(branch)

/**
 * What the About window says of when the commit it was built from was made (see `buildConfig` in `app/build.gradle.kts`), in the user's time zone,
 * written the same in every language (`2026-11-03 19:43`); `null` when the date cannot be read, and it is not shown.
 */
internal fun commitDateText(strings: Strings, date: String = BuildConfig.GIT_COMMIT_DATE, zone: ZoneId = ZoneId.systemDefault()): String? = try {
    strings.aboutCommitted(COMMIT_DATE_FORMAT.format(OffsetDateTime.parse(date).atZoneSameInstant(zone)))
} catch (e: DateTimeParseException) {
    null
}

/**
 * What the About window says of the Chromium that shows the pages: its version as the running CEF gives it (`Chromium 150.0.7871.290`), `null`
 * when it gives none (`BrowserEngine.chromiumVersion` is then `unknown`), and it is not shown.
 */
internal fun chromiumText(strings: Strings, version: String?): String? =
    if (version.isNullOrBlank() || version == "unknown") null else strings.aboutChromium(version)

private val COMMIT_DATE_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")

/**
 * Makes the About item of the application menu of macOS call [onAbout], so that it shows [AboutWindow] and not the system's panel, which for a
 * Java program says Java. Nothing is done elsewhere, and a failure leaves the system's panel.
 */
internal fun takeAboutItem(onAbout: () -> Unit) {
    if (!System.getProperty("os.name").startsWith("Mac")) return
    try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_ABOUT)) {
            Desktop.getDesktop().setAboutHandler { onAbout() }
        }
    } catch (e: Throwable) {
        logger.warn("Could not take the About item of the application menu", e)
    }
}

/**
 * Makes the Settings item of the application menu of macOS (⌘, there), after the About item, call [onSettings], which opens Settings, as KaTTY's
 * does. Nothing is done elsewhere, and a failure leaves the item disabled, as it was.
 */
internal fun takeSettingsItem(onSettings: () -> Unit) {
    if (!System.getProperty("os.name").startsWith("Mac")) return
    try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_PREFERENCES)) {
            Desktop.getDesktop().setPreferencesHandler { EventQueue.invokeLater(onSettings) }
        }
    } catch (e: Throwable) {
        logger.warn("Could not take the Settings item of the application menu", e)
    }
}

/**
 * The About window: the logo, the name and what it stands for, the version and the commit, the version of Chromium ([chromiumVersion]), and who
 * made it, with a link. A dialog that is modal for the whole application, as KaTTY's: no other window of KaSH takes a click or a key while it is
 * open. It is closed with its button, Escape or ⌘W (Ctrl+W off macOS), and keeps nothing.
 *
 * It is not a `DecoratedWindow` of Jewel, which is a frame, and a frame cannot be modal: its title bar is the system's. On macOS that bar is
 * transparent, with the content under it, as macOS's own About panels are, in the appearance of KaSH's theme.
 */
// The modality of a dialog is experimental in Compose.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun AboutWindow(chromiumVersion: String?, updates: UpdateControls, onClose: () -> Unit) {
    // As big as KaSH's text is (Settings › Appearance › Text size), which the window's content is given inside it (UiScaled).
    val content = aboutContentSize(LocalUiScale.current)
    val size = DpSize(content.width, content.height + TITLE_BAR_HEIGHT)
    val state = rememberDialogState(position = WindowPosition(Alignment.Center), size = size)
    // The text of KaSH made bigger or smaller while the window is open.
    LaunchedEffect(size) { state.size = size }
    val dark = Kash.colors === KashColors.Dark
    DialogWindow(
        onCloseRequest = onClose,
        state = state,
        title = strings.aboutTitle(APP_NAME),
        icon = remember { AppIcon.painter() },
        resizable = false,
        modalityType = DialogModalityType.ApplicationModal,
        onPreviewKeyEvent = { event ->
            val close = event.type == KeyEventType.KeyDown &&
                (event.key == Key.Escape || event.key == Key.W && event.isShortcut())
            if (close) onClose()
            close
        },
    ) {
        if (hostSystem == HostSystem.MACOS) {
            // The JetBrains Runtime reads these properties of the root pane when they change, so they apply to the dialog that is already shown.
            LaunchedEffect(dark) {
                window.rootPane.putClientProperty("apple.awt.fullWindowContent", true)
                window.rootPane.putClientProperty("apple.awt.transparentTitleBar", true)
                window.rootPane.putClientProperty("apple.awt.windowTitleVisible", false)
                window.rootPane.putClientProperty("apple.awt.windowAppearance", if (dark) "NSAppearanceNameDarkAqua" else "NSAppearanceNameAqua")
            }
        }
        UiScaled {
            AboutContent(chromiumVersion, updates = updates)
        }
    }
}

/**
 * The size of what the About window shows under its title bar, which grows with KaSH's text ([uiScale]): at a fixed size the lines wrap, and the
 * last ones are cut.
 */
internal fun aboutContentSize(uiScale: Float): DpSize = DpSize(360.dp * uiScale, 432.dp * uiScale)

/** What [APP_NAME] stands for: its capitals are its letters. A name, the same in every language. */
internal const val APP_NAME_MEANING = "Kodein aggregated Social Hub"

// The height of a title bar of the system, at most: it does not follow KaSH's text, and the content is centered in what is left.
private val TITLE_BAR_HEIGHT = 40.dp

/**
 * What the About window shows, apart from the window: [chromiumVersion] is the running Chromium's, [branch] the one it was built on. Where the
 * updates are is said under the versions, with a link that looks for one, except for a KaSH that does not update itself (one that runs from
 * Gradle).
 */
@Composable
internal fun AboutContent(
    chromiumVersion: String? = null,
    modifier: Modifier = Modifier,
    branch: String = BuildConfig.GIT_BRANCH,
    updates: UpdateControls = UpdateControls.NONE,
) {
    val colors = Kash.colors
    val strings = strings
    val logo = remember { AppIcon.painter() }
    Column(
        modifier.fillMaxSize().background(colors.panel).padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (logo != null) Image(logo, contentDescription = strings.aboutLogo(APP_NAME), modifier = Modifier.size(120.dp))
        Spacer(Modifier.height(12.dp))
        Text(APP_NAME, color = colors.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        // What the name stands for: its capitals are its letters.
        Text(APP_NAME_MEANING, color = colors.text, fontSize = 14.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(versionText(strings), color = colors.muted, fontSize = 13.sp, textAlign = TextAlign.Center)
        branchText(strings, branch)?.let { text ->
            Spacer(Modifier.height(2.dp))
            // A branch can have a name of any length: it does not push what follows out of the window.
            Text(text, color = colors.muted, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        commitDateText(strings)?.let { committed ->
            Spacer(Modifier.height(2.dp))
            Text(committed, color = colors.muted, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
        chromiumText(strings, chromiumVersion)?.let { chromium ->
            Spacer(Modifier.height(2.dp))
            Text(chromium, color = colors.muted, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
        val update = updates.state.collectAsState().value
        if ((update as? UpdateState.Unavailable)?.reason != UpdateUnavailable.NOT_PACKAGED) {
            Spacer(Modifier.height(10.dp))
            val action = remember(update) { updates.policy().action }
            Text(updateStatus(strings, update, action), color = colors.muted, fontSize = 12.sp, textAlign = TextAlign.Center)
            if (canCheck(update)) {
                Text(
                    buildAnnotatedString {
                        withLink(LinkAnnotation.Clickable("check", TextLinkStyles(SpanStyle(color = colors.accent, textDecoration = TextDecoration.Underline))) { updates.onCheck() }) {
                            append(strings.checkForUpdates)
                        }
                    },
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            buildAnnotatedString {
                append(strings.aboutMadeBy)
                withLink(
                    LinkAnnotation.Url(
                        KODEIN_KODERS_URL,
                        TextLinkStyles(SpanStyle(color = colors.accent, textDecoration = TextDecoration.Underline)),
                    ),
                ) { append("Kodein Koders") }
            },
            color = colors.text,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
        )
    }
}
