package app.kash

import app.kash.platform.HostSystem
import app.kash.platform.hostSystem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kash.browser.BrowserTab
import app.kash.core.PluginManifest
import app.kash.core.Service
import app.kash.ui.Chip
import app.kash.ui.IconOnlyButton
import app.kash.ui.Kash
import app.kash.ui.KashIcon
import app.kash.ui.KashIcons
import app.kash.ui.MenuAnchor
import app.kash.ui.MenuState
import app.kash.ui.WindowMenu
import app.kash.ui.menuAnchor
import app.kash.ui.strings
import org.jetbrains.jewel.ui.component.MenuScope
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.Tooltip
import org.jetbrains.jewel.ui.component.separator
import java.awt.Component
import java.awt.Dimension
import java.net.URI
import javax.swing.JPanel

/** What the "…" menu of a service does: the same actions as Settings › Services, and the DevTools. */
class ServiceActions(
    /** Installs the new version of the service's plugin (see [KashModel.pluginUpdates]). */
    val onUpdatePlugin: () -> Unit,
    val onBack: () -> Unit,
    val onForward: () -> Unit,
    val onReload: () -> Unit,
    val onToggleMute: () -> Unit,
    val onDisable: () -> Unit,
    val onDevTools: () -> Unit,
    val onEdit: () -> Unit,
    val onResetCache: () -> Unit,
    val onErase: () -> Unit,
    val onDelete: () -> Unit,
    // The zoom of its page, in percent, as it is now, and what changes it.
    val zoom: () -> Int = { 100 },
    val onZoomIn: () -> Unit = {},
    val onZoomOut: () -> Unit = {},
    val onZoomReset: () -> Unit = {},
)

/**
 * What the title bar shows of the selected service, on its left: its tile, its title, its address and its count. The service's header is in the
 * window's title bar, so that its page has the whole height of the window under it.
 */
@Composable
fun ServiceTitle(service: Service, tab: BrowserTab?, unread: Int, icons: ServiceIcons, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ServiceTile(service, icons, 20.dp)
        Text(service.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        Text(
            displayAddress(tab?.url?.collectAsState()?.value ?: service.url),
            fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Kash.colors.muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp),
        )
        if (unread > 0) Chip(strings.unread(unread))
    }
}

/**
 * The buttons of the selected service, on the right of the title bar: Update when its plugin has a new version ([update], [updating] while it is
 * installed), back, forward, reload, mute, and its menu.
 */
@Composable
fun ServiceButtons(service: Service, tab: BrowserTab?, onToggleMute: () -> Unit, actions: ServiceActions, update: PluginManifest?, updating: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (update != null) {
            UpdateButton(strings.pluginUpdateTitle(update.name.of(strings.code), update.version), updating, actions.onUpdatePlugin)
            Box(Modifier.width(4.dp))
        }
        val canGoBack = tab?.canGoBack?.collectAsState()?.value ?: false
        val canGoForward = tab?.canGoForward?.collectAsState()?.value ?: false
        IconOnlyButton(KashIcons.ChevronLeft, strings.back, { tab?.back() }, size = 28.dp, enabled = canGoBack)
        IconOnlyButton(KashIcons.ChevronRight, strings.forward, { tab?.forward() }, size = 28.dp, enabled = canGoForward)
        IconOnlyButton(KashIcons.Refresh, strings.reload, { tab?.reload() }, size = 28.dp, enabled = tab != null)
        IconOnlyButton(
            if (service.muted) KashIcons.BellOff else KashIcons.Bell,
            if (service.muted) strings.unmuteService else strings.muteService,
            onToggleMute,
            size = 28.dp,
            tint = if (service.muted) Kash.colors.text else Kash.colors.muted,
        )
        ServiceMenuButton(service, actions, devToolsEnabled = tab != null, buttonSize = 28.dp)
    }
}

/**
 * The title bar's button that installs a new version, of the selected service's plugin or of KaSH: [description] says which, [label] is its text
 * (Update by default); disabled while [updating].
 */
