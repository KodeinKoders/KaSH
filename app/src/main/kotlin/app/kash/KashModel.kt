package app.kash

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kash.browser.BrowserEngine
import app.kash.browser.BrowserProfile
import app.kash.browser.BrowserShortcut
import app.kash.browser.BrowserTab
import app.kash.browser.ColorScheme
import app.kash.core.Contact
import app.kash.core.Conversation
import app.kash.core.ConversationKind
import app.kash.core.Directory
import app.kash.core.DoNotDisturb
import app.kash.core.DirectoryFile
import app.kash.core.KashDirectories
import app.kash.core.NotificationReadsFile
import app.kash.core.KashState
import app.kash.core.PageLanguages
import app.kash.core.InstalledPlugin
import app.kash.core.Plugin
import app.kash.core.PluginIcon
import app.kash.core.Priorities
import app.kash.core.PriorityContact
import app.kash.core.PluginManifest
import app.kash.core.PluginPackage
import app.kash.core.PluginPackageException
import app.kash.core.PluginRegistry
import app.kash.core.PluginSource
import app.kash.core.PluginUpdates
import app.kash.core.ProfileId
import app.kash.core.Search
import app.kash.core.SearchEntry
import app.kash.core.SeenService
import app.kash.core.Selection
import app.kash.core.Service
import app.kash.core.ServiceId
import app.kash.core.ServiceOrder
import app.kash.core.ServiceUnread
import app.kash.core.Settings
import app.kash.core.StateFile
import app.kash.core.UnreadCount
import app.kash.core.UnreadTimes
import app.kash.core.UnreadTimesFile
import app.kash.core.Zoom
import app.kash.ui.stringsOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger(KashModel::class.java)

/**
 * How a plugin marks a conversation as read (`kash.onMarkRead`): as the service's own "Mark as read" does, or by opening it in its page and
 * going back to what was open before (Instagram, Google Messages: they have no other way), which KaSH says in its item.
 */
enum class MarkRead { DIRECT, BY_OPENING }

/** A service whose page is loaded: its profile, its tab, and what watches them. */
class LoadedService(val profile: BrowserProfile, val tab: BrowserTab, val jobs: List<Job>)

/** An update of the plugin named [name] that failed, and why. */
data class PluginUpdateFailure(val name: String, val message: String)

/** What the user asked to confirm before it is done. */
sealed interface Confirmation {
    val service: Service

    data class Delete(override val service: Service) : Confirmation
    data class Erase(override val service: Service) : Confirmation
}

/**
 * What the windows show: the services and the settings ([state], saved as they change), the page of each enabled service, and what is unread in
 * each.
 *
 * Used on Swing's thread only: the state is Compose's. What waits for Chromium (closing a profile, which writes its cookies) runs off it.
 */
