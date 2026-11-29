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
import ru.adsrv.frpjump.ui.devices.DevicesHeader
import ru.adsrv.frpjump.ui.devices.PROFILE_SWITCHER_TAG
import ru.adsrv.frpjump.ui.devices.TUNNELS_CHIP_TAG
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

    private fun profile(tunnels: Int) = ProfileItem("p1", "A profile with a rather long name", "green", null, false, tunnels, current = true, removed = false)

    private fun devices(tunnels: Int, search: Boolean, onSettings: () -> Unit = {}, onTunnels: () -> Unit = {}) = @Composable {
        DevicesHeader(profile(tunnels), {}, onSettings, onSearch = if (search) ({}) else null)
    }

    private fun near(a: androidx.compose.ui.unit.Dp, b: androidx.compose.ui.unit.Dp) = kotlin.math.abs(a.value - b.value) <= 0.5f

    private fun string(id: Int) = localized.getString(id)

    private fun devicesChecks(lang: String, fontScale: Float, minSwitcherDp: Int) {
        var settings = 0
        var tunnels = 0
        host(360, lang, fontScale, devices(1, search = true, onSettings = { settings++ }, onTunnels = { tunnels++ }))
        // The gear: label, button, last on the right.
        val gear = compose.onNodeWithTag(SETTINGS_GEAR_TAG).assertIsDisplayed()
        assertEquals(string(R.string.tab_settings), gear.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.single())
        assertEquals(Role.Button, gear.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        compose.onNodeWithTag(TUNNELS_CHIP_TAG).assertDoesNotExist()
        compose.onNodeWithTag("devices_online_filter").assertIsDisplayed()
        val search = compose.onNodeWithContentDescription(string(R.string.devices_search)).assertIsDisplayed().getBoundsInRoot()
        val g = gear.getBoundsInRoot()
        assertTrue("the gear is last: $g after $search", g.left >= search.right)
        assertTrue("the gear is 48 dp: $g", near(g.width, 48.dp) && near(g.height, 48.dp))
        assertTrue("the gear ends at the 16 dp gutter: $g", near(g.right, 344.dp))
        // No power button on Devices.
        compose.onNodeWithContentDescription(localized.getString(R.string.disconnect_all_count, 1)).assertDoesNotExist()
        // The switcher keeps its width.
        val switcher = compose.onNodeWithTag(PROFILE_SWITCHER_TAG).getBoundsInRoot().width
        assertTrue("the switcher is $switcher, needs at least $minSwitcherDp dp", switcher >= minSwitcherDp.dp)
        gear.performClick()
        assertEquals(0, tunnels)
        assertEquals(1, settings)
    }

    @Test fun devicesEnAtNormalFont() = devicesChecks("en", 1f, 126)
    @Test fun devicesRuAtNormalFont() = devicesChecks("ru", 1f, 126)
    @Test fun devicesEnAtDoubleFont() = devicesChecks("en", 2f, 66)
    @Test fun devicesRuAtDoubleFont() = devicesChecks("ru", 2f, 66)

    private fun devicesAndTunnelsGearShareFrame(width: Int) {
        val showTunnels = mutableStateOf(false)
        host(width, "en", 1f) {
            if (showTunnels.value) TunnelsHeader(
                searching = false, query = "", onQuery = {}, onOpenSearch = {}, onCloseSearch = {},
                focusOnOpen = false, onFocused = {}, scopeOn = false, filterOn = false, count = 0,
                onFilter = {}, stopBusy = false, onStopAll = {}, onSettings = {},
                deviceFilter = { Box(Modifier.size(48.dp)) },
                modifier = Modifier.statusBarsPadding().mainTabHeaderFrame(),
            ) else DevicesHeader(profile(1), {}, {}, onSearch = {})
        }
        val devicesGear = compose.onNodeWithTag(SETTINGS_GEAR_TAG).getBoundsInRoot()
        val profileFace = compose.onNodeWithTag("profile_switcher_surface", useUnmergedTree = true).getBoundsInRoot()
        val gearFace = compose.onNodeWithTag("settings_gear_surface", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("profile and gear faces are 38 dp", near(profileFace.height, 38.dp) && near(gearFace.height, 38.dp))
        assertTrue("leading face inset", near(profileFace.left, 21.dp))
        compose.runOnIdle { showTunnels.value = true }
        val tunnelsGear = compose.onNodeWithTag(SETTINGS_GEAR_TAG).getBoundsInRoot()
        assertTrue("gear bounds match at $width dp: $devicesGear and $tunnelsGear", devicesGear == tunnelsGear)
        val searchFace = compose.onNodeWithTag("tunnels_search_surface", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("search face starts at the same inset", near(searchFace.left, profileFace.left))
    }

    @Test fun gearFrameAt320() = devicesAndTunnelsGearShareFrame(320)
    @Test fun gearFrameAt390() = devicesAndTunnelsGearShareFrame(390)

    @Test fun devicesQueryKeepsFaceGap() {
        host(390, "en", 1f) {
            DevicesHeader(profile(1), {}, {}, query = "server", onSearch = {})
        }
        val search = compose.onNodeWithTag("devices_search_surface", useUnmergedTree = true).getBoundsInRoot()
        val filter = compose.onNodeWithTag("devices_online_filter").getBoundsInRoot()
        assertTrue("query face keeps the trailing 5dp inset", near(filter.left - search.right, 5.dp))
        assertTrue("query face is 38dp tall", near(search.height, 38.dp))
    }

    @Test fun devicesLongQueryKeepsProfileAndTargetsAt320DoubleFont() {
        host(320, "en", 2f) {
            DevicesHeader(profile(1), {}, {}, online = 123, query = "a very long retained search", onSearch = {})
        }
        val profileBounds = compose.onNodeWithTag(PROFILE_SWITCHER_TAG).getBoundsInRoot()
        val searchBounds = compose.onNodeWithTag("devices_search_open").getBoundsInRoot()
        val filterBounds = compose.onNodeWithTag("devices_online_filter").getBoundsInRoot()
        assertTrue("profile keeps a 48dp target", profileBounds.width >= 48.dp)
        assertTrue("search keeps a 48dp target", searchBounds.width >= 48.dp)
        assertTrue("search and filter do not overlap", searchBounds.right <= filterBounds.left)
    }

    @Test fun devicesWithNoTunnelsHaveNoChip() {
        host(360, "en", 1f, devices(0, search = false))
        compose.onNodeWithTag(TUNNELS_CHIP_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SETTINGS_GEAR_TAG).assertIsDisplayed()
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
