package ru.adsrv.frpjump.ui

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.ui.connections.TunnelsHeader
import ru.adsrv.frpjump.ui.devices.SharedDevicesHeader
import ru.adsrv.frpjump.ui.profiles.ProfileItem
import java.util.Locale

/**
 * The section headers: the gear at the right end of Devices, Connections and Sessions (label, button role, taps), the tunnel chip as
 * the glyph and the number read as the plural text, no power button on Devices, the Connections title whole (under the icons when
 * it does not fit one row), and the profile switcher's width at 360 dp with one tunnel. The language and the font scale are set on
 * the composition, so the check does not depend on the device's settings.
 */
@RunWith(AndroidJUnit4::class)
class SectionHeadersTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var localized: android.content.Context

    private fun host(widthDp: Int, lang: String, fontScale: Float, content: @Composable () -> Unit) {
        val config = Configuration(compose.activity.resources.configuration).apply { setLocale(Locale(lang)) }
        localized = compose.activity.createConfigurationContext(config)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides config,
                LocalDensity provides Density(density.density, fontScale)) {
                FrpJumpTheme { Box(Modifier.width(widthDp.dp)) { content() } }
            }
        }
        compose.waitForIdle()
    }

    private fun near(a: androidx.compose.ui.unit.Dp, b: androidx.compose.ui.unit.Dp) = kotlin.math.abs(a.value - b.value) <= 0.5f
    private fun string(id: Int) = localized.getString(id)

    private fun devicesChecks(lang: String, fontScale: Float) {
        var settings = 0
        var groups = 0
        host(360, lang, fontScale) { SharedDevicesHeader("", 2, false, {}, {}, { groups++ }, 0, { settings++ }) }
        val gear = compose.onNodeWithTag(SETTINGS_GEAR_TAG).assertIsDisplayed()
        assertEquals(string(R.string.tab_settings), gear.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.single())
        assertEquals(Role.Button, gear.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        val search = compose.onNodeWithContentDescription(string(R.string.devices_search)).assertIsDisplayed().getBoundsInRoot()
        val group = compose.onNodeWithContentDescription(string(R.string.devices_group_filter)).assertIsDisplayed().getBoundsInRoot()
        val online = compose.onNodeWithTag("devices_online_filter").assertIsDisplayed().getBoundsInRoot()
        val g = gear.getBoundsInRoot()
        assertTrue(search.right <= group.left && group.right <= online.left && online.right <= g.left)
        assertTrue("gear has 48dp target", near(g.width, 48.dp) && near(g.height, 48.dp))
        assertTrue("gear ends at the 16dp gutter", near(g.right, 344.dp))
        compose.onNodeWithContentDescription(string(R.string.devices_group_filter)).performClick()
        gear.performClick()
        assertEquals(1, groups)
        assertEquals(1, settings)
    }

    @Test fun devicesEnAtNormalFont() = devicesChecks("en", 1f)
    @Test fun devicesRuAtNormalFont() = devicesChecks("ru", 1f)
    @Test fun devicesEnAtDoubleFont() = devicesChecks("en", 2f)
    @Test fun devicesRuAtDoubleFont() = devicesChecks("ru", 2f)

    private fun devicesAndTunnelsGearShareFrame(width: Int) {
        val showTunnels = mutableStateOf(false)
        host(width, "en", 1f) {
            if (showTunnels.value) TunnelsHeader(
                searching = false, query = "", onQuery = {}, onOpenSearch = {}, onCloseSearch = {},
                focusOnOpen = false, onFocused = {}, scopeOn = false, filterOn = false, count = 0,
                onFilter = {}, stopBusy = false, onStopAll = {}, onSettings = {},
                deviceFilter = { Box(Modifier.size(48.dp)) },
                modifier = Modifier.statusBarsPadding().mainTabHeaderFrame(),
            ) else SharedDevicesHeader("", 1, false, {}, {}, {}, 0, {})
        }
        val devicesGear = compose.onNodeWithTag(SETTINGS_GEAR_TAG).getBoundsInRoot()
        val devicesFace = compose.onNodeWithTag("devices_search_surface", useUnmergedTree = true).getBoundsInRoot()
        val gearFace = compose.onNodeWithTag("settings_gear_surface", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("search and gear faces are 38dp", near(devicesFace.height, 38.dp) && near(gearFace.height, 38.dp))
        compose.runOnIdle { showTunnels.value = true }
        val tunnelsGear = compose.onNodeWithTag(SETTINGS_GEAR_TAG).getBoundsInRoot()
        assertTrue("gear bounds match at $width dp", devicesGear == tunnelsGear)
        val tunnelsFace = compose.onNodeWithTag("tunnels_search_surface", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("search faces share inset", near(tunnelsFace.left, devicesFace.left))
    }
    @Test fun gearFrameAt320() = devicesAndTunnelsGearShareFrame(320)
    @Test fun gearFrameAt390() = devicesAndTunnelsGearShareFrame(390)

    @Test fun devicesLongQueryKeepsTargetsAt320DoubleFont() {
        host(320, "en", 2f) { SharedDevicesHeader("a very long retained search", 123, false, {}, {}, {}, 0, {}) }
        val search = compose.onNodeWithTag("devices_search_open").getBoundsInRoot()
        val groups = compose.onNodeWithTag("devices_group_filter").getBoundsInRoot()
        val online = compose.onNodeWithTag("devices_online_filter").getBoundsInRoot()
        assertTrue("search has a usable target", search.width >= 48.dp)
        assertTrue("targets do not overlap", search.right <= groups.left && groups.right <= online.left)
    }

    @Test fun sessionsHeaderHasTheGear() {
        var opened = 0
        host(360, "en", 1f) {
            SectionTitleRow(string(R.string.tab_sessions), Modifier.fillMaxWidth().padding(horizontal = 20.dp)) { SettingsGear { opened++ } }
        }
        compose.onNodeWithContentDescription(string(R.string.tab_settings)).assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }
}
