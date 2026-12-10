package app.kash.ui

import app.kash.platform.HostSystem
import app.kash.platform.NotificationAlertStyle
import app.kash.platform.hostSystem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import app.kash.core.Language
import app.kash.core.TimeLabel
import java.util.Locale

/** Whether the texts that name the system are Windows' (its settings, its taskbar), Linux's (its desktop), or macOS's. */
private val onWindows = hostSystem == HostSystem.WINDOWS
private val onLinux = hostSystem == HostSystem.LINUX

/** Whether the shortcuts are a PC's (Ctrl), on Windows and Linux, or a Mac's (⌘). */
private val onPc = hostSystem != HostSystem.MACOS

/** Every text of the interface, in one language. */
@Suppress("PropertyName")
interface Strings {
    /** The code of the language (`fr`, `en`): the one that plugins' texts are taken in, and that their scripts are given. */
    val code: String
    // Main window
    val alreadyRunning: String

    /** How the Unread tab says when a conversation's last message came. */
    val timeLabel: TimeLabel

    /** What a time of the Unread tab is when KaSH saw the conversation, which came while it was not watching the service, [after] then (null: never). */
    fun cameWhileClosed(after: String?): String
    val inbox: String
    fun inboxSummary(messages: Int, conversations: Int): String
    fun topicsSummary(topics: Int): String
    val messagesSection: String
    val topicsSection: String
    val noUnreadMessages: String
    val noUnreadTopics: String
    val refresh: String
    val filterPlaceholder: String
    val filterLabel: String
    val byDate: String
    val byCount: String
    val byService: String
    fun open(name: String): String
    fun noResults(query: String): String

    // The zoom of the pages and the size of the text
    val zoomIn: String
    val zoomOut: String
    fun zoomReset(percent: String): String
    val textSize: String
    val textSizeHint: String
    val defaultZoom: String
    val defaultZoomHint: String

    // Do Not Disturb's hours
    val quietHours: String
    val quietHoursHint: String
    val serviceQuietHoursHint: String
    val quietFrom: String
    val quietTo: String
    val addQuietRange: String
    val removeQuietRange: String
    val quietRangeHelp: String
    val dayLetters: List<String>
    val dayNames: List<String>

    // Priority contacts
    val prioritySection: String
    val markPriority: String
    val unmarkPriority: String
    val priorityContacts: String
    val priorityContactsHint: String
    val noPriorityContacts: String
    fun removePriority(name: String): String

    // Marking a conversation as read
    val markRead: String
    val markReadByOpening: String
    val openConversation: String

    // The search
    val searchField: String
    val searchPlaceholder: String
    val searchLabel: String
    val searchContacts: String
    val searchTopics: String
    fun searchNoMatch(query: String): String
    val searchNothingYet: String
    val searchNavigate: String
    val searchOpen: String
    val searchClose: String
    val searchPriority: String
    val emptyTitle: String
    val emptyHint: String
    fun unread(count: Int): String
    fun inboxTileLabel(count: Int): String
    /** What a tile of the rail says to a screen reader: its service, its unread count, and whether its plugin says that it loads. */
    fun serviceTileLabel(title: String, count: Int, loading: Boolean = false): String
    val unreadMessages: String
    val directConversation: String
    val groupConversation: String
    val channelConversation: String
    val unnamedGroup: String
    val unnamedConversation: String
    val doNotDisturb: String
    fun doNotDisturbUntil(time: String): String
    val theme: String
    val light: String
    val dark: String
    val system: String
    fun themeButton(mode: String): String
    val addService: String
    val settings: String
    val back: String
    val forward: String
    val reload: String
    val muteService: String
    val unmuteService: String
    val muteNotifications: String
    val unmuteNotifications: String
    val disableService: String
    val moreOptions: String
    val devTools: String
    val edit: String
    val resetCache: String
    val eraseData: String
    val delete: String
    val cacheReset: String
    val services: String

    // Confirmations
    fun deleteTitle(title: String): String
    val deleteBody: String
    fun eraseTitle(title: String): String
    val eraseBody: String
    val erase: String
    val cancel: String

    // Add a service
    val editService: String
    val service: String
    val custom: String
    val customApplication: String
    val name: String
    val namePlaceholder: String
    val url: String
    val urlPlaceholder: String
    val urlInvalid: String
    val optionRequired: String
    val optionTooLong: String
    val optionInvalid: String
    val nameRequired: String
    val labelOptional: String
    val labelPlaceholder: String
    val labelHint: String
    val showBadge: String
    val customBadgeHint: String
    fun configOf(name: String): String
    val includeInInbox: String
    val desktopNotifications: String
    val tabIcon: String
    fun iconOf(name: String): String
    val iconFavicon: String
    val iconImage: String
    val chooseFile: String
    val iconSquare: String
    val color: String
    val hexColor: String
    val hexError: String
    val squareText: String
    val preview: String
    val add: String
    val save: String

    // Settings
    val search: String
    val searchSetting: String
    val general: String
    val appearance: String
    val notifications: String
    val inboxTab: String
    val startup: String
    val launchAtLogin: String
    val launchAtLoginUnavailable: String
    val launchAtLoginApproval: String
    val language: String
    val interfaceLanguage: String
    val systemLanguage: String
    val sidebar: String
    val iconSize: String
    val small: String
    val medium: String
    val large: String
    val position: String
    val left: String
    val right: String
    val top: String
    val bottom: String
    val showLabels: String
    val showBadges: String
    val alerts: String
    val notificationStyle: String
    val kashNotifications: String
    val kashNotificationsHint: String
    val systemNotifications: String
    val systemNotificationsHint: String
    val systemNotificationsUnavailable: String
    val systemNotificationsDenied: String
    val notificationDuration: String
    val temporaryNotifications: String
    val permanentNotifications: String
    fun systemDuration(style: NotificationAlertStyle): String
    val systemDurationHint: String
    val openSystemNotificationSettings: String
    val sendTestNotification: String
    val testNotificationTitle: String
    val testNotificationBody: String
    val playSound: String
    val dockBadge: String
    val dockTotal: String
    val dockDot: String
    val dockNone: String
    val display: String
    val defaultSort: String
    val openInboxOnLaunch: String
    val content: String
    val skipMuted: String
    val directOnly: String
    val directOnlyHint: String
    val showApproximateTimes: String
    val showApproximateTimesHint: String
    fun servicesCount(services: Int, enabled: Int): String
    val enabled: String
    fun actionsFor(title: String): String
    val dragToReorder: String
    val apply: String
    val ok: String
    val noService: String
    // Settings › Plugins
    val plugins: String
    val pluginsHint: String
    val installZip: String
    val installFolder: String
    val installAddress: String
    val chooseZip: String
    val chooseFolder: String
    val builtIn: String
    fun sourceZip(name: String): String
    fun sourceFolder(path: String): String
    fun sourceAddress(address: String): String
    fun versionCode(code: Int): String
    val watch: String
    val watchFolderHint: String
    val watchAddressHint: String
    fun updateTo(version: String): String
    val uninstall: String
    fun uninstallTitle(name: String): String
    fun uninstallBody(services: Int): String
    val pluginAddress: String
    val pluginAddressHint: String
    val readPlugin: String
    val readingPlugin: String
    fun installTitle(name: String, version: String): String
    fun replaceTitle(name: String, installed: String, version: String): String
    val pluginPages: String
    val install: String
    val replace: String
    val pluginError: String
    fun pluginUpdateTitle(name: String, version: String): String
    val pluginUpdateBody: String
    val update: String
    val updating: String
    fun updatePlugin(version: String): String
    fun pluginUpdateFailed(name: String): String