@Composable
internal fun UpdateButton(description: String, updating: Boolean, onClick: () -> Unit, label: String? = null) {
    val shape = RoundedCornerShape(4.dp)
    Tooltip({ Text(description) }) {
        Row(
            // A minimum height, not a fixed one: its text grows with Settings › Appearance › Text size.
            Modifier.heightIn(min = 24.dp)
                .background(Kash.colors.accent.copy(alpha = if (updating) 0.5f else 1f), shape)
                .clickable(enabled = !updating, onClick = onClick)
                .semantics {
                    contentDescription = description
                    role = Role.Button
                }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            KashIcon(KashIcons.ArrowUp, Color.White, size = 12.dp)
            Text(if (updating) strings.updating else label ?: strings.update, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/**
 * The page of the selected service, on the whole height under the title bar, once Chromium created it (see [BrowserTab.created]: a service just
 * added). One panel for every service ([PageHolder]): going from a service to another changes the page in it.
 */
@Composable
fun ServicePage(tab: BrowserTab?, modifier: Modifier) {
    // Its own tab's: `collectAsState` keeps, for a composition, the value of the tab before (a service just added while another one is shown),
    // whose view would be shown before Chromium created its browser, and stay gray. Its flow's value is read too.
    val created = tab?.created?.collectAsState()?.value == true && tab.created.value
    val holder = remember { PageHolder() }
    // The panel's own background, where no page is shown (SwingPanel's `background` is deprecated since Compose 1.13), set again when the theme changes.
    val background = java.awt.Color(Kash.colors.background.toArgb(), true)
    SwingPanel(
        factory = { holder },
        modifier = modifier,
        update = {
            it.background = background
            it.show(tab?.takeIf { created }?.component)
        },
    )
}

/**
 * The panel of the selected service's page: the page keeps running when it is removed, and is added again when its service is selected.
 *
 * A page is given its size before it is added, the one of the page before: added to a panel that has none yet (a new panel for each service, as
 * it was), a page was resized to nothing and back, and Chromium laid it out again and waited for a new frame of it, while it showed nothing.
 */
internal class PageHolder : JPanel(null) {
    private var page: Component? = null
    private var lastSize: Dimension? = null

    /** Shows [next] in place of the page before (null: none). */
    fun show(next: Component?) {
        if (next == page) return
        page?.let(::remove)
        page = next
        if (next != null) {
            val size = pageSize()
            size?.let { next.setBounds(0, 0, it.width, it.height) }
            add(next)
            // Again once it is in the window, on Windows: JCEF's view gives Chromium its size in the screen's pixels, with the scale that it reads
            // when it is added (addNotify), 1 until then. Given only before, a page shown for the first time had half its size at 200 % (measured:
            // its window was the panel's size in pixels, not in points). macOS's view has no such scale.
            if (hostSystem != HostSystem.MACOS) size?.let { next.setBounds(0, 0, it.width, it.height) }
        }
        revalidate()
        repaint()
    }

    override fun doLayout() {
        val size = pageSize() ?: return
        page?.takeIf { it.width != size.width || it.height != size.height }?.setBounds(0, 0, size.width, size.height)
    }

    // The panel's size, or its last one while it has none (the Unread tab is shown).
    private fun pageSize(): Dimension? = if (width > 0 && height > 0) Dimension(width, height).also { lastSize = it } else lastSize
}

/** The "…" button of a service and its menu. */
@Composable
fun ServiceMenuButton(service: Service, actions: ServiceActions, devToolsEnabled: Boolean, buttonSize: androidx.compose.ui.unit.Dp = 32.dp) {
    val menu = remember { MenuState() }
    val anchor = remember { MenuAnchor() }
    Box(Modifier.menuAnchor(anchor)) {
        // Its tooltip says "More options"; a screen reader says whose they are, since every service has one.
        IconOnlyButton(KashIcons.More, strings.moreOptions, menu::toggle, size = buttonSize, active = menu.open, description = strings.actionsFor(service.title))
    }
    if (menu.open) {
        // Wide enough for the longest item in French ("Effacer toutes les données…").
        WindowMenu(anchor, width = 260.dp, alignEnd = true, onDismiss = menu::dismiss) {
            serviceMenu(service, actions, devToolsEnabled, menu::dismiss)
        }
    }
}

/** The items of a service's menu, which [close] closes. */
fun MenuScope.serviceMenu(service: Service, actions: ServiceActions, devToolsEnabled: Boolean, close: () -> Unit) {
    serviceActionsItems(service, actions, devToolsEnabled, close)
    separator()
    selectableItem(selected = false, onClick = { close(); actions.onDelete() }) { MenuRow(KashIcons.Trash, StringsKey.Delete, destructive = true) }
}

/**
 * The items that a service's "…" menu and its context menu share, which [close] closes: the zoom of its page, its DevTools ([devToolsEnabled]:
 * its page is loaded), editing it, emptying its cache and erasing its data. Once for both: a new item or shortcut could miss one of them.
 */
private fun MenuScope.serviceActionsItems(service: Service, actions: ServiceActions, devToolsEnabled: Boolean, close: () -> Unit) {
    // The zoom of its page: one step up or down, and back to the default of Settings, which says the zoom that it has now.
    selectableItem(selected = false, onClick = { close(); actions.onZoomIn() }) { MenuRow(KashIcons.Plus, StringsKey.ZoomIn, shortcut = ZOOM_IN_SHORTCUT) }
    selectableItem(selected = false, onClick = { close(); actions.onZoomOut() }) { MenuRow(KashIcons.Minus, StringsKey.ZoomOut, shortcut = ZOOM_OUT_SHORTCUT) }
    selectableItem(selected = false, onClick = { close(); actions.onZoomReset() }, enabled = service.zoom != null) {
        MenuRow(KashIcons.Search, StringsKey.ZoomReset, argument = actions.zoom().toString(), enabled = service.zoom != null)
    }
    separator()
    selectableItem(selected = false, onClick = { close(); actions.onDevTools() }, enabled = devToolsEnabled) {
        MenuRow(KashIcons.Code, StringsKey.DevTools, enabled = devToolsEnabled, shortcut = DEV_TOOLS_SHORTCUT)
    }
    selectableItem(selected = false, onClick = { close(); actions.onEdit() }) { MenuRow(KashIcons.Pencil, StringsKey.Edit) }
    selectableItem(selected = false, onClick = { close(); actions.onResetCache() }) { MenuRow(KashIcons.Refresh, StringsKey.ResetCache) }
    selectableItem(selected = false, onClick = { close(); actions.onErase() }) { MenuRow(KashIcons.Eraser, StringsKey.Erase) }
}

/**
 * The items of a service's context menu (a right click on its tile in the rail), which [close] closes: updating its plugin when it has a new
 * version ([update]), what its header's buttons do on its page ([tab], null while it is not loaded), muting it, what its "…" menu does, and
 * disabling it.
 */
fun MenuScope.serviceContextMenu(service: Service, tab: BrowserTab?, actions: ServiceActions, update: PluginManifest?, close: () -> Unit) {
    if (update != null) {
        selectableItem(selected = false, onClick = { close(); actions.onUpdatePlugin() }) {
            MenuRow(KashIcons.ArrowUp, StringsKey.UpdatePlugin, argument = update.version)
        }
        separator()
    }
    // Read when the menu opens: what the page can do then.
    val canGoBack = tab?.canGoBack?.value == true
    val canGoForward = tab?.canGoForward?.value == true
    selectableItem(selected = false, onClick = { close(); actions.onBack() }, enabled = canGoBack) {
        MenuRow(KashIcons.ChevronLeft, StringsKey.Back, enabled = canGoBack, shortcut = BACK_SHORTCUT)
    }
    selectableItem(selected = false, onClick = { close(); actions.onForward() }, enabled = canGoForward) {
        MenuRow(KashIcons.ChevronRight, StringsKey.Forward, enabled = canGoForward, shortcut = FORWARD_SHORTCUT)
    }
    selectableItem(selected = false, onClick = { close(); actions.onReload() }, enabled = tab != null) {
        MenuRow(KashIcons.Refresh, StringsKey.Reload, enabled = tab != null, shortcut = RELOAD_SHORTCUT)
    }
    separator()
    selectableItem(selected = false, onClick = { close(); actions.onToggleMute() }) {
        if (service.muted) MenuRow(KashIcons.Bell, StringsKey.Unmute) else MenuRow(KashIcons.BellOff, StringsKey.Mute)
    }
    separator()
    serviceActionsItems(service, actions, devToolsEnabled = tab != null, close)
    separator()
    selectableItem(selected = false, onClick = { close(); actions.onDisable() }) { MenuRow(KashIcons.Close, StringsKey.Disable) }
    selectableItem(selected = false, onClick = { close(); actions.onDelete() }) { MenuRow(KashIcons.Trash, StringsKey.Delete, destructive = true) }
}

/** The shortcuts of the menus' actions, as their rows show them: those that [windowShortcutOf] and a page's `BrowserShortcut` read. */
val ZOOM_IN_SHORTCUT = shortcutLabel(mac = "⌘+", windows = "Ctrl++")
val ZOOM_OUT_SHORTCUT = shortcutLabel(mac = "⌘−", windows = "Ctrl+−")
val RELOAD_SHORTCUT = shortcutLabel(mac = "⌘R", windows = "Ctrl+R")
val BACK_SHORTCUT = shortcutLabel(mac = "⌘[", windows = "Alt+←")
val FORWARD_SHORTCUT = shortcutLabel(mac = "⌘]", windows = "Alt+→")
val DEV_TOOLS_SHORTCUT = shortcutLabel(mac = "⌥⌘I", windows = "F12")

/** Which text of [strings] a menu row shows: the items are built outside a composition, their text inside. */
enum class StringsKey { UpdatePlugin, Back, Forward, Reload, Mute, Unmute, DevTools, Edit, ResetCache, Erase, Disable, Delete, OpenConversation, MarkRead, MarkReadByOpening, MarkPriority, UnmarkPriority, ZoomIn, ZoomOut, ZoomReset }

/** A row of a menu: its icon, its text, and the shortcut of its action ([shortcut]) at its end, when it has one. */
@Composable
internal fun MenuRow(icon: ImageVector, key: StringsKey, destructive: Boolean = false, argument: String = "", enabled: Boolean = true, shortcut: String? = null) {
    val text = when (key) {
        StringsKey.UpdatePlugin -> strings.updatePlugin(argument)
        StringsKey.ZoomIn -> strings.zoomIn
        StringsKey.ZoomOut -> strings.zoomOut
        StringsKey.ZoomReset -> strings.zoomReset(argument)
        StringsKey.Back -> strings.back
        StringsKey.Forward -> strings.forward
        StringsKey.Reload -> strings.reload
        StringsKey.Mute -> strings.muteNotifications
        StringsKey.Unmute -> strings.unmuteNotifications
        StringsKey.Disable -> strings.disableService
        StringsKey.DevTools -> strings.devTools
        StringsKey.Edit -> strings.edit
        StringsKey.ResetCache -> strings.resetCache
        StringsKey.Erase -> strings.eraseData
        StringsKey.Delete -> strings.delete
        StringsKey.OpenConversation -> strings.openConversation
        StringsKey.MarkRead -> strings.markRead
        StringsKey.MarkReadByOpening -> strings.markReadByOpening
        StringsKey.MarkPriority -> strings.markPriority
        StringsKey.UnmarkPriority -> strings.unmarkPriority
    }
    // Its own color, which Jewel's item does not gray out when it is disabled: KaSH does.
    val color: Color = when {
        !enabled -> Kash.colors.faint
        destructive -> Kash.colors.error
        else -> Kash.colors.text
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        KashIcon(icon, if (!enabled) Kash.colors.faint else if (destructive) Kash.colors.error else Kash.colors.muted)
        // On one line: a row is one line high, and a second line was cut off ("Effacer toutes les").
        Text(text, Modifier.weight(1f), color = color, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        // As macOS's menus: the shortcut at the right, fainter than the text.
        if (shortcut != null) Text(shortcut, color = if (enabled) Kash.colors.muted else Kash.colors.faint, maxLines = 1, softWrap = false)
    }
}

/** An address without its scheme and its trailing slash, as the header shows it: `web.whatsapp.com`. */
fun displayAddress(url: String): String {
    val uri = runCatching { URI(url) }.getOrNull() ?: return url
    val host = uri.host ?: return url
    val path = uri.rawPath.orEmpty().trimEnd('/')
    return host + path
}
