package app.kash.core

import java.nio.file.Path
import java.nio.file.Paths

/**
 * Where KaSH keeps what it writes: the services and the settings, the browser profile of each service, and their icons.
 *
 * @param support The directory of the application's files. It is created when something is written in it.
 */
public class KashDirectories(public val support: Path) {
    /** What is saved of the services and the settings. */
    public val stateFile: Path get() = support.resolve("state.json")

    /** Where the main window was, how big and in which mode: apart from [stateFile], since it changes whenever the window moves. */
    public val windowFile: Path get() = support.resolve("window.json")

    /** What the threads did when KaSH was stuck (Swing's thread that did not answer, a quit that did not end): to find out where. */
    public val hangs: Path get() = support.resolve("hangs")

    /** KaSH's log, a file per launch ([LogFiles]): what the application that Launch Services opens prints is lost otherwise. */
    public val logs: Path get() = support.resolve("logs")

    /**
     * The root of the browser profiles: Chromium's `root_cache_path`, which also holds what is not a profile's (the components it downloads,
     * the GPU caches), and the lock that keeps a second KaSH from using the same profiles.
     */
    public val profiles: Path get() = support.resolve("profiles")

    /** The images that the user chose as the icons of services ([ServiceIcon.Image]). */
    public val icons: Path get() = support.resolve("icons")

    /** The sites' icons, fetched once and kept ([ServiceIcon.Favicon]). */
    public val favicons: Path get() = support.resolve("favicons")

    /** The icons that the plugins' scripts gave their services ([PluginIcon]), one file per service, named by its id. */
    public val serviceIcons: Path get() = support.resolve("service-icons")

    /** The icon that the plugin's script of the service [id] gave ([serviceIcons]); null for an id that is not a file name. */
    public fun serviceIcon(id: ServiceId): Path? = if (FILE_NAME.matches(id.value)) serviceIcons.resolve(id.value) else null

    /** The plugins that the user installed, a folder each, named by its id ([plugin]). */
    public val plugins: Path get() = support.resolve("plugins")

    /** Which plugins the user installed, where from, and whether KaSH watches them ([InstalledPluginsFile]). */
    public val pluginsFile: Path get() = support.resolve("plugins.json")

    /** When KaSH saw the unread conversations whose service does not tell when they came ([UnreadTimesFile]). */
    public val unreadTimesFile: Path get() = support.resolve("unread-times.json")

    /** The contacts and topics that each service's plugin showed, which the search lists ([DirectoryFile]). */
    public val directoryFile: Path get() = support.resolve("contacts.json")

    /** The notifications whose conversation was listed as unread, for the next launch ([NotificationReadsFile]). */
    public val notificationReadsFile: Path get() = support.resolve("notification-reads.json")

    /** The disk image of a new version of KaSH while it is downloaded and checked, when KaSH last looked for one, and the log of the last install. */
    public val updates: Path get() = support.resolve("updates")

    /** The folder of the installed plugin [id] ([plugins]); null for an id that is not a plugin's (it would name another folder). */
    public fun plugin(id: String): Path? = if (PLUGIN_ID.matches(id)) plugins.resolve(id) else null

    /**
     * The profile [profile]: its cookies, cache, IndexedDB, local storage, service workers.
     *
     * It is a **direct child** of [profiles]. Chromium creates a profile only there: given `profiles/envs/<id>`, it logs "Cannot create profile at
     * path" and uses a profile that is not written to disk, while the request context still reports the path it was given.
     */
    public fun profile(profile: ProfileId): Path = profiles.resolve(profile.value)

    public companion object {
        // A service's id is a UUID: what is not a plain name would name another file than its own.
        private val FILE_NAME = Regex("[A-Za-z0-9][A-Za-z0-9-]*")

        // A plugin's id, as its manifest has it (PluginManifests).
        private val PLUGIN_ID = Regex("[a-z0-9]+(-[a-z0-9]+)*")

        /** The system property that changes the directory, for tests and for running a second copy of the application. */
        public const val PROPERTY: String = "kash.support"

        /**
         * `~/Library/Application Support/KaSH` on macOS, `%APPDATA%\KaSH` on Windows, `$XDG_DATA_HOME/KaSH` or `~/.local/share/KaSH` elsewhere,
         * unless [PROPERTY] says another one.
         */
        public fun default(): KashDirectories = KashDirectories(
            System.getProperty(PROPERTY)?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
                ?: defaultSupport(System.getProperty("os.name"), Paths.get(System.getProperty("user.home")), System::getenv),
        )

        /**
         * The support directory of a system named [osName], whose user's home is [home] and whose environment is [environment].
         *
         * On Windows, `%APPDATA%` (the user's roaming folder, where Electron's applications, Ferdium too, keep their Chromium profiles), not
         * `%LOCALAPPDATA%\KaSH`, which is where the installer puts the application: an installer of another version replaces that folder.
         */
        internal fun defaultSupport(osName: String, home: Path, environment: (String) -> String?): Path = when {
            osName.startsWith("Mac") -> home.resolve("Library").resolve("Application Support").resolve("KaSH")
            osName.startsWith("Windows") ->
                (environment("APPDATA")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) } ?: home.resolve("AppData").resolve("Roaming")).resolve("KaSH")
            else -> (environment("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) } ?: home.resolve(".local").resolve("share")).resolve("KaSH")
        }
    }
}