    // About
    fun aboutTitle(name: String): String
    fun aboutLogo(name: String): String
    fun aboutVersion(version: String): String
    fun aboutBranch(branch: String): String
    fun aboutCommitted(date: String): String
    fun aboutChromium(version: String): String
    val aboutMadeBy: String

    // What the main window shows while KaSH quits
    val quittingKash: String

    // The updates of KaSH (Settings › General › Updates, the title bar, About)
    val updates: String
    val checkNow: String
    val downloadNow: String
    val restartToUpdate: String
    val releaseNotes: String
    val releasesPage: String
    val checkForUpdates: String
    val hourly: String
    val daily: String
    val weekly: String
    val manually: String
    val updateCheckHint: String
    val whenUpdateFound: String
    val notifyUpdate: String
    val downloadUpdate: String
    val installOnQuit: String
    val updateActionHint: String
    val setByOrganization: String
    val updatesNotChecked: String
    val checkingForUpdates: String

    /** KaSH is up to date, [checked] being when it looked, as the Unread tab says a time. */
    fun upToDate(checked: String): String
    fun updateAvailable(version: String): String
    fun downloadingUpdate(version: String, percent: Int): String
    fun updateReadyOnQuit(version: String): String
    fun updateReady(version: String): String
    fun updateFailed(reason: String): String
    val updateUnreachable: String
    fun updateInvalidManifest(detail: String): String
    fun updateRefused(detail: String): String
    fun updateDownloadFailed(detail: String?): String
    fun updateOtherFailure(detail: String): String
    fun updateNotInstalled(version: String): String

    /** The installer of Windows of [version] (null: not known) ended with [code] (null: not known), and [log] says why. */
    fun updateInstallFailed(version: String?, code: String?, log: String): String
    val updatesNotPackaged: String
    val updatesTranslocated: String
    val updatesReadOnly: String
    val updatesDisabled: String
    fun downloadKash(version: String): String
    fun restartToInstall(version: String): String

    // The installation on Linux (InstallDialogs)
    val installation: String
    val installTitle: String
    fun installBody(running: String, app: String): String
    val replaceTitle: String

    /** [installed] (null: not known) is installed in [app], and this copy is [version] (null: not known). */
    fun replaceBody(installed: String?, version: String?, app: String): String
    val notNow: String
    val installingTitle: String
    fun installingBody(app: String): String
    val installFailedTitle: String
    fun installNotKash(path: String): String
    fun installRunning(path: String): String
    fun installCopyFailed(path: String, detail: String): String
    fun installedIn(app: String): String
    fun notInstalled(running: String): String
    val installKash: String
    val replaceKash: String
    val uninstallKash: String
    val uninstallTitle: String
    fun uninstallBody(app: String, data: String?): String
    val uninstallConfirm: String
    fun uninstallRunning(path: String): String
}

