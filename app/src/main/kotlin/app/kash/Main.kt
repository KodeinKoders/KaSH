package app.kash

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.kash.browser.BrowserEngine
import app.kash.browser.BrowserShortcut
import app.kash.browser.ColorScheme
import app.kash.core.AppVersion
import app.kash.core.Inbox
import app.kash.core.KashDirectories
import app.kash.core.PageLanguages
import app.kash.core.Plugin
import app.kash.core.Service
import app.kash.core.StateFile
import app.kash.core.ThemeMode
import app.kash.core.WindowFile
import app.kash.core.WindowGeometry
import app.kash.core.deleteClosedProfiles
import app.kash.platform.HostSystem
import app.kash.platform.desktopIntegration
import app.kash.platform.hostSystem
import app.kash.ui.KashTheme
import app.kash.ui.WindowButtons
import app.kash.ui.LocalUiScale
import app.kash.ui.UiScaled
import app.kash.core.UiScales
import app.kash.ui.LocalAwtWindow
import app.kash.ui.LocalStrings
import app.kash.ui.rememberSystemDark
import app.kash.ui.readSystemDarkAtStart
import app.kash.ui.systemDarkAtStart
import app.kash.ui.stringsOf
import app.kash.update.UpdateControls
import app.kash.update.LinuxInstaller
import app.kash.update.asksToInstallAtLaunch
import app.kash.platform.linux.LinuxDesktopIntegration
import app.kash.update.UpdateHttp
import app.kash.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds
import org.jetbrains.jewel.window.DecoratedWindow
import org.slf4j.LoggerFactory
import java.awt.Desktop
import java.awt.desktop.QuitResponse
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import javax.swing.JOptionPane
import kotlin.system.exitProcess
import java.nio.file.Paths

private val logger = LoggerFactory.getLogger("app.kash.Main")

/** The system property that opens Chromium's remote debugging on that port: set by `./gradlew :app:run -Pkash.inspect`, for development only. */
private const val INSPECT_PROPERTY = "kash.inspect.port"

// How long quitting may take before the process is stopped: closing each profile waits 5 s at most for its cookies, and Chromium 20 s at most.
private val QUIT_TIMEOUT = 60.seconds

