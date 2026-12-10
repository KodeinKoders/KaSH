package app.kash

import androidx.compose.runtime.collectAsState
import app.kash.core.UpdateAction
import app.kash.core.UpdateCheck
import app.kash.core.UpdateState
import app.kash.core.UpdateUnavailable
import app.kash.ui.FieldLabel
import app.kash.update.UpdateControls
import app.kash.update.canCheck
import app.kash.update.label
import app.kash.update.updateStatus
import app.kash.ui.reorderable
import app.kash.ui.UiScaled
import app.kash.ui.ReorderState
import app.kash.core.ServiceOrder
import androidx.compose.runtime.key
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.rememberWindowState
import app.kash.core.DockBadge
import app.kash.core.IconSize
import app.kash.core.InboxSort
import app.kash.core.Language
import app.kash.core.NotificationDuration
import app.kash.core.NotificationStyle
import app.kash.core.Priorities
import app.kash.core.RailSide
import app.kash.core.Service
import app.kash.core.ServiceId
import app.kash.core.Settings
import app.kash.core.SettingsDraft
import app.kash.core.ThemeMode
import app.kash.core.UnreadCount
import app.kash.core.UiScales
import app.kash.core.Zoom
import app.kash.platform.LoginItemStatus
import app.kash.platform.NotificationAlertStyle
import app.kash.platform.NotificationAuthorization
import app.kash.platform.desktopIntegration
import app.kash.ui.Hint
import app.kash.ui.QuietHoursEditor
import app.kash.ui.IconOnlyButton
import app.kash.ui.Kash
import app.kash.ui.LocalAwtWindow
import app.kash.ui.KashIcon
import app.kash.ui.KashIcons
import app.kash.ui.SectionTitle
import app.kash.ui.Strings
import app.kash.ui.UnreadBadge
import app.kash.ui.hoverBackground
import app.kash.ui.strings
import org.jetbrains.jewel.ui.component.CheckboxRow
import org.jetbrains.jewel.ui.component.DefaultButton
import org.jetbrains.jewel.ui.component.ListComboBox
import org.jetbrains.jewel.ui.component.OutlinedButton
import org.jetbrains.jewel.ui.component.RadioButtonRow
import org.jetbrains.jewel.ui.component.SegmentedControl
import org.jetbrains.jewel.ui.component.SegmentedControlButtonData
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.TextField
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer
import org.jetbrains.jewel.window.DecoratedWindow
import app.kash.ui.KashTitleBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The pages of Settings. */
enum class SettingsPage { GENERAL, APPEARANCE, NOTIFICATIONS, INBOX, SERVICES, PLUGINS }

/** The title of [page], and the texts of its settings, which the search of the navigation looks into. */
private fun Strings.page(page: SettingsPage): Pair<String, List<String>> = when (page) {
    SettingsPage.GENERAL -> general to listOf(
        startup, launchAtLogin, language, interfaceLanguage, updates, checkNow, checkForUpdates, hourly, daily, weekly, manually, whenUpdateFound,
        notifyUpdate, downloadUpdate, installOnQuit, restartToUpdate,
    )
    SettingsPage.APPEARANCE -> appearance to listOf(theme, light, dark, system, textSize, defaultZoom, sidebar, iconSize, position, showLabels, showBadges)
    SettingsPage.NOTIFICATIONS -> notifications to listOf(
        alerts, desktopNotifications, playSound, notificationStyle, kashNotifications, systemNotifications, sendTestNotification,
        notificationDuration, temporaryNotifications, permanentNotifications,
        quietHours, quietHoursHint, addQuietRange, priorityContacts, priorityContactsHint, dockBadge, dockTotal, dockDot, dockNone, doNotDisturb,
    )
    SettingsPage.INBOX -> inboxTab to listOf(display, defaultSort, openInboxOnLaunch, showApproximateTimes, content, skipMuted, directOnly)
    SettingsPage.SERVICES -> services to listOf(enabled, edit, resetCache, eraseData, delete, addService)
    SettingsPage.PLUGINS -> plugins to listOf(pluginsHint, installZip, installFolder, installAddress, watch, uninstall)
}