object French : Strings {
    override val code = "fr"
    override fun cameWhileClosed(after: String?) =
        if (after == null) "L'heure à laquelle KaSH a reçu ce message, et non celle de son envoi : il était déjà là quand KaSH l'a vu pour la première fois."
        else "L'heure à laquelle KaSH a reçu ce message, et non celle de son envoi : il est arrivé pendant que KaSH ne surveillait pas ce service, après $after."
    override val timeLabel = TimeLabel(Locale.FRENCH, "HH:mm", "'Hier', HH:mm", "d MMM, HH:mm", "d MMM yyyy, HH:mm", "'Aujourd''hui'", "'Hier'", "d MMM", "d MMM yyyy")
    override val alreadyRunning = if (onPc) "KaSH est déjà ouvert. Fermez-le avant de le relancer." else "KaSH est déjà ouvert. Quittez-le (⌘Q) avant de le relancer."
    override val inbox = "Non lus"
    override fun inboxSummary(messages: Int, conversations: Int) =
        "$messages message${s(messages)} non lu${s(messages)} dans $conversations conversation${s(conversations)}"
    override fun topicsSummary(topics: Int) = "$topics sujet${s(topics)}"
    override val messagesSection = "Messages"
    override val topicsSection = "Sujets"
    override val noUnreadMessages = "Aucun message non lu."
    override val noUnreadTopics = "Aucun sujet non lu."
    override val refresh = "Actualiser"
    override val filterPlaceholder = "Filtrer par nom ou par service"
    override val filterLabel = "Filtrer les conversations"
    override val byDate = "Par date"
    override val byCount = "Par nombre"
    override val byService = "Par service"
    override fun open(name: String) = "Ouvrir $name"
    override fun noResults(query: String) = "Aucune conversation non lue ne correspond à « $query »."
    override val zoomIn = "Zoom avant"
    override val zoomOut = "Zoom arrière"
    override fun zoomReset(percent: String) = "Zoom par défaut (actuellement $percent %)"
    override val textSize = "Taille du texte"
    override val textSizeHint = "La taille du texte des fenêtres de KaSH, pas celle des pages des services."
    override val defaultZoom = "Zoom des pages"
    override val defaultZoomHint = if (onPc) "Le zoom des pages des services qui n'en ont pas un à elles (Ctrl++ et Ctrl+−, ou le menu « … » d'un service)." else "Le zoom des pages des services qui n'en ont pas un à elles (⌘+ et ⌘−, ou le menu « … » d'un service)."
    override val quietHours = "Horaires de Ne pas déranger"
    override val quietHoursHint = "Ne pas déranger se met en route à ces heures. Pendant une plage, la cloche du rail le lève jusqu'à la fin de la plage."
    override val serviceQuietHoursHint = "À ces heures, les notifications de ce service ne s'affichent pas, sauf celles des contacts prioritaires."
    override val quietFrom = "de"
    override val quietTo = "à"
    override val addQuietRange = "Ajouter une plage"
    override val removeQuietRange = "Supprimer la plage"
    override val quietRangeHelp = "Une plage qui finit avant de commencer se termine le lendemain ; la même heure au début et à la fin, c'est toute la journée."
    override val dayLetters = listOf("L", "M", "M", "J", "V", "S", "D")
    override val dayNames = listOf("Lundi", "Mardi", "Mercredi", "Jeudi", "Vendredi", "Samedi", "Dimanche")
    override val prioritySection = "Prioritaires"
    override val markPriority = "Marquer comme prioritaire"
    override val unmarkPriority = "Retirer des prioritaires"
    override val priorityContacts = "Contacts prioritaires"
    override val priorityContactsHint = "Leurs conversations non lues sont en tête de l'onglet Non lus, et leurs notifications passent même en mode Ne pas déranger et quand leur service est en sourdine."
    override val noPriorityContacts = "Aucun contact prioritaire. Marquez-en un depuis le menu d'une conversation de l'onglet Non lus, ou par son étoile dans la recherche."
    override fun removePriority(name: String) = "Retirer $name des prioritaires"
    override val markRead = "Marquer comme lu"
    override val markReadByOpening = "Marquer comme lu (en l'ouvrant)"
    override val openConversation = "Ouvrir la conversation"
    override val searchField = "Rechercher…"
    override val searchPlaceholder = "Rechercher un contact ou un sujet…"
    override val searchLabel = "Rechercher un contact ou un sujet"
    override val searchContacts = "CONTACTS"
    override val searchTopics = "SUJETS"
    override fun searchNoMatch(query: String) = "Aucun contact ni sujet ne correspond à « $query »."
    override val searchNothingYet = "Les services n'ont encore montré aucun contact."
    override val searchNavigate = "Naviguer"
    override val searchOpen = "Ouvrir"
    override val searchClose = "Fermer"
    override val searchPriority = "Prioritaire"
    override val emptyTitle = "Aucun message non lu"
    override val emptyHint = "Les conversations non lues de vos services apparaîtront ici."
    override fun unread(count: Int) = "$count non lu${s(count)}"
    override fun inboxTileLabel(count: Int) = if (count > 0) "Non lus, $count message${s(count)}" else "Non lus"
    override fun serviceTileLabel(title: String, count: Int, loading: Boolean) =
        (if (count > 0) "$title, $count non lu${s(count)}" else title) + if (loading) ", chargement" else ""
    override val unreadMessages = "Messages non lus"
    override val directConversation = "Discussion"
    override val groupConversation = "Groupe"
    override val channelConversation = "Chaîne"
    override val unnamedGroup = "Groupe sans nom"
    override val unnamedConversation = "Sans nom"
    override val doNotDisturb = "Ne pas déranger"
    override fun doNotDisturbUntil(time: String) = "Ne pas déranger jusqu'à $time"
    override val theme = "Thème"
    override val light = "Clair"
    override val dark = "Sombre"
    override val system = "Système"
    override fun themeButton(mode: String) = "Thème : $mode"
    override val addService = "Ajouter un service"
    override val settings = "Paramètres"
    override val back = "Précédent"
    override val forward = "Suivant"
    override val reload = "Recharger"
    override val muteService = "Couper les notifications de ce service"
    override val unmuteService = "Réactiver les notifications de ce service"
    override val muteNotifications = "Couper les notifications"
    override val unmuteNotifications = "Réactiver les notifications"
    override val disableService = "Désactiver"
    override val moreOptions = "Plus d'options"
    override val devTools = "Outils de développement"
    override val edit = "Modifier…"
    override val resetCache = "Réinitialiser le cache"
    override val eraseData = "Effacer toutes les données…"
    override val delete = "Supprimer…"
    override val cacheReset = "Cache réinitialisé"
    override val services = "Services"

    override fun deleteTitle(title: String) = "Supprimer $title ?"
    override val deleteBody = "Ses cookies, son cache, ses bases IndexedDB et son stockage local sont supprimés avec lui."
    override fun eraseTitle(title: String) = "Effacer les données de $title ?"
    override val eraseBody = "Ses cookies, son cache, ses bases IndexedDB et son stockage local sont effacés : il faudra s'y reconnecter."
    override val erase = "Effacer"
    override val cancel = "Annuler"

    override val editService = "Modifier le service"
    override val service = "Service"
    override val custom = "Personnalisée"
    override val customApplication = "Application personnalisée"
    override val name = "Nom"
    override val namePlaceholder = "Mon application"
    override val url = "URL"
    override val urlPlaceholder = "https://exemple.com/app"
    override val urlInvalid = "Une adresse http:// ou https://"
    override val optionRequired = "Obligatoire"
    override val optionTooLong = "Trop long"
    override val optionInvalid = "Valeur non valide"
    override val nameRequired = "Un nom est nécessaire"
    override val labelOptional = "Label sous l'icône (optionnel)"
    override val labelPlaceholder = "Perso, Travail…"
    override val labelHint = "Utile pour distinguer plusieurs comptes du même service."
    override val showBadge = "Afficher la pastille de non lus"
    override val customBadgeHint =
        "Le nombre est lu dans le titre de la page, par exemple « (3) Mon application ». Pour une application personnalisée, l'onglet Non lus n'affiche que ce total."
    override fun configOf(name: String) = "Configuration de $name"
    override val includeInInbox = "Inclure les conversations dans l'onglet Non lus"
    override val desktopNotifications = "Notifications du bureau"
    override val tabIcon = "Icône de l'onglet"
    override fun iconOf(name: String) = "Icône de $name"
    override val iconFavicon = "Favicon du site (automatique)"
    override val iconImage = "Image personnalisée"
    override val chooseFile = "Choisir un fichier…"
    override val iconSquare = "Carré de couleur avec texte"
    override val color = "Couleur"
    override val hexColor = "Couleur hex RGB"
    override val hexError = "3 ou 6 chiffres hexadécimaux"
    override val squareText = "Texte (3 car. max.)"
    override val preview = "Aperçu"
    override val add = "Ajouter"
    override val save = "Enregistrer"