fun main() {
    // Before anything uses AWT: the menu bar of macOS is named by what this says when it starts.
    nameApplication()
    desktopIntegration.prepareProcess()
    // What KaSH fetches itself (its updates, the sites' icons, the plugins of an address) goes through the proxy that the system is set to, before
    // anything goes on the network. Chromium has its own.
    System.setProperty("java.net.useSystemProxies", "true")
    // The icon of the Dock and of the application switcher, instead of the one of Java (KaSH.app has it from its bundle).
    AppIcon.installInDock()
    val directories = KashDirectories.default()
    val file = StateFile(directories.stateFile)
    // One KaSH for one support directory: Chromium locks its profiles for the first one, and a second one would show services that are not the
    // logged-in ones, and overwrite the first one's state.
    if (!lockSupport(directories)) {
        logger.error("KaSH already runs with {}", directories.support)
        // On Windows and Linux, launching KaSH again (its Start menu entry, its shortcut, its menu entry) brings the one that runs to the front, as
        // macOS does with an application that runs (SingleInstance); the message is for when it does not answer.
        if (hostSystem != HostSystem.MACOS && SingleInstance.activateRunning(directories)) exitProcess(0)
        JOptionPane.showMessageDialog(null, stringsOf(file.load().settings.language).alreadyRunning, "KaSH", JOptionPane.WARNING_MESSAGE)
        exitProcess(1)
    }
    // Once the directory is KaSH's alone: a second KaSH, refused above, would have moved this one's log.
    logToFile(directories.logs)
    logger.info(
        "KaSH {} ({}) runs on {} {} in {}", BuildConfig.VERSION, BuildConfig.GIT_COMMIT,
        System.getProperty("java.vendor"), System.getProperty("java.runtime.version"), System.getProperty("java.home"),
    )
    // KaSH sometimes could not be quit, which could not be made to happen again: what the threads do is written when Swing's thread is stuck.
    watchEventThread(directories.hangs)
    // The profiles of the services that were deleted or erased are deleted before Chromium starts, which could still hold their files.
    val state = deleteClosedProfiles(file.load(), directories).also(file::save)
    // On this thread, not Swing's: JCEF initializes on Swing's thread, and this waits for it.
    // Chromium's own menus and error pages are in KaSH's language when it starts (they change at the next launch); the pages' languages are
    // given by KashModel.
    val engine = BrowserEngine.start(jcefBundle(), directories.profiles, inspectPort(), PageLanguages.locale(stringsOf(state.settings.language).code))
    val shim = resource("notification-shim.js")
    // The built-in plugins, then those that the user installed (a built-in plugin's id cannot be installed).
    val builtInPlugins = BuiltInPlugins.plugins()
    val installer = PluginInstaller(directories, builtInPlugins.map { it.id }.toSet())
    val installedPlugins = installer.plugins()
    // Every page gets the notifications; a plugin's service also gets its plugin's script, with the API that it reads the page with.
    val scriptsFor = { service: Service, plugin: Plugin?, language: String ->
        listOf(shim) + listOfNotNull(plugin?.let { PluginScripts.of(it, service.options, language) })
    }
    // The main window opens where it was, as big and in the mode it was in when KaSH was closed, on a screen that is still there.
    val windowFile = WindowFile(directories.windowFile)
    val geometry = windowFile.load().sanitized(screens())
    // The pages that are not shown yet are laid out at the window's size, so that their plugins have something to read.
    engine.setHiddenPageSize(geometry.width.toInt(), geometry.height.toInt())
    // Whether the system is dark, read here rather than on Swing's thread: on Linux it is a question to the desktop, over D-Bus.
    if (state.settings.theme == ThemeMode.SYSTEM) readSystemDarkAtStart()
    application {
        val model = remember {
            KashModel(state, file, directories, engine, builtInPlugins, installer, installedPlugins, scriptsFor, initialColorScheme(state.settings.theme))
        }
        val icons = remember {
            ServiceIcons(directories) { model.plugins }.also { icons ->
                model.onIcon = icons::report
                model.onPluginChanged = icons::forgetPluginIcon
            }
        }
        // KaSH's shortcuts in a page, which the page does not get (PageShortcuts).
        DisposableEffect(Unit) {
            engine.onShortcut = { model.shortcut(it, ShortcutSource.PAGE) }
            onDispose { engine.onShortcut = {} }
        }
        Kash(engine, model, icons, windowFile, geometry, directories)
    }
}

/** The lock of the support directory, held as long as the process runs: the system releases it when it ends, however it ends. */
private var supportLock: FileLock? = null