/**
 * The settings window. What it changes is a draft until Apply or OK; the actions of a service's menu (reset the cache, erase, delete) are done
 * at once, after their confirmation.
 */
@Composable
fun SettingsWindow(model: KashModel, notifier: Notifier, icons: ServiceIcons, updates: UpdateControls, onClose: () -> Unit) {
    val title = strings.settings
    DecoratedWindow(onCloseRequest = onClose, state = rememberWindowState(size = DpSize(960.dp, 720.dp)), title = title, icon = remember { AppIcon.painter() }) {
        // The size of the text that Settings › Appearance gives, inside the window (UiScaled).
        UiScaled {
            KashTitleBar { Text(title, fontWeight = FontWeight.Medium, modifier = Modifier.align(Alignment.CenterHorizontally)) }
            CompositionLocalProvider(LocalAwtWindow provides window) {
                SettingsContent(model, notifier, icons, updates, onClose)
            }
        }
    }
}

@Composable
private fun SettingsContent(model: KashModel, notifier: Notifier, icons: ServiceIcons, updates: UpdateControls, onClose: () -> Unit) {
    var page by remember { mutableStateOf(model.settingsPage ?: SettingsPage.APPEARANCE) }
    // A page that is asked while Settings is open (a plugin's update notification): it goes to it once.
    LaunchedEffect(model.settingsPage) {
        model.settingsPage?.let { page = it }
        model.settingsPage = null
    }
    // The draft, made from [base]: what changes elsewhere while Settings is open (the rail's Do Not Disturb, the title bar's theme, the Unread
    // tab's sort) goes into it (SettingsDraft.rebase), so that Apply writes what was changed here, and does not undo the rest.
    var base by remember { mutableStateOf(model.settings) }
    var draft by remember { mutableStateOf(model.settings) }
    LaunchedEffect(model.settings) {
        if (model.settings != base) {
            draft = SettingsDraft.rebase(draft, base, model.settings)
            base = model.settings
        }
    }
    // The services' draft: only what was done here, their order once a row was moved (the model's until then) and the switches that were
    // toggled, over the services as they are now (one may be moved, disabled or edited elsewhere meanwhile).
    var order by remember { mutableStateOf<List<ServiceId>?>(null) }
    var enabled by remember { mutableStateOf(emptyMap<ServiceId, Boolean>()) }
    val services = (order?.let { ids -> ids.mapNotNull(model::service) + model.services.filter { it.id !in ids } } ?: model.services)
        .map { service -> enabled[service.id]?.let { service.copy(enabled = it) } ?: service }
    val dirty = draft != model.settings || services != model.services
    val apply = {
        // SMAppService answers synchronously: off Swing's thread, and not cancelled when Settings closes (OK).
        if (draft.launchAtLogin != model.settings.launchAtLogin && desktopIntegration.installedApplication) {
            val launchAtLogin = draft.launchAtLogin
            kotlin.concurrent.thread(isDaemon = true, name = "KaSH-login-item") { desktopIntegration.loginItem.set(launchAtLogin) }
        }
        model.updateSettings { current -> SettingsDraft.rebase(draft, base, current) }
        model.applyServices(order, enabled)
        order = null
        enabled = emptyMap()
    }
    val query = rememberTextFieldState()
    val q = query.text.toString().trim().lowercase()
    val s = strings

    Column(Modifier.fillMaxSize().background(Kash.colors.panel)) {
        Row(Modifier.weight(1f)) {
            Column(
                Modifier.width(220.dp).fillMaxHeight().background(Kash.colors.panel).padding(horizontal = 8.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                TextField(
                    state = query,
                    modifier = Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, bottom = 8.dp).semantics { contentDescription = s.searchSetting },
                    placeholder = { Text(s.search, color = Kash.colors.faint) },
                    leadingIcon = { KashIcon(KashIcons.Search, Kash.colors.muted, Modifier.padding(end = 6.dp), size = 14.dp) },
                )
                for (p in SettingsPage.entries) {
                    val (name, texts) = s.page(p)
                    if (q.isNotEmpty() && (listOf(name) + texts).none { it.lowercase().contains(q) }) continue
                    val shape = RoundedCornerShape(4.dp)
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 30.dp)
                            .background(if (p == page) Kash.colors.selection else androidx.compose.ui.graphics.Color.Transparent, shape)
                            .hoverBackground(Kash.colors.hover, shape)
                            .clickable { page = p }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { Text(name, fontWeight = if (p == page) FontWeight.Medium else FontWeight.Normal) }
                }
                // At the bottom of the column, discreet: the About window, as the application menu's About item opens it.
                Spacer(Modifier.weight(1f))
                val aboutShape = RoundedCornerShape(4.dp)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 26.dp)
                        .hoverBackground(Kash.colors.hover, aboutShape)
                        .clickable(role = Role.Button) { model.aboutOpen = true }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    KashIcon(KashIcons.Info, Kash.colors.faint, size = 14.dp)
                    Text(s.aboutTitle(APP_NAME), color = Kash.colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(Kash.colors.separator))
            Column(Modifier.weight(1f).fillMaxHeight().background(Kash.colors.background)) {
                Text(s.page(page).first, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 16.dp))
                VerticallyScrollableContainer(Modifier.weight(1f), scrollState = rememberScrollState()) {
                    Column(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                        when (page) {
                            SettingsPage.GENERAL -> GeneralPage(draft, updates) { draft = it }
                            SettingsPage.APPEARANCE -> AppearancePage(draft, services, model, icons) { draft = it }
                            SettingsPage.NOTIFICATIONS -> NotificationsPage(draft, notifier, model, icons) { draft = it }
                            SettingsPage.INBOX -> InboxPage(draft) { draft = it }
                            SettingsPage.PLUGINS -> PluginsPage(model, icons)
                            SettingsPage.SERVICES -> ServicesPage(
                                services, model, icons,
                                onToggle = { id, on -> enabled = enabled + (id to on) },
                                onMove = { id, neighbor -> order = ServiceOrder.moveNextTo(services.map { it.id }, id, neighbor) },
                            )
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Kash.colors.separator))
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            OutlinedButton(onClick = onClose) { Text(s.cancel) }
            OutlinedButton(onClick = apply, enabled = dirty) { Text(s.apply) }
            DefaultButton(onClick = { if (dirty) apply(); onClose() }) { Text(s.ok) }
        }
    }
}