    override val search = "Rechercher"
    override val searchSetting = "Rechercher un paramètre"
    override val general = "Général"
    override val appearance = "Apparence"
    override val notifications = "Notifications"
    override val inboxTab = "Onglet Non lus"
    override val startup = "Démarrage"
    override val launchAtLogin = "Lancer à l'ouverture de la session"
    override val launchAtLoginUnavailable = if (onPc) "Disponible dans l'application installée." else "Disponible dans l'application installée (KaSH.app)."
    override val launchAtLoginApproval = if (onLinux) "Désactivé dans les applications au démarrage du bureau : à réactiver là, ou en le recochant ici." else if (onWindows) "Désactivé dans le Gestionnaire des tâches › Applications de démarrage : à réactiver là, ou en le recochant ici." else "À autoriser dans Réglages Système › Général › Ouverture."
    override val language = "Langue"
    override val interfaceLanguage = "Langue de l'interface"
    override val systemLanguage = "Langue du système"
    override val sidebar = "Barre latérale"
    override val iconSize = "Taille des icônes"
    override val small = "Petite"
    override val medium = "Moyenne"
    override val large = "Grande"
    override val position = "Position"
    override val left = "À gauche"
    override val right = "À droite"
    override val top = "En haut"
    override val bottom = "En bas"
    override val showLabels = "Afficher les labels sous les icônes"
    override val showBadges = "Afficher les pastilles de non lus"
    override val alerts = "Alertes"
    override val notificationStyle = "Style des notifications"
    override val kashNotifications = "Notifications de KaSH"
    override val kashNotificationsHint = "Une fenêtre de KaSH en haut à droite de l'écran."
    override val systemNotifications = "Notifications du système"
    override val systemNotificationsHint = if (onLinux) "Les notifications du bureau (GNOME, KDE…), réglées dans ses Paramètres › Notifications." else if (onWindows) "Les notifications de Windows, réglées dans Paramètres › Système › Notifications." else "Le Centre de notifications de macOS, réglé dans Réglages Système › Notifications."
    override val systemNotificationsUnavailable = if (onLinux) "Indisponibles : le bureau n'a pas de service de notifications (org.freedesktop.Notifications sur D-Bus)." else if (onWindows) "Indisponibles : la bibliothèque de KaSH pour Windows n'a pas pu être chargée." else "Seulement dans l'application signée (KaSH.app), pas en développement."
    override val systemNotificationsDenied = if (onLinux) "Le bureau refuse les notifications de KaSH : autorisez-les dans ses Paramètres › Notifications." else if (onWindows) "Windows refuse les notifications de KaSH : autorisez-les dans Paramètres › Système › Notifications." else "macOS refuse les notifications de KaSH : autorisez-les dans Réglages Système › Notifications › KaSH."
    override val notificationDuration = "Durée d'affichage"
    override val temporaryNotifications = "Temporaires : elles disparaissent après 6 secondes"
    override val permanentNotifications = "Permanentes : elles restent jusqu'à ce qu'on les ferme"
    override fun systemDuration(style: NotificationAlertStyle) = if (onLinux) "Le bureau les affiche quelques secondes, puis les garde dans sa liste de notifications." else if (onWindows) "Windows les affiche quelques secondes, puis les garde dans le centre de notifications." else when (style) {
        NotificationAlertStyle.BANNERS -> "macOS les affiche en bannières, qui disparaissent après quelques secondes."
        NotificationAlertStyle.ALERTS -> "macOS les affiche en alertes, qui restent jusqu'à ce qu'on les ferme."
        NotificationAlertStyle.NONE -> "macOS ne les affiche pas à l'écran, seulement dans le Centre de notifications."
        NotificationAlertStyle.UNAVAILABLE -> "macOS les affiche en bannières ou en alertes, selon ses réglages."
    }
    override val systemDurationHint = if (onLinux) "KaSH ne peut pas le choisir : c'est le bureau qui le règle." else if (onWindows) "KaSH ne peut pas le choisir : Windows le règle dans Paramètres › Système › Notifications." else "KaSH ne peut pas le choisir : c'est le style des alertes de KaSH dans Réglages Système › Notifications."
    override val openSystemNotificationSettings = if (onPc) "Changer dans les Paramètres…" else "Changer dans les Réglages Système…"
    override val sendTestNotification = "Envoyer une notification de test"
    override val testNotificationTitle = "Notification de test"
    override val testNotificationBody = "Les notifications des services ressembleront à celle-ci."
    override val playSound = "Jouer un son"
    override val dockBadge = if (onLinux) "Pastille de l'icône du dock" else if (onWindows) "Pastille du bouton de la barre des tâches" else "Pastille de l'icône du Dock"
    override val dockTotal = "Nombre total de messages non lus"
    override val dockDot = "Un simple point"
    override val dockNone = "Aucune pastille"
    override val display = "Affichage"
    override val defaultSort = "Tri"
    override val openInboxOnLaunch = "Ouvrir l'onglet Non lus au démarrage"
    override val content = "Contenu"
    override val skipMuted = "Ignorer les services dont les notifications sont coupées"
    override val directOnly = "Uniquement les messages directs et les mentions"
    override val directOnlyHint = "Pour les services dont KaSH lit les conversations, comme WhatsApp."
    override val showApproximateTimes = "Afficher les heures approximatives"
    override val showApproximateTimesHint = "Les messages arrivés pendant que KaSH était fermé, pour les services qui ne donnent pas l'heure (Slack, Discord). Sans elles, ils vont en bas de la liste."
    override fun servicesCount(services: Int, enabled: Int) = "$services service${s(services)} · $enabled activé${s(enabled)}"
    override val enabled = "Activé"
    override fun actionsFor(title: String) = "Actions pour $title"
    override val dragToReorder = "Glisser pour réordonner"
    override val apply = "Appliquer"
    override val ok = "OK"
    override val noService = "Aucun service. Ajoutez-en un avec le bouton + de la barre latérale."
    override val plugins = "Plugins"
    override val pluginsHint = "Un plugin ajoute un service au catalogue, et lit ses messages non lus."
    override val installZip = "Installer un zip…"
    override val installFolder = "Installer un dossier…"
    override val installAddress = "Installer depuis une adresse…"
    override val chooseZip = "Choisir le zip d'un plugin"
    override val chooseFolder = "Choisir le dossier d'un plugin"
    override val builtIn = "Intégré à KaSH"
    override fun sourceZip(name: String) = "Zip : $name"
    override fun sourceFolder(path: String) = "Dossier : $path"
    override fun sourceAddress(address: String) = "Adresse : $address"
    override fun versionCode(code: Int) = "Code de version $code"
    override val watch = "Surveiller"
    override val watchFolderHint = "KaSH relit le dossier toutes les 10 secondes, et propose chaque nouvelle version."
    override val watchAddressHint = "KaSH relit l'adresse toutes les heures, et propose chaque nouvelle version."
    override fun updateTo(version: String) = "Mettre à jour vers $version"
    override val uninstall = "Désinstaller…"
    override fun uninstallTitle(name: String) = "Désinstaller $name ?"
    override fun uninstallBody(services: Int) = when (services) {
        0 -> "Aucun service ne l'utilise."
        else -> "$services service${s(services)} l'utilise${if (services > 1) "nt" else ""} : ${if (services > 1) "ils restent" else "il reste"}, mais KaSH ne lira plus ${if (services > 1) "leurs" else "ses"} messages non lus."
    }
    override val pluginAddress = "Adresse du plugin"
    override val pluginAddressHint = "L'adresse d'un zip, ou d'un manifest.json avec ses fichiers à côté (https)."
    override val readPlugin = "Continuer"
    override val readingPlugin = "Lecture du plugin…"
    override fun installTitle(name: String, version: String) = "Installer $name $version ?"
    override fun replaceTitle(name: String, installed: String, version: String) = "Remplacer $name $installed par $version ?"
    override val pluginPages = "Son script s'exécutera dans ces pages, et pourra lire tout ce qu'elles affichent :"
    override val install = "Installer"
    override val replace = "Remplacer"
    override val pluginError = "Ce plugin ne peut pas être installé"
    override fun pluginUpdateTitle(name: String, version: String) = "$name $version est disponible"
    override val pluginUpdateBody = "Mettez-le à jour dans Paramètres › Plugins."
    override val update = "Mettre à jour"
    override val updating = "Mise à jour…"
    override fun updatePlugin(version: String) = "Mettre à jour le plugin ($version)"
    override fun pluginUpdateFailed(name: String) = "$name ne peut pas être mis à jour"
    override fun aboutTitle(name: String) = "À propos de $name"
    override fun aboutLogo(name: String) = "Logo de $name"
    override fun aboutVersion(version: String) = "Version $version"
    override fun aboutBranch(branch: String) = "Branche $branch"
    override fun aboutCommitted(date: String) = "Commit du $date"
    override fun aboutChromium(version: String) = "Chromium $version"
    override val aboutMadeBy = "Fait avec amour par "
    override val quittingKash = "Fermeture de KaSH…"