class KashModel(
    initial: KashState,
    private val file: StateFile,
    private val directories: KashDirectories,
    private val engine: BrowserEngine,
    /** The plugins that KaSH has in its resources, which come first in the catalog. */
    private val builtInPlugins: List<Plugin>,
    /** The plugins that the user installs, updates and uninstalls (Settings › Plugins). */
    private val installer: PluginInstaller,
    /** The installed plugins that could be loaded at launch ([PluginInstaller.plugins]). */
    installedPlugins: List<Plugin>,
    /** The scripts that the pages of a service are given, with its plugin (null for a web application) in a language (`fr`, `en`). */
    private val scriptsFor: (Service, Plugin?, String) -> List<String>,
    /** KaSH's theme when it starts, which the pages see as the system's (see [colorScheme]). */
    initialColorScheme: ColorScheme,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /**
     * The plugins that services may be of (their names, their addresses and their scripts): the built-in ones, then those that the user installed.
     * They change when a plugin is installed, updated or uninstalled.
     */
    var plugins: PluginRegistry by mutableStateOf(PluginRegistry(builtInPlugins + installedPlugins))
        private set

    /** The plugins that the user installed, where they come from, and whether they are watched. */
    var installedPlugins: List<InstalledPlugin> by mutableStateOf(installer.installed)
        private set

    /** The new versions that the watched plugins' sources have, by plugin: what Settings › Plugins offers to install. */
    val pluginUpdates = mutableStateMapOf<String, PluginManifest>()

    /** The plugins whose new version is being installed from the rail or the title bar ([startPluginUpdate]). */
    var updatingPlugins: Set<String> by mutableStateOf(emptySet())
        private set

    /** Why the last update that [startPluginUpdate] started failed, until the user dismisses it. */
    var pluginUpdateFailure: PluginUpdateFailure? by mutableStateOf(null)

    // The errors of the watched sources that were logged: each one once.
    private val watchErrors = HashSet<String>()

    var state: KashState by mutableStateOf(
        initial.copy(
            // A plugin's service takes its name and its address from its plugin, which may have changed since it was saved.
            services = initial.services.map { plugins.refresh(it, languageOf(initial.settings)) },
            selection = if (initial.settings.openInboxOnLaunch) Selection.Inbox else initial.selection,
        ),
    )
        private set

    /** The language of the interface (`fr`, `en`): the one of the plugins' names, and the one their scripts are given. */
    val language: String get() = languageOf(settings)

    val services: List<Service> get() = state.services
    val settings: Settings get() = state.settings

    /**
     * KaSH's theme, which every page sees as the system's color scheme (`prefers-color-scheme`): a service whose own theme follows the system
     * (WhatsApp by default) has KaSH's.
     */
    var colorScheme: ColorScheme = initialColorScheme
        set(value) {
            if (field == value) return
            field = value
            loaded.values.forEach { it.tab.setColorScheme(value) }
        }

    /** The page of each enabled service: all are loaded at launch, so that they notify and count before they are shown. */
    val loaded = mutableStateMapOf<ServiceId, LoadedService>()

    /** The title of each service's page: what a custom application's count is read from. */
    private val titles = mutableStateMapOf<ServiceId, String>()

    /** The unread conversations of each plugin's service, as its script last sent them (`kash.unread.set`). */
    private val conversations = mutableStateMapOf<ServiceId, List<Conversation>>()

    // How the plugin of each service marks a conversation as read (`kash.onMarkRead`), as its page said.
    private val markReadable = mutableStateMapOf<ServiceId, MarkRead>()

    // The services whose plugin said that they are loading (`kash.setLoading`), each with the job that ends it after LOADING_TIMEOUT_MS.
    private val loadingJobs = mutableStateMapOf<ServiceId, Job>()

    /** The services whose plugin says that they are loading (`kash.setLoading`): a spinner over their tiles. */
    val loadingServices: Set<ServiceId> get() = loadingJobs.keys

    /** The unread total of each plugin's service whose script only tells that (`kash.unread.setCount`). */
    private val totals = mutableStateMapOf<ServiceId, Int>()

    // The services whose page said what it has unread since it was loaded: a plugin's by its first report, a web application's (its title) once
    // its first load ended.
    private val reported = mutableStateMapOf<ServiceId, Unit>()

    /**
     * The services whose page is loaded and said what it has unread since it was loaded ([unread] has their own, not a default): what a page that
     * is closed, still loading or not loaded (a disabled service) has is not known, and its notifications are not taken for read
     * ([NotificationReads.update]).
     */
    val reporting: Set<ServiceId> get() = reported.keys

    // When KaSH saw the unread conversations whose service does not tell their time (UnreadTimes), kept across launches; the services that no
    // longer exist are forgotten.
    private val unreadTimesFile = UnreadTimesFile(directories.unreadTimesFile)
    private val seen = unreadTimesFile.load().filterKeys { id -> initial.services.any { it.id == id } }.toMutableMap()

    // When each service's page was loaded, and when KaSH had last watched the service before: what UnreadTimes.update needs.
    private val pageLoads = HashMap<ServiceId, Pair<Long, Long?>>()
    private var unreadTimesSave: Job? = null

    // The contacts and topics that each plugin's service showed (Directory), which the search lists, kept across launches; the services that no
    // longer exist are forgotten. A disabled service keeps them.
    private val directoryFile = DirectoryFile(directories.directoryFile)

    /** The notifications whose conversation was listed as unread, for the next launch (the Notifier's). */
    val notificationReadsFile = NotificationReadsFile(directories.notificationReadsFile)
    private val directory = mutableStateMapOf<ServiceId, List<Contact>>().apply {
        putAll(directoryFile.load().filterKeys { id -> initial.services.any { it.id == id } })
    }
    private var directorySave: Job? = null

    // The writing of state.json that a change asked for, which the next change replaces (see saveStateLater); the generation of each state, so
    // that a write that is late (already on its way when a newer state was written) never replaces a newer one.
    private var stateSave: Job? = null
    private var stateGeneration = 0L
    private val stateWrite = Any()
    private var writtenGeneration = 0L

    /** What the search lists: the contacts and topics of the enabled plugins' services, with what is unread in them. */
    val searchEntries: List<SearchEntry> get() = Search.entries(services, directory, unread)

    /** The services whose cache was just reset, which Settings › Services says until the window is closed. */
    val cacheReset = mutableStateMapOf<ServiceId, Boolean>()

    var addServiceOpen by mutableStateOf(false)
    var editing: ServiceId? by mutableStateOf(null)
    var settingsOpen by mutableStateOf(false)

    /** Whether the search is open: from the field of the title bar, or ⌘⇧K. */
    var searchOpen by mutableStateOf(false)
        private set
    private var searchDismissedAt = 0L

    /**
     * Opens the search, or closes it when it is open. Not again at once after it closed: a click on the field closes the search first (it loses
     * the focus), then would open it again, as `MenuState` says of the menus.
     */
    fun toggleSearch() {
        if (quitting) return
        if (searchOpen) dismissSearch() else if (System.currentTimeMillis() - searchDismissedAt > SEARCH_REOPEN_DELAY_MS) searchOpen = true
    }

    /** Closes the search. */
    fun dismissSearch() {
        if (searchOpen) searchDismissedAt = System.currentTimeMillis()
        searchOpen = false
    }

    /**
     * Whether KaSH quits: the main window shows that it does in place of the Unread tab or a service's page, and nothing leaves that page (a
     * tile of the rail, a shortcut, a notification), until KaSH is gone.
     */
    var quitting by mutableStateOf(false)
        private set

    /** KaSH starts to quit: see [quitting]. */
    fun startQuitting() {
        quitting = true
        dismissSearch()
    }

    /** Whether the About window is open: from the About item of the application menu, or Settings' button. */
    var aboutOpen by mutableStateOf(false)

    /** The page that Settings shows when it opens, or goes to while it is open (a notification of a plugin's update); null once it did. */
    var settingsPage: SettingsPage? by mutableStateOf(null)
    var confirmation: Confirmation? by mutableStateOf(null)

    /** Brings the main window to the front: set by the window. */
    var activateWindow: () -> Unit = {}

    /** Called with each notification that a page shows (`notification-shim.js`): set by the [Notifier]. */
    var onPageNotification: (Service, JsonObject) -> Unit = { _, _ -> }

    /** Called with the new version of a watched plugin, once per version: set by the [Notifier]. */
    var onPluginUpdate: (PluginManifest) -> Unit = {}

    /** Called with the id of a plugin that was installed, updated or uninstalled: set by [ServiceIcons], which forgets its icon. */
    var onPluginChanged: (String) -> Unit = {}

    /** Called with the icon that a plugin's script gives its service (`kash.setIcon`), and with [PluginIcon.None] when it is deleted or erased. */
    var onIcon: (ServiceId, PluginIcon) -> Unit = { _, _ -> }

    // The zoom given to each loaded page, in percent: given again when it changes (⌘+, ⌘−, the service's menu, the default of Settings).
    // Before `init`, which loads the pages: declared after it, it was still null there.
    private val zooms = HashMap<ServiceId, Int>()

    init {
        // Before the pages load: a site that follows the browser's language shows itself in KaSH's.
        engine.setPageLanguages(PageLanguages.acceptLanguages(language))
        services.filter { it.enabled }.forEach(::load)
        watchPlugins()
        // Each minute, at its start: the ranges of Do Not Disturb begin and end on a minute.
        scope.launch {
            while (true) {
                delay(60_000L - System.currentTimeMillis() % 60_000L)
                now = LocalDateTime.now()
            }
        }
    }

    fun service(id: ServiceId): Service? = services.firstOrNull { it.id == id }

    /** What is unread in each service: a plugin's service's conversations or total, as its script sends them, a web application's total in its title. */
    val unread: Map<ServiceId, ServiceUnread>
        get() = services.associate { service ->
            service.id to if (service.plugin == null) {
                ServiceUnread(total = titles[service.id]?.let(UnreadCount::fromTitle))
            } else {
                ServiceUnread(total = totals[service.id], conversations = conversations[service.id].orEmpty())
            }
        }

    // How many times the page of each service was opened again after Chromium refused to create it (see load).
    private val creationRetries = HashMap<ServiceId, Int>()

    private fun load(service: Service) {
        if (service.id in loaded) return
        val profile = engine.profile(directories.profile(service.profile))
        val plugin = plugins[service.plugin]
        val tab = profile.openTab(service.url, scriptsFor(service, plugin, language), plugin?.manifest?.openInKash.orEmpty())
        tab.setColorScheme(colorScheme)
        Zoom.of(service, settings).let { zoom ->
            zooms[service.id] = zoom
            tab.setZoomLevel(Zoom.chromiumLevel(zoom))
        }
        val jobs = listOfNotNull(
            scope.launch { tab.title.collect { titles[service.id] = it } },
            // A message that cannot be read is left out, and the next ones are read: an exception ended this collector, and the service said
            // nothing more until KaSH was restarted.
            scope.launch {
                tab.messages.collect { message ->
                    try {
                        received(service.id, message)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Never what it says: the user's messages.
                        logger.warn("A message of {} was left out: {}", service.title, e.javaClass.simpleName)
                    }
                }
            },
            // A new document is not loading until its plugin says so: the one before said nothing more once it was gone, and a page that the
            // plugin does not run in (a sign-in page) never would.
            scope.launch { tab.navigations.collect { endLoading(service.id) } },
            // A page that Chromium refused to create (its profile not made in time: seen once on Windows, at a launch 30 s after the KaSH before
            // quit, for the first service of eight) stayed gray until the service was reloaded: its profile is closed and opened again, a few
            // times at most.
            scope.launch {
                tab.failed.first { it }
                val attempt = (creationRetries[service.id] ?: 0) + 1
                if (attempt > CREATION_RETRIES) return@launch logger.error("The page of {} could not be created", service.title)
                creationRetries[service.id] = attempt
                logger.warn("The page of {} could not be created: its profile is opened again ({}/{})", service.title, attempt, CREATION_RETRIES)
                delay(CREATION_RETRY_DELAY_MS)
                unload(service.id) { service(service.id)?.takeIf { it.enabled }?.let(::load) }
            },
            // A web application tells its count by its title, which is its page's once its first load ended.
            if (service.plugin == null) scope.launch {
                tab.loading.first { it }
                tab.loading.first { !it }
                reported[service.id] = Unit
            } else null,
        )
        loaded[service.id] = LoadedService(profile, tab, jobs)
        pageLoads[service.id] = System.currentTimeMillis() to seen[service.id]?.until
    }

    /** A message of a page: a notification, or its unread conversations. */
    private fun received(id: ServiceId, message: String) {
        val service = service(id) ?: return
        val json = try {
            Json.parseToJsonElement(message).jsonObject
        } catch (e: Exception) {
            logger.warn("A message of {} is not JSON", service.title)
            return
        }
        when (json["type"]?.primitive()?.contentOrNull) {
            "notification", "notification-close", "notification-click-missed" -> onPageNotification(service, json)
            "icon" -> {
                // Only a plugin's script has the API: a web application's page has nothing to say about its tile.
                if (service.plugin == null) return
                val source = json["source"]?.primitive()?.contentOrNull
                val icon = PluginIcon.parse(source) ?: return logger.warn("The icon that the plugin of {} gave is not one", service.title)
                logger.debug("Icon of {}: {}", service.title, when (icon) { is PluginIcon.Remote -> icon.uri.host; is PluginIcon.Inline -> "inline"; PluginIcon.None -> "none" })
                onIcon(id, icon)
            }
            "capabilities" -> {
                if (service.plugin == null) return
                if (json["markRead"]?.primitive()?.booleanOrNull == true) {
                    markReadable[id] = if (json["byOpening"]?.primitive()?.booleanOrNull == true) MarkRead.BY_OPENING else MarkRead.DIRECT
                }
            }
            "loading" -> {
                if (service.plugin == null) return
                val loading = json["loading"]?.primitive()?.booleanOrNull ?: return logger.warn("The loading state of {} cannot be read", service.title)
                if (!loading) return endLoading(id)
                if (id in loadingJobs) return
                logger.debug("{} is loading", service.title)
                loadingJobs[id] = scope.launch {
                    delay(LOADING_TIMEOUT_MS)
                    logger.warn("{} was still loading after {} s: its spinner is taken away", service.title, LOADING_TIMEOUT_MS / 1000)
                    loadingJobs.remove(id)
                }
            }
            "contacts" -> {
                if (service.plugin == null) return
                val received = contactsOf(json) ?: return logger.warn("The contacts of {} cannot be read", service.title)
                val complete = json["complete"]?.primitive()?.booleanOrNull ?: false
                val merged = Directory.merge(directory[id].orEmpty(), received, complete)
                // Only counts in the log: the names are the user's contacts.
                logger.debug("Contacts of {}: {} shown{}, {} known", service.title, received.size, if (complete) " (all)" else "", merged.size)
                if (merged != directory[id]) {
                    directory[id] = merged
                    saveDirectoryLater()
                }
            }
            "unreadCount" -> {
                // Only a plugin's script has the API: a web application tells its total by its title.
                if (service.plugin == null) return
                val count = json["count"]?.primitive()?.intOrNull?.takeIf { it >= 0 } ?: return logger.warn("The unread total of {} cannot be read", service.title)
                conversations.remove(id)
                totals[id] = count
                reported[id] = Unit
            }
            "unread" -> {
                if (service.plugin == null) return
                val read = conversationsOf(json) ?: return logger.warn("The unread conversations of {} cannot be read", service.title)
                conversations[id] = withSeenTimes(id, read)
                // Only counts in the log: the names are the user's contacts.
                logger.debug("Unread of {}: {} conversations, {} messages, {} topics", service.title, read.count { !it.topic }, read.sumOf { it.count }, read.count { it.topic })
                totals.remove(id)
                reported[id] = Unit
            }
        }
    }

    // The service [id] is not loading any more: its spinner goes.
    private fun endLoading(id: ServiceId) {
        val job = loadingJobs.remove(id) ?: return
        job.cancel()
        logger.debug("{} is not loading any more", service(id)?.title)
    }

    // The conversations [read] of the service [id] with the time when KaSH saw those whose service does not tell it (UnreadTimes), which is saved.
    private fun withSeenTimes(id: ServiceId, read: List<Conversation>): List<Conversation> {
        val (loadedAt, watchedUntil) = pageLoads[id] ?: return read
        val updated = UnreadTimes.update(seen[id] ?: SeenService(), read, System.currentTimeMillis(), loadedAt, watchedUntil)
        seen[id] = updated
        saveUnreadTimesLater()
        return UnreadTimes.withTimes(read, updated)
    }

    // Writes the unread conversations' times a few seconds after they last changed, off Swing's thread; save() writes them at once.
    private fun saveUnreadTimesLater() {
        unreadTimesSave?.cancel()
        val snapshot = seen.toMap()
        unreadTimesSave = scope.launch {
            delay(UNREAD_TIMES_SAVE_MS)
            withContext(Dispatchers.IO) { saveUnreadTimes(snapshot) }
        }
    }

    // Writes the contacts a few seconds after they last changed, off Swing's thread; save() writes them at once.
    private fun saveDirectoryLater() {
        directorySave?.cancel()
        val snapshot = directory.toMap()
        directorySave = scope.launch {
            delay(UNREAD_TIMES_SAVE_MS)
            withContext(Dispatchers.IO) { saveDirectory(snapshot) }
        }
    }

    private fun saveDirectory(services: Map<ServiceId, List<Contact>>) {
        try {
            directoryFile.save(services)
        } catch (e: Exception) {
            logger.error("Cannot save the contacts", e)
        }
    }

    private fun saveUnreadTimes(services: Map<ServiceId, SeenService>) {
        try {
            unreadTimesFile.save(services)
        } catch (e: Exception) {
            logger.error("Cannot save the unread conversations' times", e)
        }
    }

    // KaSH stops watching the service [id] now (its page is closed, KaSH quits): what comes after came while it did not.
    private fun stopWatching(id: ServiceId) {
        seen[id]?.let { seen[id] = it.copy(until = System.currentTimeMillis()) }
        pageLoads.remove(id)
    }

    /** Closes the page of [id], off Swing's thread (its profile writes its cookies first), then runs [then] on Swing's thread. */
    private fun unload(id: ServiceId, then: () -> Unit = {}) {
        if (id in loaded) {
            stopWatching(id)
            saveUnreadTimesLater()
        }
        val loadedService = loaded.remove(id)
        zooms.remove(id)
        titles.remove(id)
        conversations.remove(id)
        totals.remove(id)
        reported.remove(id)
        markReadable.remove(id)
        endLoading(id)
        if (loadedService == null) {
            then()
            return
        }
        loadedService.jobs.forEach { it.cancel() }
        scope.launch {
            withContext(Dispatchers.IO) { loadedService.profile.close() }
            then()
        }
    }

    private fun update(change: (KashState) -> KashState) {
        state = change(state)
        saveStateLater()
        applyZooms()
    }

    /**
     * Writes the state 500 ms after it last changed, off Swing's thread: each change (a service selected, a zoom step, a reorder) wrote state.json,
     * unread-times.json and contacts.json (WhatsApp's whole list) on Swing's thread. [save] writes everything at once, at quit.
     */
    private fun saveStateLater() {
        stateSave?.cancel()
        val snapshot = state
        val generation = ++stateGeneration
        stateSave = scope.launch {
            delay(STATE_SAVE_MS)
            withContext(Dispatchers.IO) { writeState(snapshot, generation) }
        }
    }

    // Writes [snapshot], of [generation], unless a newer one was written already.
    private fun writeState(snapshot: KashState, generation: Long) = synchronized(stateWrite) {
        if (generation < writtenGeneration) return@synchronized
        try {
            file.save(snapshot)
            writtenGeneration = generation
        } catch (e: Exception) {
            logger.error("Cannot save the state", e)
        }
    }


    private fun applyZooms() {
        for ((id, loadedService) in loaded) {
            val service = service(id) ?: continue
            val zoom = Zoom.of(service, settings)
            if (zooms[id] == zoom) continue
            zooms[id] = zoom
            loadedService.tab.setZoomLevel(Zoom.chromiumLevel(zoom))
        }
    }

    /** The zoom of [id]'s page, in percent: its own, else the default of Settings. */
    fun zoomOf(id: ServiceId): Int = service(id)?.let { Zoom.of(it, settings) } ?: Zoom.DEFAULT

    /** Zooms [id]'s page one step up (Chrome's steps), which it keeps across launches. */
    fun zoomIn(id: ServiceId) = setZoom(id, Zoom.zoomIn(zoomOf(id)))

    /** Zooms [id]'s page one step down. */
    fun zoomOut(id: ServiceId) = setZoom(id, Zoom.zoomOut(zoomOf(id)))

    /** Gives [id]'s page the default zoom of Settings again. */
    fun resetZoom(id: ServiceId) = setZoom(id, null)

    private fun setZoom(id: ServiceId, zoom: Int?) =
        update { state -> state.copy(services = state.services.map { if (it.id == id) it.copy(zoom = zoom) else it }) }

    /** Writes the state to its file, and when KaSH saw the unread conversations (until now: KaSH is quitting, or may be). */
    fun save() {
        stateSave?.cancel()
        writeState(state, stateGeneration)
        unreadTimesSave?.cancel()
        val now = System.currentTimeMillis()
        saveUnreadTimes(seen.mapValues { (id, service) -> if (id in loaded) service.copy(until = now) else service })
        directorySave?.cancel()
        saveDirectory(directory.toMap())
    }

    fun select(selection: Selection) {
        // The page that says that KaSH quits stays until KaSH is gone.
        if (quitting) return
        update { it.copy(selection = selection) }
    }

    /** The contacts that the user marked as priority ([PriorityContact]), kept in the state. */
    val priorities: List<PriorityContact> get() = state.priorities

    /** Whether the conversation [conversation] of [service] is a priority contact's. */
    fun isPriority(service: ServiceId, conversation: String?): Boolean = Priorities.contains(state.priorities, service, conversation)

    /** Marks the conversation [conversation] of [service], named [name], as a priority contact's, or not any more when it was. */
    fun togglePriority(service: ServiceId, conversation: String, name: String) =
        update { it.copy(priorities = Priorities.toggle(it.priorities, service, conversation, name)) }

    // A key pressed in a page brings its shortcut from the window and from the page: done once.
    private val shortcutTwins = ShortcutTwins()

    /**
     * Does what KaSH's [shortcut], from [source], does: the search, the Unread tab, a service of the rail (an enabled one, in its order; none past
     * the last), the zoom and Chrome's of the page shown.
     */
    fun shortcut(shortcut: BrowserShortcut, source: ShortcutSource = ShortcutSource.WINDOW) {
        if (quitting || !shortcutTwins.admit(shortcut, source)) return
        when (shortcut) {
            BrowserShortcut.Search -> toggleSearch()
            BrowserShortcut.Inbox -> select(Selection.Inbox)
            is BrowserShortcut.Service -> services.filter { it.enabled }.getOrNull(shortcut.index)?.let { select(Selection.OfService(it.id)) }
            // The service shown: nothing on the Unread tab.
            BrowserShortcut.ZoomIn -> (state.selection as? Selection.OfService)?.let { zoomIn(it.id) }
            BrowserShortcut.ZoomOut -> (state.selection as? Selection.OfService)?.let { zoomOut(it.id) }
            BrowserShortcut.Reload -> shownTab()?.reload()
            BrowserShortcut.Back -> shownTab()?.back()
            BrowserShortcut.Forward -> shownTab()?.forward()
            BrowserShortcut.DevTools -> shownTab()?.openDevTools()
        }
    }

    // The page of the service shown, when it is loaded: null on the Unread tab.
    private fun shownTab(): BrowserTab? = (state.selection as? Selection.OfService)?.let { loaded[it.id]?.tab }

    fun updateSettings(change: (Settings) -> Settings) = update { state ->
        val settings = change(state.settings)
        // The names of the plugins' services are in the language of the interface.
        if (languageOf(settings) == languageOf(state.settings)) state.copy(settings = settings)
        // So are the pages, from their next load.
        else state.copy(settings = settings, services = state.services.map { plugins.refresh(it, languageOf(settings)) })
            .also { engine.setPageLanguages(PageLanguages.acceptLanguages(languageOf(settings))) }
    }

    /** Adds [service] (its name and address taken from its plugin), loads it and selects it. */
    fun add(added: Service) {
        val service = plugins.refresh(added, language)
        update { it.copy(services = it.services + service, selection = Selection.OfService(service.id)) }
        if (service.enabled) load(service)
    }

    /**
     * Replaces the service of the same id by [service] (its name and address taken from its plugin): its page is opened again when its address or
     * its options changed (its script is given them), and closed or opened when it was disabled or enabled.
     */
    fun replace(replaced: Service) {
        val service = plugins.refresh(replaced, language)
        val previous = service(service.id) ?: return
        update { state -> state.copy(services = state.services.map { if (it.id == service.id) service else it }) }
        when {
            !service.enabled -> {
                unload(service.id)
                if (state.selection == Selection.OfService(service.id)) select(Selection.Inbox)
            }
            !previous.enabled || previous.url != service.url || previous.options != service.options -> unload(service.id) { service(service.id)?.takeIf { it.enabled }?.let(::load) }
        }
    }

    /**
     * What Settings › Services changed, applied to the services as they are now: their [order] when a row was moved there (the services that it
     * does not name, added meanwhile, after them), and whether each one of [enabled] is. Only the order and the flags: the services' objects are
     * the model's, which may have changed since Settings read them (a name refreshed in another language, an edit).
     */
    fun applyServices(order: List<ServiceId>?, enabled: Map<ServiceId, Boolean>) {
        val before = services
        update { state ->
            val ordered = order?.let { ids -> ids.mapNotNull { id -> state.services.firstOrNull { it.id == id } } + state.services.filter { it.id !in ids } }
                ?: state.services
            state.copy(services = ordered.map { service -> enabled[service.id]?.let { service.copy(enabled = it) } ?: service })
        }
        for (service in services) {
            val previous = before.firstOrNull { it.id == service.id } ?: continue
            if (previous.enabled != service.enabled) replaceLoaded(previous, service)
        }
    }

    private fun replaceLoaded(previous: Service, service: Service) {
        if (previous.enabled && !service.enabled) {
            unload(service.id)
            if (state.selection == Selection.OfService(service.id)) select(Selection.Inbox)
        } else if (!previous.enabled && service.enabled) {
            load(service)
        }
    }

    /** Moves [id] past [neighbor] in the services' order (a tile dragged in the rail): see [ServiceOrder.moveNextTo]. */
    fun moveNextTo(id: ServiceId, neighbor: ServiceId) = update { state ->
        val byId = state.services.associateBy { it.id }
        state.copy(services = ServiceOrder.moveNextTo(state.services.map { it.id }, id, neighbor).map(byId::getValue))
    }

    fun toggleMute(id: ServiceId) {
        val service = service(id) ?: return
        update { state -> state.copy(services = state.services.map { if (it.id == id) service.copy(muted = !service.muted) else it }) }
    }

    /**
     * The time, again at each minute: what Do Not Disturb's ranges are read at ([doNotDisturb]), so that the bell, the title bar and the
     * notifications follow them without the user doing anything.
     */
    var now: LocalDateTime by mutableStateOf(LocalDateTime.now())
        private set

    /** Whether Do Not Disturb is on now: the rail's switch, or a range of the settings that the bell did not resume ([DoNotDisturb.isOn]). */
    val doNotDisturb: Boolean get() = DoNotDisturb.isOn(settings, now)

    /** When the range that makes Do Not Disturb on now ends; null for the switch, or when it is off. */
    val doNotDisturbUntil: LocalDateTime? get() = DoNotDisturb.until(settings, now)

    /** The rail's bell: the switch, or, during a range, resumes it until it ends ([DoNotDisturb.toggle]). */
    fun toggleDoNotDisturb() = updateSettings { DoNotDisturb.toggle(it, LocalDateTime.now()) }

    /** Empties the HTTP cache of [id]: it stays logged in. */
    fun resetCache(id: ServiceId) {
        val loadedService = loaded[id]
        if (loadedService == null) {
            cacheReset[id] = true
            return
        }
        loadedService.profile.clearHttpCache { scope.launch { cacheReset[id] = true } }
    }

    /**
     * Erases every data of the service: its page is closed, it is given a new, empty profile, and the old one is deleted at the next launch (Chromium
     * may still hold its files until then).
     */
    fun eraseData(id: ServiceId) {
        val service = service(id) ?: return
        val renewed = service.copy(profile = ProfileId.random())
        update { state ->
            state.copy(
                services = state.services.map { if (it.id == id) renewed else it },
                deletedProfiles = state.deletedProfiles + service.profile,
            )
        }
        onIcon(id, PluginIcon.None)
        unload(id) { service(id)?.takeIf { it.enabled }?.let(::load) }
        // Its conversations and contacts are the ones of an account that is not logged in any more.
        seen.remove(id)
        saveUnreadTimesLater()
        directory.remove(id)
        saveDirectoryLater()
    }

    /** Deletes the service: its page is closed now, its profile deleted at the next launch. */
    fun delete(id: ServiceId) {
        val service = service(id) ?: return
        // Its Edit window goes with it: it would become Add with the deleted service's draft, and Save would bring it back.
        if (editing == id) {
            addServiceOpen = false
            editing = null
        }
        unload(id)
        seen.remove(id)
        saveUnreadTimesLater()
        directory.remove(id)
        saveDirectoryLater()
        onIcon(id, PluginIcon.None)
        update { state ->
            state.copy(
                services = state.services.filter { it.id != id },
                priorities = state.priorities.filter { it.service != id },
                selection = if (state.selection == Selection.OfService(id)) Selection.Inbox else state.selection,
                deletedProfiles = state.deletedProfiles + service.profile,
            )
        }
    }

    /** Selects [service] and brings the window to the front: what clicking a notification or a row of the Unread tab does. */
    fun show(service: Service) {
        select(Selection.OfService(service.id))
        activateWindow()
    }

    /**
     * The Unread tab's Refresh: every plugin's page reads itself at once, and sends what it reads even when it did not change. A web application
     * has nothing to read again: its title is followed as it changes.
     */
    fun refresh() {
        for ((id, loadedService) in loaded) {
            if (service(id)?.plugin == null) continue
            loadedService.tab.execute("window.__kashRefresh && window.__kashRefresh()")
        }
    }

    /** Shows [service], and opens [conversation] in its page when there is one (a row of the Unread tab). */
    fun openConversation(service: Service, conversation: String?) {
        show(service)
        if (conversation == null) return
        val quoted = Json.encodeToString(kotlinx.serialization.json.JsonPrimitive(conversation))
        loaded[service.id]?.tab?.execute("window.__kashOpenConversation && window.__kashOpenConversation($quoted)")
    }

    /** How the conversations of [service] are marked as read from KaSH, as its plugin said in the page that is loaded; null: they are not. */
    fun markReadOf(service: ServiceId): MarkRead? = markReadable[service]

    /**
     * Marks the conversation [conversation] of [service] as read, through its plugin (`kash.onMarkRead`), without showing the service: it leaves
     * the Unread tab at once, and the plugin's next report says whether it was.
     */
    fun markRead(service: ServiceId, conversation: String) {
        if (markReadOf(service) == null) return
        val tab = loaded[service]?.tab ?: return
        val quoted = Json.encodeToString(kotlinx.serialization.json.JsonPrimitive(conversation))
        tab.execute("window.__kashMarkRead && window.__kashMarkRead($quoted)")
        conversations[service]?.let { list -> conversations[service] = list.filter { it.id != conversation } }
        logger.debug("Marked as read: a conversation of {}", service(service)?.title)
    }

    /** Opens Settings on [page]. */
    fun openSettings(page: SettingsPage) {
        settingsPage = page
        settingsOpen = true
        activateWindow()
    }

    /** The plugin at [source], read whole off Swing's thread: what the confirmation of its installation shows. */
    suspend fun readPlugin(source: PluginSource): PluginPackage = withContext(Dispatchers.IO) { installer.read(source) }

    /** Installs [plugin] from [source] (or updates it: the same id): the pages of its services are loaded again, with its new script. */
    suspend fun installPlugin(plugin: PluginPackage, source: PluginSource, watch: Boolean) {
        withContext(Dispatchers.IO) { installer.install(plugin, source, watch) }
        pluginUpdates.remove(plugin.id)
        pluginsChanged(plugin.id)
    }

    /** Installs the plugin [id] again from its source: its new version. */
    suspend fun updatePlugin(id: String) {
        val entry = installedPlugins.firstOrNull { it.id == id } ?: return
        val plugin = withContext(Dispatchers.IO) { installer.read(entry.source) }
        if (plugin.id != id) throw PluginPackageException("Its source now has the plugin '${plugin.id}'")
        installPlugin(plugin, entry.source, entry.watch)
    }

    /**
     * Installs the new version of the plugin [id] (see [pluginUpdates]) without waiting for it: what the rail and the title bar do. Its failure is
     * [pluginUpdateFailure], and its new version stays offered.
     */
    fun startPluginUpdate(id: String) {
        if (id in updatingPlugins || id !in pluginUpdates) return
        val name = plugins[id]?.manifest?.name?.of(language) ?: id
        updatingPlugins = updatingPlugins + id
        scope.launch {
            try {
                updatePlugin(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Its kind only: its message says the source's path or address, which may say who the user is. The dialog says it.
                if (e !is PluginPackageException) logger.warn("The plugin {} could not be updated: {}", id, e.javaClass.simpleName)
                pluginUpdateFailure = PluginUpdateFailure(name, e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
            } finally {
                updatingPlugins = updatingPlugins - id
            }
        }
    }

    /** Uninstalls the plugin [id]: its services stay, without its script (a service whose plugin KaSH does not have). */
    suspend fun uninstallPlugin(id: String) {
        withContext(Dispatchers.IO) { installer.uninstall(id) }
        pluginUpdates.remove(id)
        pluginsChanged(id)
    }

    /** Whether KaSH watches the plugin [id]'s source for a new version. */
    fun setPluginWatch(id: String, watch: Boolean) {
        scope.launch {
            withContext(Dispatchers.IO) { installer.setWatch(id, watch) }
            installedPlugins = installer.installed
            if (!watch) pluginUpdates.remove(id)
        }
    }

    // The plugin [id] changed: the plugins are read again, its services take their names and addresses from it, and their pages are loaded
    // again, with its script (or none).
    private suspend fun pluginsChanged(id: String) {
        val installed = withContext(Dispatchers.IO) { installer.plugins() }
        installedPlugins = installer.installed
        plugins = PluginRegistry(builtInPlugins + installed)
        onPluginChanged(id)
        update { state -> state.copy(services = state.services.map { plugins.refresh(it, language) }) }
        services.filter { it.plugin == id && it.enabled }.forEach { service ->
            unload(service.id) { service(service.id)?.takeIf { it.enabled }?.let(::load) }
        }
    }

    // The watched plugins' sources: a folder every 10 s, an address every hour (and at launch). A new version is offered once.
    private fun watchPlugins() {
        scope.launch {
            while (true) {
                delay(FOLDER_WATCH_MS)
                checkPluginUpdates { it is PluginSource.Folder }
            }
        }
        scope.launch {
            while (true) {
                checkPluginUpdates { it is PluginSource.Url }
                delay(ADDRESS_WATCH_MS)
            }
        }
    }

    private suspend fun checkPluginUpdates(of: (PluginSource) -> Boolean) {
        for (entry in installedPlugins.filter { it.watch && of(it.source) }) {
            val manifest = try {
                withContext(Dispatchers.IO) { installer.readManifest(entry.source) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A folder being written, an address that does not answer: the next check may read it.
                // Once per error (its message is the key, in memory only); its kind in the log, not its message, which says the source's path or address.
                if (watchErrors.add("${entry.id}|${e.message}")) logger.warn("The source of the plugin {} cannot be read: {}", entry.id, e.javaClass.simpleName)
                continue
            }
            // Read again: it may have been uninstalled, updated or no longer watched meanwhile.
            val current = installedPlugins.firstOrNull { it.id == entry.id && it.watch } ?: continue
            if (PluginUpdates.isNewer(current, manifest) && pluginUpdates[entry.id]?.versionCode != manifest.versionCode) {
                pluginUpdates[entry.id] = manifest
                logger.info("Plugin {}: version {} ({}) available", entry.id, manifest.version, manifest.versionCode)
                onPluginUpdate(manifest)
            }
        }
    }

    fun close() {
        scope.cancel()
    }

    private companion object {
        const val FOLDER_WATCH_MS = 10_000L
        const val ADDRESS_WATCH_MS = 60 * 60 * 1000L
        const val UNREAD_TIMES_SAVE_MS = 5_000L

        // How long a service's spinner stays at most: a plugin that never says that its service loaded leaves no spinner for good.
        const val LOADING_TIMEOUT_MS = 2 * 60 * 1000L

        /** How many times a page that Chromium refused to create is opened again, and how long after (see load). */
        const val CREATION_RETRIES = 3
        const val CREATION_RETRY_DELAY_MS = 2_000L
        const val STATE_SAVE_MS = 500L

        // How long after the search closed it does not open again (see toggleSearch).
        const val SEARCH_REOPEN_DELAY_MS = 300L
    }
}

/** The language of the interface that [settings] give (`fr`, `en`). */
private fun languageOf(settings: Settings): String = stringsOf(settings.language).code