@Composable
private fun <T> Segments(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onPick: (T) -> Unit) {
    SegmentedControl(options.map { (value, label) -> SegmentedControlButtonData(value == selected, { Text(label) }, { onPick(value) }) }, enabled = enabled)
}

@Composable
private fun LabeledRow(label: String, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, modifier = Modifier.width(160.dp))
        content()
    }
}

@Composable
private fun GeneralPage(draft: Settings, updates: UpdateControls, onChange: (Settings) -> Unit) {
    // Read off Swing's thread (SMAppService answers synchronously), again every 2 s while the page is shown: the user may approve it meanwhile.
    val installed = desktopIntegration.installedApplication
    val loginItemStatus by produceState<LoginItemStatus?>(null) {
        if (!installed) return@produceState
        while (true) {
            value = withContext(Dispatchers.IO) { desktopIntegration.loginItem.status() }
            delay(2_000)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.startup)
        CheckboxRow(strings.launchAtLogin, draft.launchAtLogin, { onChange(draft.copy(launchAtLogin = it)) }, enabled = installed)
        when {
            !installed -> Hint(strings.launchAtLoginUnavailable, Modifier.padding(start = 24.dp))
            loginItemStatus == LoginItemStatus.REQUIRES_APPROVAL -> Hint(strings.launchAtLoginApproval, Modifier.padding(start = 24.dp))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.language)
        LabeledRow(strings.interfaceLanguage) {
            val languages = listOf(Language.SYSTEM to strings.systemLanguage, Language.FRENCH to "Français", Language.ENGLISH to "English")
            ListComboBox(
                items = languages.map { it.second },
                selectedIndex = languages.indexOfFirst { it.first == draft.language },
                onSelectedItemChange = { onChange(draft.copy(language = languages[it].first)) },
                modifier = Modifier.width(200.dp),
            )
        }
    }
    UpdatesSection(draft, updates, onChange)
    // On Linux: where this copy is installed, and the buttons that install or uninstall it.
    InstallationSection(LocalInstall.current)
}