    override val updates = "Mises à jour"
    override val checkNow = "Rechercher maintenant"
    override val downloadNow = "Télécharger"
    override val restartToUpdate = "Redémarrer pour mettre à jour"
    override val releaseNotes = "Notes de version"
    override val releasesPage = "Page des versions"
    override val checkForUpdates = "Rechercher les mises à jour"
    override val hourly = "Toutes les heures"
    override val daily = "Tous les jours"
    override val weekly = "Toutes les semaines"
    override val manually = "Manuellement"
    override val updateCheckHint = "À quelle fréquence KaSH cherche une nouvelle version. Manuellement : seulement avec Rechercher maintenant."
    override val whenUpdateFound = "Quand une mise à jour est trouvée"
    override val notifyUpdate = "Prévenir"
    override val downloadUpdate = "Télécharger"
    override val installOnQuit = "Installer en quittant"
    override val updateActionHint = "Prévenir : KaSH le dit, et la télécharge quand vous le demandez. Télécharger : il la télécharge, et l'installe " +
        "quand vous redémarrez KaSH depuis le bouton de mise à jour. Installer en quittant : il l'installe aussi quand vous quittez KaSH."
    override val setByOrganization = "Défini par votre organisation."
    override val updatesNotChecked = "Les mises à jour n'ont pas encore été recherchées."
    override val checkingForUpdates = "Recherche des mises à jour…"
    override fun upToDate(checked: String) = "KaSH est à jour (vérifié : $checked)."
    override fun updateAvailable(version: String) = "KaSH $version est disponible."
    override fun downloadingUpdate(version: String, percent: Int) = "Téléchargement de KaSH $version… $percent %"
    override fun updateReadyOnQuit(version: String) = "KaSH $version est prêt : il sera installé quand vous quitterez KaSH, ou redémarrez maintenant."
    override fun updateReady(version: String) = "KaSH $version est prêt : redémarrez KaSH pour l'installer."
    override fun updateFailed(reason: String) = "La mise à jour a échoué : $reason."
    override val updateUnreachable = "le serveur des mises à jour est injoignable"
    override fun updateInvalidManifest(detail: String) = "le serveur des mises à jour a donné un manifeste non valide ($detail)"
    override fun updateRefused(detail: String) = "la nouvelle version a été refusée ($detail)"
    override fun updateDownloadFailed(detail: String?) = "la nouvelle version n'a pas pu être téléchargée" + (detail?.let { " ($it)" } ?: "")
    override fun updateOtherFailure(detail: String) = "erreur inattendue ($detail)"
    override fun updateNotInstalled(version: String) = "KaSH $version n'a pas pu être installé"
    override fun updateInstallFailed(version: String?, code: String?, log: String) =
        "${version?.let { "KaSH $it" } ?: "la nouvelle version"} n'a pas pu être installé (msiexec a renvoyé ${code ?: "une erreur"}) : $log dit pourquoi"
    override val updatesNotPackaged = "Seule l'application installée se met à jour."
    override val updatesTranslocated = "Déplacez KaSH dans le dossier Applications pour recevoir les mises à jour."
    override val updatesReadOnly = "KaSH ne peut pas se remplacer dans son dossier : téléchargez les nouvelles versions depuis la page des versions."
    override val updatesDisabled = "Les mises à jour sont désactivées par votre organisation."
    override fun downloadKash(version: String) = "Télécharger KaSH $version"
    override fun restartToInstall(version: String) = "Redémarrer KaSH pour installer $version"

    override val installation = "Installation"
    override val installTitle = "Installer KaSH ?"
    override fun installBody(running: String, app: String) =
        "Ce KaSH s'exécute depuis $running. L'installer le copie dans $app, l'ajoute au menu des applications et lui permet de se mettre à jour, " +
            "puis l'ouvre depuis là. Vos services, leurs connexions et vos réglages sont conservés."
    override val replaceTitle = "Remplacer le KaSH installé ?"
    override fun replaceBody(installed: String?, version: String?, app: String) =
        "${installed?.let { "KaSH $it est installé" } ?: "Un KaSH est installé"} dans $app. Le remplacer y installe ${version?.let { "KaSH $it" } ?: "ce KaSH"} à la place, " +
            "puis l'ouvre depuis là. Vos services, leurs connexions et vos réglages sont conservés."
    override val notNow = "Pas maintenant"
    override val installingTitle = "Installation de KaSH"
    override fun installingBody(app: String) = "Copie de KaSH dans $app…"
    override val installFailedTitle = "KaSH n'a pas pu être installé"
    override fun installNotKash(path: String) = "$path n'est pas une copie de KaSH : déplacez-le ailleurs, puis installez KaSH."
    override fun installRunning(path: String) = "Un KaSH s'exécute depuis $path : quittez-le, puis installez celui-ci."
    override fun installCopyFailed(path: String, detail: String) = "KaSH n'a pas pu être copié dans $path : $detail"
    override fun installedIn(app: String) = "Installé dans $app."
    override fun notInstalled(running: String) = "Ce KaSH s'exécute depuis $running, sans être installé : il ne se met pas à jour et n'est pas dans le menu des applications."
    override val installKash = "Installer KaSH…"
    override val replaceKash = "Remplacer le KaSH installé…"
    override val uninstallKash = "Désinstaller KaSH…"
    override val uninstallTitle = "Désinstaller KaSH ?"
    override fun uninstallBody(app: String, data: String?) =
        "KaSH se ferme, puis $app et son entrée du menu des applications sont supprimés. Vos services, leurs connexions et vos réglages restent${data?.let { " dans $it" }.orEmpty()}."
    override val uninstallConfirm = "Désinstaller"
    override fun uninstallRunning(path: String) = "Un autre KaSH s'exécute depuis $path : quittez-le, puis désinstallez KaSH."

