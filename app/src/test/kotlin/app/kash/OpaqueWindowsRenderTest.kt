@file:OptIn(ExperimentalTestApi::class)

package app.kash

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.kash.core.ConversationKind
import app.kash.core.KashDirectories
import app.kash.core.PluginRegistry
import app.kash.core.ProfileId
import app.kash.core.SearchEntry
import app.kash.core.Service
import app.kash.core.ServiceId
import app.kash.ui.KashTheme
import app.kash.ui.LocalTransparentWindow
import app.kash.ui.MenuFrame
import app.kash.ui.TooltipContent
import app.kash.ui.UiScaled
import org.jetbrains.jewel.ui.component.DefaultMenuController
import org.jetbrains.jewel.ui.component.LocalMenuController
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * KaSH's windows of their own when windows cannot be transparent (Windows without DirectX): what they show fills them, with nothing of the
 * window's background left (it is opaque black there). Each one is drawn over magenta, at the size that its window would have.
 */
class OpaqueWindowsRenderTest {
    private val whatsApp = Service(ServiceId("w"), "whatsapp", name = "WhatsApp", url = "https://web.whatsapp.com/", profile = ProfileId.random())
    private val icons = ServiceIcons(KashDirectories(Files.createTempDirectory("kash-opaque"))) { PluginRegistry(emptyList()) }

    @Test
    fun theMenusTheTooltipsTheSearchAndTheNotificationsFillTheirWindows() {
        for (dark in listOf(false, true)) {
            runComposeUiTest {
                setContent {
                    KashTheme(dark) {
                        UiScaled {
                            CompositionLocalProvider(LocalTransparentWindow provides false) {
                                Column(Modifier.background(Color.Gray).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    // Sized by their content, as their windows are.
                                    Box(Modifier.testTag("menu").background(MAGENTA)) {
                                        CompositionLocalProvider(LocalMenuController provides DefaultMenuController(onDismissRequest = { true })) {
                                            MenuFrame(260.dp) { serviceMenu(whatsApp, ServiceActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}), devToolsEnabled = true) {} }
                                        }
                                    }
                                    Box(Modifier.testTag("tooltip").background(MAGENTA)) { TooltipContent("WhatsApp", "Ctrl+1") }
                                    // Two notifications in their window's height, and the search in its card's size.
                                    Box(Modifier.testTag("toasts").size(360.dp, 152.dp).background(MAGENTA)) {
                                        ToastContent(
                                            listOf(Toast("w|laila", whatsApp, "Laila", "À tout à l'heure", 1), Toast("w|bruno", whatsApp, "Bruno", "D'accord", 1)),
                                            icons, { 1 }, {}, {},
                                        )
                                    }
                                    Box(Modifier.testTag("search").size(640.dp, 517.dp).background(MAGENTA)) {
                                        SearchContent(listOf(SearchEntry(whatsApp, "laila", "Laila", ConversationKind.DIRECT, 2)), icons, {}, {})
                                    }
                                }
                            }
                        }
                    }
                }
                for (tag in listOf("menu", "tooltip", "toasts", "search")) {
                    val image = onNodeWithTag(tag).captureToImage().toAwtImage()
                    val magenta = (0 until image.width).sumOf { x -> (0 until image.height).count { y -> image.getRGB(x, y) == MAGENTA_RGB } }
                    assertEquals(0, magenta, "pixels of $tag's window that it does not draw (dark: $dark)")
                }
                // To look at: build/renders/opaque-windows-light.png, opaque-windows-dark.png.
                File("build/renders").mkdirs()
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("build/renders/opaque-windows-${if (dark) "dark" else "light"}.png"))
            }
        }
    }
}

private val MAGENTA = Color(0xFFFF00FF)
private const val MAGENTA_RGB = 0xFFFF00FF.toInt()