/**
 * Settings › General › Updates (the design's section, with KaTTY's settings: its "check automatically" is the frequency, Manually being off): the
 * version that runs, where its updates are (with what can be done at once: look now, download what was found, restart on what is ready, read its
 * notes), how often they are looked for and what is done with what is found, in the draft. What the organization imposes is shown and grayed out.
 */
@Composable
internal fun UpdatesSection(draft: Settings, updates: UpdateControls, onChange: (Settings) -> Unit) {
    val s = strings
    val state = updates.state.collectAsState().value
    // The managed preferences are read again for a new state or new settings, not at every frame.
    val policy = remember(draft, state) { updates.policy() }
    val unavailable = state as? UpdateState.Unavailable
    val off = unavailable?.reason == UpdateUnavailable.DISABLED_BY_ADMIN
    val check = if (policy.checkManaged) policy.check else draft.updateCheck
    val action = if (policy.actionManaged) policy.action else draft.updateAction
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(s.updates)
        Text(updateStatus(s, state, action))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when (state) {
                is UpdateState.Available -> DefaultButton(onClick = updates.onDownload) { Text(s.downloadNow) }
                is UpdateState.Ready -> DefaultButton(onClick = updates.onRestart) { Text(s.restartToUpdate) }
                else -> Unit
            }
            if (unavailable == null || unavailable.reason != UpdateUnavailable.NOT_PACKAGED && !off) {
                OutlinedButton(onClick = updates.onCheck, enabled = canCheck(state)) { Text(s.checkNow) }
            }
            val notes = when (state) {
                is UpdateState.Available -> state.manifest.notes
                is UpdateState.Ready -> state.notes
                is UpdateState.Unavailable -> state.releases
                else -> null
            }
            notes?.let { uri -> OutlinedButton(onClick = { updates.onOpen(uri) }) { Text(if (state is UpdateState.Unavailable) s.releasesPage else s.releaseNotes) } }
            Text(s.aboutVersion(updates.current), color = Kash.colors.muted)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FieldLabel(s.checkForUpdates)
            Segments(UpdateCheck.entries.map { it to it.label(s) }, check, enabled = !policy.checkManaged && !off) { onChange(draft.copy(updateCheck = it)) }
            Hint(if (policy.checkManaged) s.setByOrganization else s.updateCheckHint)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FieldLabel(s.whenUpdateFound)
            Segments(UpdateAction.entries.map { it to it.label(s) }, action, enabled = !policy.actionManaged && !off) { onChange(draft.copy(updateAction = it)) }
            Hint(if (policy.actionManaged) s.setByOrganization else s.updateActionHint)
        }
    }
}