    private fun s(count: Int) = if (count > 1) "s" else ""
}

object English : Strings {
    override val code = "en"
    override fun cameWhileClosed(after: String?) =
        if (after == null) "When KaSH received this message, not when it was sent: it was already there when KaSH first saw it."
        else "When KaSH received this message, not when it was sent: it came while KaSH was not watching this service, after $after."
    override val timeLabel = TimeLabel(Locale.ENGLISH, "h:mm a", "'Yesterday', h:mm a", "MMM d, h:mm a", "MMM d, yyyy, h:mm a", "'Today'", "'Yesterday'", "MMM d", "MMM d, yyyy")
    override val alreadyRunning = if (onPc) "KaSH is already open. Close it before launching it again." else "KaSH is already open. Quit it (⌘Q) before launching it again."
    override val inbox = "Unread"
    override fun inboxSummary(messages: Int, conversations: Int) =
        "$messages unread message${s(messages)} in $conversations conversation${s(conversations)}"
    override fun topicsSummary(topics: Int) = "$topics topic${s(topics)}"
    override val messagesSection = "Messages"
    override val topicsSection = "Topics"
    override val noUnreadMessages = "No unread messages."
    override val noUnreadTopics = "No unread topics."
    override val refresh = "Refresh"
    override val filterPlaceholder = "Filter by name or service"
    override val filterLabel = "Filter the conversations"
    override val byDate = "By date"
    override val byCount = "By count"
    override val byService = "By service"
    override fun open(name: String) = "Open $name"
    override fun noResults(query: String) = "No unread conversation matches “$query”."
    override val zoomIn = "Zoom in"
    override val zoomOut = "Zoom out"
    override fun zoomReset(percent: String) = "Default zoom (now $percent%)"
    override val textSize = "Text size"
    override val textSizeHint = "The size of the text of KaSH's windows, not of the services' pages."
    override val defaultZoom = "Zoom of the pages"
    override val defaultZoomHint = if (onPc) "The zoom of the services' pages that have none of their own (Ctrl++ and Ctrl+−, or a service's \"…\" menu)." else "The zoom of the services' pages that have none of their own (⌘+ and ⌘−, or a service's \"…\" menu)."
    override val quietHours = "Do Not Disturb hours"
    override val quietHoursHint = "Do Not Disturb turns on at these hours. During a range, the rail's bell lifts it until the range ends."
    override val serviceQuietHoursHint = "At these hours, this service's notifications are not shown, except the priority contacts'."
    override val quietFrom = "from"
    override val quietTo = "to"
    override val addQuietRange = "Add a range"
    override val removeQuietRange = "Remove the range"
    override val quietRangeHelp = "A range that ends before it starts ends the next day; the same time at its start and its end is the whole day."
    override val dayLetters = listOf("M", "T", "W", "T", "F", "S", "S")
    override val dayNames = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    override val prioritySection = "Priority"
    override val markPriority = "Mark as priority"
    override val unmarkPriority = "Remove from priority"
    override val priorityContacts = "Priority contacts"
    override val priorityContactsHint = "Their unread conversations are at the top of the Unread tab, and their notifications are shown even in Do Not Disturb and when their service is muted."
    override val noPriorityContacts = "No priority contact. Mark one from the menu of a conversation of the Unread tab, or by its star in the search."
    override fun removePriority(name: String) = "Remove $name from priority"
    override val markRead = "Mark as read"
    override val markReadByOpening = "Mark as read (by opening it)"
    override val openConversation = "Open the conversation"
    override val searchField = "Search…"
    override val searchPlaceholder = "Search a contact or a topic…"
    override val searchLabel = "Search a contact or a topic"
    override val searchContacts = "CONTACTS"
    override val searchTopics = "TOPICS"
    override fun searchNoMatch(query: String) = "No contact or topic matches “$query”."
    override val searchNothingYet = "The services have not shown any contact yet."
    override val searchNavigate = "Navigate"
    override val searchOpen = "Open"
    override val searchClose = "Close"
    override val searchPriority = "Priority"
    override val emptyTitle = "No unread messages"
    override val emptyHint = "The unread conversations of your services will show up here."
    override fun unread(count: Int) = "$count unread"
    override fun inboxTileLabel(count: Int) = if (count > 0) "Unread, $count message${s(count)}" else "Unread"
    override fun serviceTileLabel(title: String, count: Int, loading: Boolean) =
        (if (count > 0) "$title, $count unread" else title) + if (loading) ", loading" else ""
    override val unreadMessages = "Unread messages"
    override val directConversation = "Chat"
    override val groupConversation = "Group"
    override val channelConversation = "Channel"
    override val unnamedGroup = "Unnamed group"
    override val unnamedConversation = "Unnamed"
    override val doNotDisturb = "Do Not Disturb"
    override fun doNotDisturbUntil(time: String) = "Do Not Disturb until $time"
    override val theme = "Theme"
    override val light = "Light"
    override val dark = "Dark"
    override val system = "System"
    override fun themeButton(mode: String) = "Theme: $mode"
    override val addService = "Add a service"
    override val settings = "Settings"
    override val back = "Back"
    override val forward = "Forward"
    override val reload = "Reload"
    override val muteService = "Mute this service's notifications"
    override val unmuteService = "Unmute this service's notifications"
    override val muteNotifications = "Mute notifications"
    override val unmuteNotifications = "Unmute notifications"
    override val disableService = "Disable"
    override val moreOptions = "More options"
    override val devTools = "Developer tools"
    override val edit = "Edit…"
    override val resetCache = "Reset the cache"
    override val eraseData = "Erase all data…"
    override val delete = "Delete…"
    override val cacheReset = "Cache reset"
    override val services = "Services"

    override fun deleteTitle(title: String) = "Delete $title?"
    override val deleteBody = "Its cookies, cache, IndexedDB databases and local storage are deleted with it."
    override fun eraseTitle(title: String) = "Erase the data of $title?"
    override val eraseBody = "Its cookies, cache, IndexedDB databases and local storage are erased: you will have to log in again."
    override val erase = "Erase"
    override val cancel = "Cancel"