/** Takes the lock of the support directory: false when another KaSH holds it. */
private fun lockSupport(directories: KashDirectories): Boolean {
    Files.createDirectories(directories.support)
    val channel = FileChannel.open(directories.support.resolve("kash.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
    supportLock = try {
        channel.tryLock()
    } catch (e: OverlappingFileLockException) {
        null
    }
    if (supportLock == null) channel.close()
    return supportLock != null
}

/** The color scheme of [theme] when KaSH starts: given to the pages before they are loaded, so that they never show another one. */
private fun initialColorScheme(theme: ThemeMode): ColorScheme {
    val dark = when (theme) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> systemDarkAtStart()
    }
    return if (dark) ColorScheme.DARK else ColorScheme.LIGHT
}

/** The text of the resource [name] of `app/kash/`. */
private fun resource(name: String): String =
    requireNotNull(object {}.javaClass.getResource("/app/kash/$name")) { "$name is not in the resources" }.readText()

/**
 * The port of Chromium's remote debugging, when the run task asked for it ([INSPECT_PROPERTY]). Never in KaSH.app: remote debugging lets any
 * program of the machine read and drive the logged-in services.
 */
private fun inspectPort(): Int? {
    val port = System.getProperty(INSPECT_PROPERTY)?.toIntOrNull() ?: return null
    // Refused in the installed application, and when KaSH cannot tell (on macOS, the native library did not load, and KaSH.app would not be told
    // from the build).
    if (desktopIntegration.installedApplication || !desktopIntegration.knowsInstallation) {
        logger.error("Remote debugging is for development only: {} is ignored in the application bundle (or where KaSH cannot tell)", INSPECT_PROPERTY)
        return null
    }
    return port
}

/**
 * Where the JCEF native bundle is: in the resources of the application (Compose sets `compose.application.resources.dir` for the packaged
 * application and for the run task), or where `kash.jcef.bundle` says.
 */
private fun jcefBundle(): Path {
    System.getProperty("kash.jcef.bundle")?.takeIf { it.isNotBlank() }?.let { return Paths.get(it) }
    val resources = System.getProperty("compose.application.resources.dir")
        ?: error("No JCEF bundle: run KaSH with `./gradlew :app:run`, or give its path with -Dkash.jcef.bundle")
    return Paths.get(resources, "jcef")
}

@Composable
private fun ApplicationScope.Kash(engine: BrowserEngine, model: KashModel, icons: ServiceIcons, windowFile: WindowFile, geometry: WindowGeometry, directories: KashDirectories) {
    val hangs = directories.hangs
    val supportDirectory = directories.support
    val windowState = rememberWindowState(placement = geometry.mode.toPlacement(), position = geometry.toPosition(), size = geometry.toSize())
    // Where the window is, how big and in which mode is kept as it changes, and a last time when KaSH quits.
    val flushWindow = keepWindowGeometry(windowState, windowFile, geometry)
    val scope = rememberCoroutineScope()
    val notifier = remember { Notifier(model, icons) }
    // The new versions of KaSH: looked for, downloaded and checked off Swing's thread, and installed when it quits.
    val updater = remember {
        Updater(directories, AppVersion.parse(BuildConfig.VERSION), { model.state.settings }, scope, UpdateHttp(BuildConfig.VERSION)).also { it.start() }
    }
    DisposableEffect(Unit) { onDispose { updater.stop() } }
    // Once, whichever asks first: the window's close button, or the system's Quit (⌘Q, the Dock, logging out).
    val quitting = remember { booleanArrayOf(false) }
    // The quit below, for what is made before it.
    val quitLater = remember { arrayOfNulls<(Boolean) -> Unit>(1) }
    // On Linux, the copy that runs installs itself (or is uninstalled), then quits so that what was asked is finished once it exited, as KaTTY's.
    val installer = remember {
        if (hostSystem == HostSystem.LINUX) {
            LinuxInstaller.current(directories, scope, LinuxDesktopIntegration.autostartEntry()) { quitLater[0]?.invoke(false) }
        } else {
            null
        }
    }
    // The system's Quit, answered once KaSH stopped: yes, so that a logout, a restart or a shutdown goes on.
    val quitResponse = remember { arrayOfNulls<QuitResponse>(1) }
    // [relaunch]: "Restart to update", which installs the version that is ready and opens it.
    val quit: (relaunch: Boolean) -> Unit = { relaunch ->
        if (!quitting[0]) {
            quitting[0] = true
            // The main window says that KaSH quits, until it is gone (QuittingScreen).
            model.startQuitting()
            logger.info("Quitting")
            // A quit that does not end is stopped, rather than leave KaSH that can only be forced to quit by the system.
            haltIfNotQuitIn(QUIT_TIMEOUT, hangs)
            // Each step goes on when the one before fails: one that threw left KaSH idle and unable to quit, every next Quit being ignored.
            runCatching { model.save() }.onFailure { logger.error("The state could not be saved", it) }
            runCatching { flushWindow() }.onFailure { logger.error("The window could not be saved", it) }
            updater.stop()
            scope.launch {
                try {
                    // Chromium writes what the profiles still hold, then stops: off Swing's thread, which JCEF finishes the shutdown on.
                    withContext(Dispatchers.IO) { engine.shutdown() }
                } catch (e: Throwable) {
                    logger.error("Chromium could not be stopped", e)
                }
                runCatching { model.close() }.onFailure { logger.error("The model could not be closed", it) }
                // Once everything is saved and Chromium stopped (no helper of it runs from the application any more): the version that is ready
                // takes the place of this one, which goes on until it exits.
                val installUpdate = {
                    runCatching { if (updater.installsAtExit(relaunch)) updater.installAtExit(relaunch) }
                        .onFailure { logger.error("The new version could not be installed", it) }
                    Unit
                }
                // On Linux, what the user asked of the installation comes instead (the copy that was installed opens, or the one that is
                // uninstalled is removed, once this one exited): never an update too, which would exchange the folders first.
                runCatching { if (installer != null) installer.finishAtExit(otherwise = installUpdate) else installUpdate() }
                    .onFailure { logger.error("The installation could not be finished", it) }
                logger.info("Closing the windows")
                exitApplication()
                // macOS waits for this answer (NSTerminateLater): a logout, a restart or a shutdown goes on now.
                quitResponse[0]?.let { response -> runCatching { response.performQuit() }.onFailure { logger.error("The system's Quit could not be answered", it) } }
            }
        }
    }
    quitLater[0] = quit
    DisposableEffect(Unit) {
        // The system's Quit would end the process without stopping Chromium, which can lose the last writes of the profiles: it quits as the
        // close button does, and answers the system once it is done (cancelled at once, it was a refusal: macOS stopped the logout, the restart
        // or the shutdown that asked). Until the answer (NSTerminateLater), AppKit runs the main run loop in its modal panel mode only, where JCEF
        // did not schedule Chromium's work: no profile wrote its cookies, Chromium never stopped, and quitting took 25 s.
        // `jcef-native/patches/modal-panel-run-loop-mode.patch` schedules it in that mode too.
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_QUIT_HANDLER)) {
            Desktop.getDesktop().setQuitHandler { _, response ->
                quitResponse[0] = response
                quit(false)
            }
        }
        // Windows and Linux have no Quit to answer: when the user logs out or the system shuts down, Windows ends the process once its windows
        // were told (WM_ENDSESSION), and Linux sends it SIGTERM (systemd, GNOME's logout), and the JVM runs its shutdown hooks. What KaSH keeps is written there, unless it is quitting already; Chromium writes
        // its cookies itself every 30 s, and is not stopped (it is being stopped by the system too).
        val endSession = Thread({
            if (!quitting[0]) {
                logger.info("The system ends KaSH: its state is saved")
                runCatching { model.save() }.onFailure { logger.error("The state could not be saved", it) }
                runCatching { flushWindow() }.onFailure { logger.error("The window could not be saved", it) }
            }
        }, "KaSH-end-session")
        if (hostSystem != HostSystem.MACOS) Runtime.getRuntime().addShutdownHook(endSession)
        onDispose { if (hostSystem != HostSystem.MACOS) runCatching { Runtime.getRuntime().removeShutdownHook(endSession) } }
    }
    // What the windows show of the updates; "Restart to update" quits as the system's Quit does, and opens the new version.
    val updates = remember {
        UpdateControls(
            current = BuildConfig.VERSION,
            state = updater.state,
            policy = updater::policy,
            onCheck = updater::checkNow,
            onDownload = updater::downloadAvailable,
            onRestart = { quit(true) },
            onOpen = { uri -> scope.launch(Dispatchers.IO) { runCatching { Desktop.getDesktop().browse(uri) } } },
        )
    }
    // The About window, from the About item of the application menu of macOS, which would show the system's panel (Java's), and from Settings.
    DisposableEffect(Unit) {
        takeAboutItem { java.awt.EventQueue.invokeLater { model.aboutOpen = true } }
        onDispose { }
    }
    // Settings, from the Settings item of the application menu of macOS (⌘,), as the rail's gear opens it.
    DisposableEffect(Unit) {
        takeSettingsItem { model.settingsOpen = true }
        onDispose { }
    }

    val settings = model.state.settings
    val systemDark by rememberSystemDark(follow = settings.theme == ThemeMode.SYSTEM)
    val dark = when (settings.theme) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> systemDark
    }
    // The pages of the services see KaSH's theme as the system's.
    LaunchedEffect(dark) { model.colorScheme = if (dark) ColorScheme.DARK else ColorScheme.LIGHT }

    // On Linux, the questions that install or uninstall the copy that runs: a copy that is not installed asks at its start, unless the installed one
    // is as recent (KaTTY's choice).
    var installQuestion by remember { mutableStateOf(false) }
    var uninstallQuestion by remember { mutableStateOf(false) }
    LaunchedEffect(installer) { if (installer != null && asksToInstallAtLaunch(installer.status.value.place)) installQuestion = true }
    val install = remember(installer) {
        installer?.let { InstallUi(it.controls, askInstall = { installQuestion = true }, askUninstall = { uninstallQuestion = true }) } ?: InstallUi.NONE
    }

    // The badge of the Dock's icon (the taskbar's button on Windows): the total of the tabs' badges, a dot, or nothing.
    val dockBadge = Inbox.dockBadge(Inbox.badges(model.state.services, model.unread, settings), settings)

    CompositionLocalProvider(
        LocalStrings provides stringsOf(settings.language),
        LocalUiScale provides UiScales.nearest(settings.uiScale) / 100f,
        LocalInstall provides install,
    ) {
        KashTheme(dark) {
            DecoratedWindow(
                onCloseRequest = { quit(false) },
                title = "KaSH",
                icon = remember { AppIcon.painter() },
                state = windowState,
                // KaSH's shortcuts while its own views have the focus (the Unread tab, the rail): a page's go to engine.onShortcut.
                onPreviewKeyEvent = { event ->
                    val shortcut = windowShortcutOf(event)
                    shortcut?.let(model::shortcut)
                    shortcut != null
                },
            ) {
                // The size of the text that Settings › Appearance gives, inside the window (UiScaled).
                UiScaled {
                    DisposableEffect(window) {
                        model.activateWindow = {
                            window.isVisible = true
                            // toFront does not activate KaSH when another application is in front: a click on one of KaSH's own notifications,
                            // which do not activate it (ToastWindow), has to.
                            desktopIntegration.bringToFront(window)
                        }
                        // Launching KaSH again on Windows and Linux brings this one to the front (SingleInstance).
                        val activations = if (hostSystem != HostSystem.MACOS) SingleInstance.listen(supportDirectory) { model.activateWindow() } else null
                        onDispose {
                            model.activateWindow = {}
                            activations?.close()
                        }
                    }
                    // Skia's API for this window is known once it is shown, and changes when it falls back to another one.
                    DisposableEffect(window) {
                        desktopIntegration.mainWindowRenderApi(window.renderApi)
                        window.onRenderApiChanged { desktopIntegration.mainWindowRenderApi(window.renderApi) }
                        onDispose { }
                    }
                    LaunchedEffect(window, dockBadge) { desktopIntegration.showBadge(window, dockBadge) }
                    // On Linux, where the desktop puts the buttons of the windows, read again when the window is focused: a setting that changed.
                    val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
                    LaunchedEffect(focused) { if (focused && hostSystem == HostSystem.LINUX) withContext(Dispatchers.IO) { WindowButtons.refresh() } }
                    CompositionLocalProvider(LocalAwtWindow provides window) {
                        MainWindowContent(model, icons, systemDark, updates)
                    }
                    if (model.searchOpen) {
                        SearchWindow(
                            window, model.searchEntries, icons,
                            onOpen = { entry ->
                                model.dismissSearch()
                                model.openConversation(entry.service, entry.conversation)
                            },
                            onDismiss = model::dismissSearch,
                            priority = PriorityActions(
                                isPriority = { entry -> model.isPriority(entry.service.id, entry.conversation) },
                                onToggle = { entry -> model.togglePriority(entry.service.id, entry.conversation, entry.name) },
                            ),
                        )
                    }
                }
            }
            ToastWindow(notifier, icons)
            if (model.addServiceOpen) {
                // A window per service edited (or added): its draft is that service's. Edit on another service, or Add, while it is open, makes
                // the window again; the same window kept the first one's draft, and Save turned the second into the first one's plugin.
                key(model.editing) {
                    val editing = model.editing?.let(model::service)
                    AddServiceWindow(
                        editing = editing,
                        icons = icons,
                        onClose = { model.addServiceOpen = false; model.editing = null },
                        onDone = { service ->
                            if (editing == null) model.add(service) else model.replace(service)
                            model.addServiceOpen = false
                            model.editing = null
                        },
                    )
                }
            }
            if (model.aboutOpen) AboutWindow(engine.chromiumVersion, updates, onClose = { model.aboutOpen = false })
            if (model.settingsOpen) {
                SettingsWindow(model, notifier, icons, updates, onClose = { model.settingsOpen = false; model.cacheReset.clear() })
            }
            model.confirmation?.let { confirmation ->
                ConfirmDialog(
                    confirmation,
                    onConfirm = {
                        when (confirmation) {
                            is Confirmation.Delete -> model.delete(confirmation.service.id)
                            is Confirmation.Erase -> model.eraseData(confirmation.service.id)
                        }
                        model.confirmation = null
                    },
                    onDismiss = { model.confirmation = null },
                )
            }
            model.pluginUpdateFailure?.let { failure -> PluginUpdateFailureDialog(failure, onDismiss = { model.pluginUpdateFailure = null }) }
            if (installQuestion) InstallDialog(install.controls, onDismiss = { installQuestion = false })
            if (uninstallQuestion) UninstallDialog(install.controls, onDismiss = { uninstallQuestion = false })
        }
    }
}