@Composable
private fun AppearancePage(draft: Settings, services: List<Service>, model: KashModel, icons: ServiceIcons, onChange: (Settings) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.theme)
        Segments(
            listOf(ThemeMode.LIGHT to strings.light, ThemeMode.DARK to strings.dark, ThemeMode.SYSTEM to strings.system),
            draft.theme,
        ) { onChange(draft.copy(theme = it)) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.textSize)
        // KaSH's windows (UiScaled), as KaTTY's; then the services' pages that have no zoom of their own (Zoom).
        LabeledRow(strings.textSize) {
            val sizes = UiScales.LEVELS
            ListComboBox(
                items = sizes.map { "$it %" },
                selectedIndex = sizes.indexOf(UiScales.nearest(draft.uiScale)),
                onSelectedItemChange = { onChange(draft.copy(uiScale = sizes[it])) },
                modifier = Modifier.width(120.dp),
            )
        }
        Hint(strings.textSizeHint)
        LabeledRow(strings.defaultZoom) {
            val zooms = Zoom.LEVELS
            ListComboBox(
                items = zooms.map { "$it %" },
                selectedIndex = zooms.indexOf(Zoom.nearest(draft.defaultZoom)),
                onSelectedItemChange = { onChange(draft.copy(defaultZoom = zooms[it])) },
                modifier = Modifier.width(120.dp),
            )
        }
        Hint(strings.defaultZoomHint)
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.sidebar)
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LabeledRow(strings.iconSize) {
                    Segments(listOf(IconSize.SMALL to strings.small, IconSize.MEDIUM to strings.medium, IconSize.LARGE to strings.large), draft.iconSize) {
                        onChange(draft.copy(iconSize = it))
                    }
                }
                LabeledRow(strings.position) {
                    val sides = listOf(RailSide.LEFT to strings.left, RailSide.RIGHT to strings.right, RailSide.TOP to strings.top, RailSide.BOTTOM to strings.bottom)
                    ListComboBox(
                        items = sides.map { it.second },
                        selectedIndex = sides.indexOfFirst { it.first == draft.railSide },
                        onSelectedItemChange = { onChange(draft.copy(railSide = sides[it].first)) },
                        modifier = Modifier.width(160.dp),
                    )
                }
                CheckboxRow(strings.showLabels, draft.showLabels, { onChange(draft.copy(showLabels = it)) })
                CheckboxRow(strings.showBadges, draft.showBadges, { onChange(draft.copy(showBadges = it)) })
            }
            RailPreview(draft, services.filter { it.enabled }.take(3), model, icons)
        }
    }
}

/** The rail as the draft would draw it, with the first services and their badges. */
@Composable
private fun RailPreview(draft: Settings, services: List<Service>, model: KashModel, icons: ServiceIcons) {
    val metrics = RailMetrics.of(draft.iconSize)
    val badges = app.kash.core.Inbox.badges(services, model.unread, draft)
    val horizontal = draft.railSide == RailSide.TOP || draft.railSide == RailSide.BOTTOM
    val tiles: @Composable () -> Unit = {
        for (service in services) {
            Box(Modifier.padding(if (horizontal) 6.dp else 4.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ServiceTile(service, icons, metrics.tile)
                    if (draft.showLabels && service.label.isNotBlank()) Text(service.label, fontSize = 10.sp, color = Kash.colors.muted, maxLines = 1)
                }
                val count = badges[service.id] ?: 0
                if (count > 0) UnreadBadge(UnreadCount.badge(count), Kash.colors.panel, Modifier.offset(x = metrics.tile - 14.dp, y = (-4).dp))
            }
        }
    }
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(80.dp).height(10.dp).background(Kash.colors.line, RoundedCornerShape(3.dp)))
            repeat(3) { Box(Modifier.width(120.dp).height(28.dp).background(Kash.colors.line, RoundedCornerShape(4.dp))) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(strings.preview, fontSize = 12.sp, color = Kash.colors.muted)
        Box(
            Modifier.size(260.dp, 220.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, Kash.colors.line, RoundedCornerShape(8.dp))
                .background(Kash.colors.background),
        ) {
            val rail: @Composable () -> Unit = {
                if (horizontal) {
                    Row(Modifier.fillMaxWidth().background(Kash.colors.panel).padding(horizontal = 6.dp, vertical = 2.dp)) { tiles() }
                } else {
                    Column(Modifier.width(metrics.rail).fillMaxHeight().background(Kash.colors.panel).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) { tiles() }
                }
            }
            when (draft.railSide) {
                RailSide.LEFT -> Row { rail(); content() }
                RailSide.RIGHT -> Row { Box(Modifier.weight(1f)) { content() }; rail() }
                RailSide.TOP -> Column { rail(); content() }
                RailSide.BOTTOM -> Column { Box(Modifier.weight(1f)) { content() }; rail() }
            }
            if (services.isEmpty()) Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) { Hint(strings.noService, Modifier.padding(16.dp)) }
        }
    }
}