    override val editService = "Edit the service"
    override val service = "Service"
    override val custom = "Custom"
    override val customApplication = "Custom application"
    override val name = "Name"
    override val namePlaceholder = "My application"
    override val url = "URL"
    override val urlPlaceholder = "https://example.com/app"
    override val urlInvalid = "An http:// or https:// address"
    override val optionRequired = "Required"
    override val optionTooLong = "Too long"
    override val optionInvalid = "Not a valid value"
    override val nameRequired = "A name is needed"
    override val labelOptional = "Label under the icon (optional)"
    override val labelPlaceholder = "Personal, Work…"
    override val labelHint = "Useful to tell several accounts of the same service apart."
    override val showBadge = "Show the unread badge"
    override val customBadgeHint =
        "The count is read in the page's title, for instance “(3) My application”. For a custom application, the Unread tab only shows that total."
    override fun configOf(name: String) = "$name settings"
    override val includeInInbox = "Include the conversations in the Unread tab"
    override val desktopNotifications = "Desktop notifications"
    override val tabIcon = "Tab icon"
    override fun iconOf(name: String) = "$name's icon"
    override val iconFavicon = "Site's favicon (automatic)"
    override val iconImage = "Custom image"
    override val chooseFile = "Choose a file…"
    override val iconSquare = "Colored square with text"
    override val color = "Color"
    override val hexColor = "Hex RGB color"
    override val hexError = "3 or 6 hexadecimal digits"
    override val squareText = "Text (3 chars max.)"
    override val preview = "Preview"
    override val add = "Add"
    override val save = "Save"

    override val search = "Search"
    override val searchSetting = "Search a setting"
    override val general = "General"
    override val appearance = "Appearance"
    override val notifications = "Notifications"
    override val inboxTab = "Unread tab"
    override val startup = "Startup"
    override val launchAtLogin = "Launch at login"
    override val launchAtLoginUnavailable = if (onPc) "Available in the installed application." else "Available in the installed application (KaSH.app)."
    override val launchAtLoginApproval = if (onLinux) "Turned off in the desktop's startup applications: turn it on there, or check it here again." else if (onWindows) "Turned off in Task Manager › Startup apps: turn it on there, or check it here again." else "To allow in System Settings › General › Login Items."
    override val language = "Language"
    override val interfaceLanguage = "Interface language"
    override val systemLanguage = "System language"
    override val sidebar = "Sidebar"
    override val iconSize = "Icon size"
    override val small = "Small"
    override val medium = "Medium"
    override val large = "Large"
    override val position = "Position"
    override val left = "Left"
    override val right = "Right"
    override val top = "Top"
    override val bottom = "Bottom"
    override val showLabels = "Show the labels under the icons"
    override val showBadges = "Show the unread badges"
    override val alerts = "Alerts"
    override val notificationStyle = "Notification style"
    override val kashNotifications = "KaSH's notifications"
    override val kashNotificationsHint = "A window of KaSH at the top right of the screen."
    override val systemNotifications = "System notifications"
    override val systemNotificationsHint = if (onLinux) "The desktop's notifications (GNOME, KDE…), set in its Settings › Notifications." else if (onWindows) "Windows' notifications, set in Settings › System › Notifications." else "macOS's Notification Center, set in System Settings › Notifications."
    override val systemNotificationsUnavailable = if (onLinux) "Unavailable: the desktop has no notification service (org.freedesktop.Notifications on D-Bus)." else if (onWindows) "Unavailable: KaSH's library for Windows could not be loaded." else "Only in the signed application (KaSH.app), not in development."
    override val systemNotificationsDenied = if (onLinux) "The desktop refuses KaSH's notifications: allow them in its Settings › Notifications." else if (onWindows) "Windows refuses KaSH's notifications: allow them in Settings › System › Notifications." else "macOS refuses KaSH's notifications: allow them in System Settings › Notifications › KaSH."
    override val notificationDuration = "How long they stay"
    override val temporaryNotifications = "Temporary: they go away after 6 seconds"
    override val permanentNotifications = "Permanent: they stay until they are closed"
    override fun systemDuration(style: NotificationAlertStyle) = if (onLinux) "The desktop shows them for a few seconds, then keeps them in its list of notifications." else if (onWindows) "Windows shows them for a few seconds, then keeps them in its notification center." else when (style) {
        NotificationAlertStyle.BANNERS -> "macOS shows them as banners, which go away after a few seconds."
        NotificationAlertStyle.ALERTS -> "macOS shows them as alerts, which stay until they are closed."
        NotificationAlertStyle.NONE -> "macOS does not show them on the screen, only in the Notification Center."
        NotificationAlertStyle.UNAVAILABLE -> "macOS shows them as banners or alerts, as its settings say."
    }
    override val systemDurationHint = if (onLinux) "KaSH cannot choose it: the desktop sets it." else if (onWindows) "KaSH cannot choose it: Windows sets it in Settings › System › Notifications." else "KaSH cannot choose it: it is KaSH's alert style in System Settings › Notifications."
    override val openSystemNotificationSettings = if (onPc) "Change in Settings…" else "Change in System Settings…"
    override val sendTestNotification = "Send a test notification"
    override val testNotificationTitle = "Test notification"
    override val testNotificationBody = "The services' notifications will look like this one."
    override val playSound = "Play a sound"
    override val dockBadge = if (onLinux) "Dock icon badge" else if (onWindows) "Taskbar button badge" else "Dock icon badge"
    override val dockTotal = "Total number of unread messages"
    override val dockDot = "A simple dot"
    override val dockNone = "No badge"
    override val display = "Display"
    override val defaultSort = "Sort"
    override val openInboxOnLaunch = "Open the Unread tab at launch"
    override val content = "Content"
    override val skipMuted = "Ignore the services whose notifications are muted"
    override val directOnly = "Only direct messages and mentions"
    override val directOnlyHint = "For the services whose conversations KaSH reads, such as WhatsApp."
    override val showApproximateTimes = "Show approximate times"
    override val showApproximateTimesHint = "The messages that came while KaSH was closed, for the services that do not tell the time (Slack, Discord). Without them, they go to the bottom of the list."
    override fun servicesCount(services: Int, enabled: Int) = "$services service${s(services)} · $enabled enabled"
    override val enabled = "Enabled"
    override fun actionsFor(title: String) = "Actions for $title"
    override val dragToReorder = "Drag to reorder"
    override val apply = "Apply"
    override val ok = "OK"
    override val noService = "No service. Add one with the + button of the sidebar."
    override val plugins = "Plugins"
    override val pluginsHint = "A plugin adds a service to the catalog, and reads its unread messages."
    override val installZip = "Install a zip…"
    override val installFolder = "Install a folder…"
    override val installAddress = "Install from an address…"
    override val chooseZip = "Choose a plugin's zip"
    override val chooseFolder = "Choose a plugin's folder"
    override val builtIn = "Built into KaSH"
    override fun sourceZip(name: String) = "Zip: $name"
    override fun sourceFolder(path: String) = "Folder: $path"
    override fun sourceAddress(address: String) = "Address: $address"
    override fun versionCode(code: Int) = "Version code $code"
    override val watch = "Watch"
    override val watchFolderHint = "KaSH reads the folder again every 10 seconds, and offers each new version."
    override val watchAddressHint = "KaSH reads the address again every hour, and offers each new version."
    override fun updateTo(version: String) = "Update to $version"
    override val uninstall = "Uninstall…"
    override fun uninstallTitle(name: String) = "Uninstall $name?"
    override fun uninstallBody(services: Int) = when (services) {
        0 -> "No service uses it."
        1 -> "1 service uses it: it stays, but KaSH will no longer read its unread messages."
        else -> "$services services use it: they stay, but KaSH will no longer read their unread messages."
    }
    override val pluginAddress = "Plugin's address"
    override val pluginAddressHint = "The address of a zip, or of a manifest.json with its files next to it (https)."
    override val readPlugin = "Continue"
    override val readingPlugin = "Reading the plugin…"
    override fun installTitle(name: String, version: String) = "Install $name $version?"
    override fun replaceTitle(name: String, installed: String, version: String) = "Replace $name $installed with $version?"
    override val pluginPages = "Its script will run in these pages, and will be able to read everything they show:"
    override val install = "Install"
    override val replace = "Replace"
    override val pluginError = "This plugin cannot be installed"
    override fun pluginUpdateTitle(name: String, version: String) = "$name $version is available"
    override val pluginUpdateBody = "Update it in Settings › Plugins."
    override val update = "Update"
    override val updating = "Updating…"
    override fun updatePlugin(version: String) = "Update the plugin ($version)"
    override fun pluginUpdateFailed(name: String) = "$name cannot be updated"
    override fun aboutTitle(name: String) = "About $name"
    override fun aboutLogo(name: String) = "$name logo"
    override fun aboutVersion(version: String) = "Version $version"
    override fun aboutBranch(branch: String) = "Branch $branch"
    override fun aboutCommitted(date: String) = "Committed: $date"
    override fun aboutChromium(version: String) = "Chromium $version"
    override val aboutMadeBy = "Made with love by "
    override val quittingKash = "Quitting KaSH…"