// How often Settings reads KaSH's alert style in macOS's settings again, which the user may change there while it is open.
private const val ALERT_STYLE_POLL_MS = 2_000L

@Composable
private fun NotificationsPage(draft: Settings, notifier: Notifier, model: KashModel, icons: ServiceIcons, onChange: (Settings) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.alerts)
        CheckboxRow(strings.desktopNotifications, draft.notifications, { onChange(draft.copy(notifications = it)) })
        CheckboxRow(strings.playSound, draft.sound, { onChange(draft.copy(sound = it)) })
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.notificationStyle)
        // Without the system's notifications (on macOS, not KaSH.app), the notifications are KaSH's whatever the settings say: that is what is
        // shown.
        val system = desktopIntegration.notifications
        val style = if (system.available) draft.notificationStyle else NotificationStyle.KASH
        // Asked again after each test: macOS asks the user the first time a notification goes to the Notification Center.
        var tests by remember { mutableStateOf(0) }
        val authorization by produceState(NotificationAuthorization.UNAVAILABLE, tests) {
            value = if (system.available) withContext(Dispatchers.IO) { system.authorization() } else NotificationAuthorization.UNAVAILABLE
        }
        RadioButtonRow(strings.kashNotifications, style == NotificationStyle.KASH, { onChange(draft.copy(notificationStyle = NotificationStyle.KASH)) })
        Hint(strings.kashNotificationsHint, Modifier.padding(start = 24.dp))
        RadioButtonRow(
            strings.systemNotifications, style == NotificationStyle.SYSTEM, { onChange(draft.copy(notificationStyle = NotificationStyle.SYSTEM)) },
            enabled = system.available,
        )
        Hint(
            when {
                !system.available -> strings.systemNotificationsUnavailable
                style == NotificationStyle.SYSTEM && authorization == NotificationAuthorization.DENIED -> strings.systemNotificationsDenied
                else -> strings.systemNotificationsHint
            },
            Modifier.padding(start = 24.dp),
        )
        val s = strings
        OutlinedButton(
            onClick = {
                // As the draft says: the user tries a style before applying it.
                notifier.test(draft, s.testNotificationTitle, s.testNotificationBody)
                tests++
            },
            modifier = Modifier.padding(top = 4.dp),
        ) { Text(s.sendTestNotification) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.notificationDuration)
        val system = desktopIntegration.notifications
        val style = if (system.available) draft.notificationStyle else NotificationStyle.KASH
        if (style == NotificationStyle.KASH) {
            for ((value, label) in listOf(NotificationDuration.TEMPORARY to strings.temporaryNotifications, NotificationDuration.PERMANENT to strings.permanentNotifications)) {
                RadioButtonRow(label, draft.notificationDuration == value, { onChange(draft.copy(notificationDuration = value)) })
            }
        } else {
            // The system's to decide (on macOS, KaSH's alert style in its settings), which the user may change there while Settings is open:
            // read again every few seconds.
            val alertStyle by produceState(NotificationAlertStyle.UNAVAILABLE) {
                while (true) {
                    value = withContext(Dispatchers.IO) { system.alertStyle() }
                    delay(ALERT_STYLE_POLL_MS)
                }
            }
            Text(strings.systemDuration(alertStyle))
            Hint(strings.systemDurationHint)
            OutlinedButton(onClick = system::openSettings, modifier = Modifier.padding(top = 4.dp)) { Text(strings.openSystemNotificationSettings) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.quietHours)
        Hint(strings.quietHoursHint)
        QuietHoursEditor(draft.quietHours) { onChange(draft.copy(quietHours = it)) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.priorityContacts)
        Hint(strings.priorityContactsHint)
        // Done at once, not at Apply: these are no settings, as the plugins of Settings › Plugins.
        val priorities = Priorities.of(model.priorities, model.state.services)
        if (priorities.isEmpty()) {
            Text(strings.noPriorityContacts, color = Kash.colors.muted)
        } else {
            for (contact in priorities) {
                val service = model.service(contact.service) ?: continue
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 32.dp).padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    KashIcon(KashIcons.StarFilled, Kash.colors.accent, size = 14.dp)
                    ServiceTile(service, icons, 20.dp)
                    Text(contact.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(service.title, Modifier.weight(1f), color = Kash.colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconOnlyButton(KashIcons.Close, strings.removePriority(contact.name), { model.togglePriority(contact.service, contact.conversation, contact.name) }, size = 24.dp, iconSize = 14.dp)
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.dockBadge)
        for ((value, label) in listOf(DockBadge.TOTAL to strings.dockTotal, DockBadge.DOT to strings.dockDot, DockBadge.NONE to strings.dockNone)) {
            RadioButtonRow(label, draft.dockBadge == value, { onChange(draft.copy(dockBadge = value)) })
        }
    }
}

@Composable
private fun InboxPage(draft: Settings, onChange: (Settings) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.display)
        LabeledRow(strings.defaultSort) {
            Segments(listOf(InboxSort.BY_DATE to strings.byDate, InboxSort.BY_COUNT to strings.byCount, InboxSort.BY_SERVICE to strings.byService), draft.inboxSort) {
                onChange(draft.copy(inboxSort = it))
            }
        }
        CheckboxRow(strings.openInboxOnLaunch, draft.openInboxOnLaunch, { onChange(draft.copy(openInboxOnLaunch = it)) })
        CheckboxRow(strings.showApproximateTimes, draft.showApproximateTimes, { onChange(draft.copy(showApproximateTimes = it)) })
        Hint(strings.showApproximateTimesHint, Modifier.padding(start = 24.dp))
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(strings.content)
        CheckboxRow(strings.skipMuted, draft.skipMuted, { onChange(draft.copy(skipMuted = it)) })
        CheckboxRow(strings.directOnly, draft.directOnly, { onChange(draft.copy(directOnly = it)) })
        Hint(strings.directOnlyHint, Modifier.padding(start = 24.dp))
    }
}

@Composable
private fun ServicesPage(
    services: List<Service>,
    model: KashModel,
    icons: ServiceIcons,
    onToggle: (ServiceId, Boolean) -> Unit,
    onMove: (ServiceId, ServiceId) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(strings.servicesCount(services.size, services.count { it.enabled }), color = Kash.colors.muted, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { model.editing = null; model.addServiceOpen = true }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    KashIcon(KashIcons.Plus, Kash.colors.text, size = 14.dp)
                    Text(strings.addService)
                }
            }
        }
        if (services.isEmpty()) {
            Hint(strings.noService)
            return@Column
        }
        // A row is dragged anywhere to change the services' order; the grip says so.
        val reorder = remember { ReorderState<ServiceId>() }
        val ids = services.map { it.id }
        val shape = RoundedCornerShape(8.dp)
        Column(Modifier.fillMaxWidth().background(Kash.colors.line, shape).border(1.dp, Kash.colors.line, shape), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            for (service in services) {
                // Its own place in the composition, which moves with it: its drag goes on when it takes another row's place.
                key(service.id) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .reorderable(reorder, service.id, vertical = true, spacing = 1.dp, ids = ids, onMove = onMove)
                            .background(Kash.colors.card)
                            .padding(start = 6.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        org.jetbrains.jewel.ui.component.Tooltip({ Text(strings.dragToReorder) }) { KashIcon(KashIcons.Grip, Kash.colors.faint) }
                        ServiceTile(service, icons, 28.dp, if (service.enabled) Modifier else Modifier.alpha(0.45f))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                service.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (service.enabled) Kash.colors.text else Kash.colors.muted,
                            )
                            if (model.cacheReset[service.id] == true) {
                                Text(strings.cacheReset, fontSize = 11.sp, color = Kash.colors.muted)
                            } else {
                                Text(displayAddress(service.url), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Kash.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        CheckboxRow(strings.enabled, service.enabled, { onToggle(service.id, it) })
                        ServiceMenuButton(service, serviceActions(model, service.id), devToolsEnabled = model.loaded[service.id] != null, buttonSize = 30.dp)
                    }
                }
            }
        }
    }
}