    override val updates = "Updates"
    override val checkNow = "Check now"
    override val downloadNow = "Download now"
    override val restartToUpdate = "Restart to update"
    override val releaseNotes = "Release notes"
    override val releasesPage = "Releases page"
    override val checkForUpdates = "Check for updates"
    override val hourly = "Hourly"
    override val daily = "Daily"
    override val weekly = "Weekly"
    override val manually = "Manually"
    override val updateCheckHint = "How often KaSH looks for a new version. Manually: only with Check now."
    override val whenUpdateFound = "When an update is found"
    override val notifyUpdate = "Notify"
    override val downloadUpdate = "Download"
    override val installOnQuit = "Install on quit"
    override val updateActionHint = "Notify: says so, and downloads it when you ask. Download: downloads it, and installs it when you restart KaSH " +
        "from the update button. Install on quit: also installs it when you quit KaSH."
    override val setByOrganization = "Set by your organization."
    override val updatesNotChecked = "Updates have not been checked yet."
    override val checkingForUpdates = "Checking for updates…"
    override fun upToDate(checked: String) = "KaSH is up to date (checked: $checked)."
    override fun updateAvailable(version: String) = "KaSH $version is available."
    override fun downloadingUpdate(version: String, percent: Int) = "Downloading KaSH $version… $percent%"
    override fun updateReadyOnQuit(version: String) = "KaSH $version is ready: it is installed when you quit KaSH, or restart now."
    override fun updateReady(version: String) = "KaSH $version is ready: restart KaSH to install it."
    override fun updateFailed(reason: String) = "The update failed: $reason."
    override val updateUnreachable = "the update server could not be reached"
    override fun updateInvalidManifest(detail: String) = "the update server gave a manifest that is not valid ($detail)"
    override fun updateRefused(detail: String) = "the new version was refused ($detail)"
    override fun updateDownloadFailed(detail: String?) = "the new version could not be downloaded" + (detail?.let { " ($it)" } ?: "")
    override fun updateOtherFailure(detail: String) = "unexpected error ($detail)"
    override fun updateNotInstalled(version: String) = "KaSH $version could not be installed"
    override fun updateInstallFailed(version: String?, code: String?, log: String) =
        "${version?.let { "KaSH $it" } ?: "the new version"} could not be installed (msiexec ended with ${code ?: "an error"}): $log says why"
    override val updatesNotPackaged = "Only the installed application updates itself."
    override val updatesTranslocated = "Move KaSH to the Applications folder to get updates."
    override val updatesReadOnly = "KaSH cannot replace itself in its folder: download new versions from the releases page."
    override val updatesDisabled = "Updates are turned off by your organization."
    override fun downloadKash(version: String) = "Download KaSH $version"
    override fun restartToInstall(version: String) = "Restart KaSH to install $version"

    override val installation = "Installation"
    override val installTitle = "Install KaSH?"
    override fun installBody(running: String, app: String) =
        "This KaSH runs from $running. Installing it copies it to $app, adds it to the applications menu and lets it update itself, then opens it " +
            "from there. Your services, their sign-ins and your settings are kept."
    override val replaceTitle = "Replace the installed KaSH?"
    override fun replaceBody(installed: String?, version: String?, app: String) =
        "${installed?.let { "KaSH $it is" } ?: "A KaSH is"} installed in $app. Replacing it installs ${version?.let { "KaSH $it" } ?: "this KaSH"} there instead, " +
            "then opens it from there. Your services, their sign-ins and your settings are kept."
    override val notNow = "Not now"
    override val installingTitle = "Installing KaSH"
    override fun installingBody(app: String) = "Copying KaSH to $app…"
    override val installFailedTitle = "Could not install KaSH"
    override fun installNotKash(path: String) = "$path is not a copy of KaSH: move it away, then install KaSH."
    override fun installRunning(path: String) = "A KaSH runs from $path: quit it, then install this one."
    override fun installCopyFailed(path: String, detail: String) = "KaSH could not be copied to $path: $detail"
    override fun installedIn(app: String) = "Installed in $app."
    override fun notInstalled(running: String) = "This KaSH runs from $running and is not installed: it does not update itself and is not in the applications menu."
    override val installKash = "Install KaSH…"
    override val replaceKash = "Replace the installed KaSH…"
    override val uninstallKash = "Uninstall KaSH…"
    override val uninstallTitle = "Uninstall KaSH?"
    override fun uninstallBody(app: String, data: String?) =
        "KaSH quits, then $app and its entry in the applications menu are removed. Your services, their sign-ins and your settings stay${data?.let { " in $it" }.orEmpty()}."
    override val uninstallConfirm = "Uninstall"
    override fun uninstallRunning(path: String) = "Another KaSH runs from $path: quit it, then uninstall KaSH."

    // English puts a plural on everything but one: "0 services", "1 service".
    private fun s(count: Int) = if (count != 1) "s" else ""
}

/** The strings of [language]: French when the system is in French, English otherwise. */
fun stringsOf(language: Language): Strings = when (language) {
    Language.FRENCH -> French
    Language.ENGLISH -> English
    Language.SYSTEM -> if (Locale.getDefault().language == "fr") French else English
}

val LocalStrings = staticCompositionLocalOf<Strings> { English }

/** The strings of the current language. */
val strings: Strings
    @Composable get() = LocalStrings.current
