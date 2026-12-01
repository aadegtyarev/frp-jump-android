package ru.adsrv.frpjump.ui.connections

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.getBoundsInRoot
import org.junit.Assert.assertTrue
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import ru.adsrv.frpjump.connections.Connection
import ru.adsrv.frpjump.connections.DeviceGroup
import ru.adsrv.frpjump.connections.connectionRows
import ru.adsrv.frpjump.connections.groupByDevice
import ru.adsrv.frpjump.devices.DeviceRow
import ru.adsrv.frpjump.ports.PortKind
import ru.adsrv.frpjump.settings.ThemeMode
import ru.adsrv.frpjump.tunnel.Tunnel
import ru.adsrv.frpjump.tunnel.TunnelStatus
import ru.adsrv.frpjump.tunnel.TunnelsState
import ru.adsrv.frpjump.tunnel.VisitorState
import ru.adsrv.frpjump.ui.FrpJumpTheme
import ru.adsrv.frpjump.ui.AppTheme
import java.io.File

/** Actual Tunnels content with synthetic rows; no profile runtime or provider is started. */
class TunnelsLayoutVisualTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val args get() = InstrumentationRegistry.getArguments()

    @org.junit.Before fun orientation() {
        val landscape = args.getString("composerOrientation") == "landscape"
        compose.activityRule.scenario.onActivity { it.requestedOrientation = if (landscape) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        val expected = if (landscape) android.content.res.Configuration.ORIENTATION_LANDSCAPE else android.content.res.Configuration.ORIENTATION_PORTRAIT
        val until = android.os.SystemClock.uptimeMillis() + 5000
        while (compose.activity.resources.configuration.orientation != expected && android.os.SystemClock.uptimeMillis() < until) android.os.SystemClock.sleep(50)
        args.getString("chatLocale")?.let { language ->
            @Suppress("DEPRECATION")
            compose.activity.resources.updateConfiguration(android.content.res.Configuration(compose.activity.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(language)) }, compose.activity.resources.displayMetrics)
        }
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        android.os.SystemClock.sleep(800)
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { image ->
            val suffix = "${args.getString("chatLocale") ?: "en"}-${args.getString("composerOrientation") ?: "portrait"}-font${args.getString("composerFontScale") ?: "1.0"}"
            File(compose.activity.getExternalFilesDir(null), "$name-$suffix.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
    }

    private fun host(multi: Boolean, emptyDevice: Boolean = false) {
        val device = DeviceRow("beelink", online = true, lastSeen = null, disabled = false, label = "красный")
        val connections = listOf(Connection("ssh", "beelink", 22, PortKind.SSH, favorite = true, user = "adegtyarev"), Connection("web", "beelink", 18765, PortKind.WEB, customName = "Макеты"))
        val tunnels = listOf(22, 18765).map { Tunnel("beelink", it, "synthetic-$it", 40000 + it, VisitorState(TunnelStatus.DIRECT)) }
        val rows = connectionRows("work", connections, TunnelsState(tunnels = tunnels))
        val groups = groupByDevice(rows, mapOf("work" to listOf(device)))
        val more = (1..16).map { DeviceGroup(if (multi && it > 8) "home" else "work", "device-${it.toString().padStart(2, '0')}", null, emptyList()) }
        val devices = listOf(DeviceGroup("work", device.name, device, emptyList()), DeviceGroup("work", "archive", null, emptyList())) + more
        val names = if (multi) mapOf("work" to "way.adsrv.ru", "home" to "Дом") else mapOf("work" to "way.adsrv.ru")
        val state = ConnectionsUiState(groups = groups, devices = devices, profileNames = names, loaded = true)
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                val ui = remember { ConnectionUi() }
                val actions = remember { RowActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { false }, {}, {}) }
                Box(Modifier.widthIn(max = 400.dp).fillMaxHeight().background(AppTheme.colors.ground)) {
                    ConnectionsContent(state, emptyList(), emptyMap(), ui, actions, if (emptyDevice) arrayListOf("work", "archive") else null, {}, false, {}, {}, { it() }, {}, {}, {}, {})
                }
            }
        }
    }

    @Test fun singleProfileCardsAndLongDevicePicker() {
        host(false)
        shot("tunnels-layout-single")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Макеты"))
        compose.onNodeWithText("Макеты").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("красный", substring = true))
        compose.onNodeWithContentDescription("красный", substring = true).assertIsDisplayed()
        shot("tunnels-layout-single-scrolled")
        compose.onNodeWithTag("tunnels_devices_filter").performClick()
        compose.onNodeWithTag("tunnels_filter_device_work/beelink").assertIsDisplayed()
        compose.onNodeWithTag("tunnels_filter_done").assertIsDisplayed()
        shot("tunnels-picker-single")
    }

    @Test fun selectedEmptyDeviceUsesCompactCopyAndOneAddAction() {
        host(false, emptyDevice = true)
        compose.onNodeWithText(compose.activity.getString(ru.adsrv.frpjump.R.string.tunnels_device_empty)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(ru.adsrv.frpjump.R.string.tunnels_add_button)).assertIsDisplayed()
        shot("tunnels-layout-empty-device")
    }

    @Test fun focusedSearchUsesFullWidthAndBlurKeepsQuery() {
        host(false)
        val picker = compose.onNodeWithTag("tunnels_devices_filter").getBoundsInRoot()
        val surface = compose.onNodeWithTag("tunnels_devices_filter_surface", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("picker touch target >= 48dp", (picker.bottom - picker.top).value >= 47.5f)
        assertTrue("picker surface 38dp", kotlin.math.abs((surface.bottom - surface.top).value - 38f) < 1f)
        val searchSurface = compose.onNodeWithTag("tunnels_search_surface", useUnmergedTree = true).getBoundsInRoot()
        val searchHeight = (searchSurface.bottom - searchSurface.top).value
        val fontScale = compose.activity.resources.configuration.fontScale
        assertTrue("search surface is at least 38dp", searchHeight >= 37.5f)
        if (fontScale <= 1.01f) {
            assertTrue("search and picker surface heights match at normal font", kotlin.math.abs(searchHeight - (surface.bottom - surface.top).value) < 1f)
        }
        shot("tunnels-search-idle")
        compose.onNodeWithTag(TUNNELS_SEARCH_TAG).performClick()
        compose.onNodeWithTag(TUNNELS_SEARCH_FIELD_TAG).assertIsDisplayed().performTextInput("SSH")
        compose.onNodeWithTag(TUNNELS_SEARCH_CLEAR_TAG).assertIsDisplayed()
        compose.onNodeWithTag("tunnels_devices_filter").assertDoesNotExist()
        compose.onNodeWithTag(TUNNELS_FILTER_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TUNNELS_STOP_ALL_TAG).assertDoesNotExist()
        val edit = compose.onNodeWithTag("tunnels_search_edit").getBoundsInRoot()
        assertTrue("focused search fills the toolbar", (edit.right - edit.left).value >= 310f)
        android.os.SystemClock.sleep(500)
        shot("tunnels-search-focused")
        compose.onNodeWithTag(TUNNELS_SEARCH_FIELD_TAG).performImeAction()
        compose.onNodeWithTag("tunnels_devices_filter").assertIsDisplayed()
        compose.onNodeWithTag(TUNNELS_FILTER_TAG).assertIsDisplayed()
        assertTrue(compose.onNodeWithTag(TUNNELS_SEARCH_TAG).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].single().contains("SSH"))
        shot("tunnels-search-blurred")
        compose.onNodeWithTag(TUNNELS_SEARCH_TAG).performClick()
        compose.onNodeWithTag(TUNNELS_SEARCH_CLEAR_TAG).performClick()
        compose.onNodeWithTag(TUNNELS_SEARCH_FIELD_TAG).assertIsDisplayed()
    }

    @Test fun cloudScopeUsesSharedHeaderAndKeepsFrpFilter() {
        var onlyOn = true
        val hasSavedTunnels = mutableStateOf(false)
        val scope = WbDeviceScope("cloud", "organization", "controller", "WB-1")
        val device = DeviceRow("controller", true, null, false, label = "Boiler", serialNumber = "WB-1")
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                val ui = remember { ConnectionUi() }
                val actions = remember { RowActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { false }, {}, {}) }
                Box(Modifier.widthIn(max = 400.dp).fillMaxHeight().background(AppTheme.colors.ground)) {
                    ConnectionsContent(ConnectionsUiState(loaded = true), emptyList(), emptyMap(), ui, actions,
                        arrayListOf("wb", scope.profile, scope.organization, scope.name, scope.serial), {},
                        onlyOn, { onlyOn = it }, {}, { it() }, {}, {}, {}, {},
                        cloudContent = { _, query, _, _, _ -> androidx.compose.foundation.layout.Column {
                            val saved = ru.adsrv.frpjump.wbcloud.WbSavedTunnel(scope.organization, scope.name, scope.serial, "Boiler", ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH)
                            val web = saved.copy(kind = ru.adsrv.frpjump.wbcloud.WbSavedKind.HOME_UI)
                            val savedTunnels = if (hasSavedTunnels.value) listOf(saved, web) else emptyList()
                            WbScopedContent(scope, device, query, savedTunnels, true, {}, { row ->
                                val ssh = row.item.kind == ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH
                                WbTargetCard(row.item.kind, row.item.title, row.item.port, true, if (ssh) "wb_ssh_card" else "wb_web_card", if (ssh) "wb_terminal" else "wb_web", {}, if (ssh) ({}) else null, onRemove = {}, onFavorite = {})
                            })
                        } })
                }
            }
        }
        compose.onNodeWithText(compose.activity.getString(ru.adsrv.frpjump.R.string.tunnels_add_button)).assertIsDisplayed()
        shot("wb-tunnels-empty")
        compose.runOnIdle { hasSavedTunnels.value = true }
        compose.onNodeWithTag("wb_ssh_card").performScrollTo().assertIsDisplayed()
        shot("wb-tunnels-scoped")
        compose.onAllNodesWithTag("wb_saved_menu")[0].performScrollTo().performClick()
        shot("wb-tunnels-scoped-menu")
        compose.onNodeWithText(compose.activity.getString(ru.adsrv.frpjump.R.string.wb_remove_saved)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(ru.adsrv.frpjump.R.string.wb_remove_saved)).performClick()
        compose.onNodeWithTag("wb_web_card").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("tunnels_devices_reset").performClick()
        org.junit.Assert.assertTrue(onlyOn)
    }

    @Test fun savedCloudRowsAppearGloballyAndFilterByExactDevice() {
        val ssh = ru.adsrv.frpjump.wbcloud.WbSavedTunnel("org", "controller", "WB-1", "Boiler", ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH)
        val web = ssh.copy(kind = ru.adsrv.frpjump.wbcloud.WbSavedKind.WEB_SERVICE, serviceId = "service", port = 8080, title = "Panel", favorite = true)
        val rows = listOf(WbSavedRow("cloud", ssh), WbSavedRow("cloud", web))
        val state = ConnectionsUiState(wbSaved = rows, profileNames = mapOf("cloud" to "WB Cloud"), loaded = true)
        var adding: WbSavedRow? = null
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                val ui = remember { ConnectionUi() }
                val actions = remember { RowActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { false }, {}, {}) }
                Box(Modifier.widthIn(max = 400.dp).fillMaxHeight().background(AppTheme.colors.ground)) {
                    ConnectionsContent(state, emptyList(), emptyMap(), ui, actions, null, {}, false, {}, {}, { it() }, {}, {}, {}, {},
                        savedCloudContent = { row, _ -> WbTargetCard(row.item.kind, row.item.title, row.item.port, true,
                            "saved-${row.item.kind}", "saved-open-${row.item.kind}", {}) }, onCloudAdd = { adding = it })
                }
            }
        }
        compose.onNodeWithTag("saved-SSH").assertIsDisplayed()
        compose.onNodeWithTag("saved-WEB_SERVICE").assertIsDisplayed()
        shot("wb-tunnels-global")
        compose.onNodeWithTag("wb_saved_add/cloud/wb:org:controller:WB-1").performClick()
        org.junit.Assert.assertEquals("controller", adding?.item?.controller)
        compose.onNodeWithTag("tunnels_devices_filter").performClick()
        compose.onNodeWithTag("tunnels_filter_wb_cloud/wb:org:controller:WB-1").performClick()
        compose.onNodeWithTag("tunnels_filter_done").performClick()
        compose.onNodeWithTag("saved-SSH").assertIsDisplayed()
        compose.onNodeWithTag("tunnels_devices_reset").performClick()
        compose.onNodeWithTag("saved-WEB_SERVICE").assertIsDisplayed()
    }

    @Test fun scopedWbSearchCanShowInactiveMatches() {
        val scope = WbDeviceScope("cloud", "org", "controller", "WB-1")
        val ssh = ru.adsrv.frpjump.wbcloud.WbSavedTunnel("org", "controller", "WB-1", "Boiler", ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH)
        val web = ssh.copy(kind = ru.adsrv.frpjump.wbcloud.WbSavedKind.WEB_SERVICE, serviceId = "panel", port = 8080, title = "Panel")
        val rows = listOf(WbSavedRow("cloud", ssh), WbSavedRow("cloud", web))
        val state = ConnectionsUiState(wbSaved = rows, profileNames = mapOf("cloud" to "Cloud"), loaded = true)
        var onlyOn by mutableStateOf(true)
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                val ui = remember { ConnectionUi() }
                val actions = remember { RowActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { false }, {}, {}) }
                Box(Modifier.widthIn(max = 400.dp).fillMaxHeight().background(AppTheme.colors.ground)) {
                    ConnectionsContent(state, emptyList(), emptyMap(), ui, actions, arrayListOf("wb", "cloud", "org", "controller", "WB-1"), {},
                        onlyOn, { onlyOn = it }, {}, { it() }, {}, {}, {}, {}, wbActive = setOf(scope),
                        savedCloudContent = { row, card -> WbTargetCard(row.item.kind, row.item.title, row.item.port, true, "scoped-${row.item.kind}", "scoped-open", {}, active = card.active) },
                        cloudContent = { _, query, _, visibleKeys, render -> WbScopedContent(scope, null, query, listOf(ssh, web), true, {},
                            savedContent = { render(it, null) }, visibleKeys = visibleKeys) })
                }
            }
        }
        compose.onNodeWithTag(TUNNELS_SEARCH_TAG).performClick()
        compose.onNodeWithTag(TUNNELS_SEARCH_FIELD_TAG).performTextInput("Panel")
        compose.onNodeWithTag(TUNNELS_SEARCH_FIELD_TAG).performImeAction()
        compose.onNodeWithTag(TUNNELS_IN_ALL_TAG).performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("scoped-WEB_SERVICE").performScrollTo().assertIsDisplayed()
        shot("wb-tunnels-scoped-search-recovery")
    }

    @Test fun activeWbFiltersInactiveFrpAndDoesNotEnableStop() {
        val frp = Connection("frp-off", "alpha", 22, PortKind.SSH, customName = "Alpha")
        val cloud = WbSavedRow("cloud", ru.adsrv.frpjump.wbcloud.WbSavedTunnel("org", "controller", "WB-1", "Boiler", ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH, favorite = true))
        val state = ConnectionsUiState(groups = groupByDevice(connectionRows("work", listOf(frp), TunnelsState()), emptyMap()),
            wbSaved = listOf(cloud), profileNames = mapOf("work" to "Work", "cloud" to "Cloud"), loaded = true)
        var onlyOn by mutableStateOf(false)
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                val ui = remember { ConnectionUi() }
                val actions = remember { RowActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { false }, {}, {}) }
                Box(Modifier.widthIn(max = 400.dp).fillMaxHeight().background(AppTheme.colors.ground)) {
                    ConnectionsContent(state, emptyList(), emptyMap(), ui, actions, null, {}, onlyOn, { onlyOn = it }, {}, { it() }, {}, {}, {}, {},
                        wbActive = setOf(WbDeviceScope("cloud", "org", "controller", "WB-1")),
                        savedCloudContent = { row, card -> WbTargetCard(row.item.kind, row.item.title, row.item.port, true, "active-wb", "active-wb-open", {},
                            favorite = row.item.favorite, deviceName = card.deviceName, active = card.active) })
                }
            }
        }
        compose.onNodeWithTag(TUNNELS_STOP_ALL_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(TUNNELS_FILTER_TAG).performClick()
        compose.onNodeWithTag("active-wb").assertIsDisplayed()
        compose.onNodeWithText("${compose.activity.getString(ru.adsrv.frpjump.R.string.terminal)} · ${compose.activity.getString(ru.adsrv.frpjump.R.string.terminal_state_open)}").assertIsDisplayed()
        compose.onNodeWithTag("tunnel_card_frp-off").assertDoesNotExist()
        shot("wb-tunnels-active-filter")
    }

    @Test fun mixedProviderFavoritesAndSelectionUseOneList() {
        val frp = Connection("frp", "alpha", 22, PortKind.SSH, favorite = true)
        val frpRows = connectionRows("work", listOf(frp), TunnelsState())
        val cloud = WbSavedRow("cloud", ru.adsrv.frpjump.wbcloud.WbSavedTunnel(
            "org", "controller", "WB-1", "Boiler", ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH, favorite = true))
        val state = ConnectionsUiState(groups = groupByDevice(frpRows, emptyMap()), wbSaved = listOf(cloud),
            profileNames = mapOf("work" to "Work", "cloud" to "Cloud"), loaded = true)
        var askedFrp = 0
        var askedWb = 0
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                val ui = remember { ConnectionUi() }
                val actions = remember { RowActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { false }, {}, {}) }
                Box(Modifier.widthIn(max = 400.dp).fillMaxHeight().background(AppTheme.colors.ground)) {
                    ConnectionsContent(state, emptyList(), emptyMap(), ui, actions, null, {}, false, {}, {}, { it() }, {}, {}, {}, {},
                        onAskSelected = { frp, wb -> askedFrp = frp.size; askedWb = wb.size; true },
                        savedCloudContent = { row, card -> WbTargetCard(row.item.kind, row.item.title, row.item.port, true,
                            "mixed-cloud", "mixed-open", {}, favorite = row.item.favorite, deviceName = card.deviceName, onSelect = card.onSelect) })
                }
            }
        }
        compose.onNodeWithTag("tunnel_card_frp").assertIsDisplayed()
        compose.onNodeWithTag("mixed-cloud").assertIsDisplayed()
        shot("tunnels-mixed-favorites")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("tunnel_card_frp"))
        compose.onNodeWithTag("tunnel_card_frp").performTouchInput { longClick() }
        compose.onNodeWithTag("tunnels_select_all").performClick()
        compose.onNodeWithTag("tunnels_ask_selected").performClick()
        org.junit.Assert.assertEquals(1, askedFrp)
        org.junit.Assert.assertEquals(1, askedWb)
    }

    @Test fun offlineCloudRowOffersAccessibleSelectionAndRevealedButtonsOnlyClose() {
        var selected = 0
        var opened = 0
        var closed = 0
        val revealed = mutableStateOf(false)
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                WbTargetCard(ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH, "", null, false, "offline-cloud", "offline-open",
                    onOpen = { opened++ }, onSelect = { selected++ }, revealed = revealed.value, onCloseReveal = { closed++; revealed.value = false },
                    onRemove = {})
            }
        }
        compose.onNodeWithTag("offline-cloud").performSemanticsAction(SemanticsActions.OnLongClick)
        org.junit.Assert.assertEquals(1, selected)
        compose.runOnIdle { revealed.value = true }
        compose.onNodeWithTag("wb_saved_menu").performClick()
        org.junit.Assert.assertEquals(1, closed)
        org.junit.Assert.assertEquals(0, opened)
    }

    @Test fun sshMenuChangeLoginUsesExplicitAction() {
        var changes = 0
        var opens = 0
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                WbTargetCard(ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH, "", null, true, "wb_ssh_card", "wb_terminal",
                    onOpen = { opens++ }, onRemove = {}, onChangeLogin = { changes++ })
            }
        }
        compose.onNodeWithTag("wb_saved_menu").performClick()
        shot("wb-ssh-change-login-menu")
        compose.onNodeWithText(compose.activity.getString(ru.adsrv.frpjump.R.string.terminal_change_login)).performClick()
        org.junit.Assert.assertEquals(1, changes)
        org.junit.Assert.assertEquals(0, opens)
    }

    @Test fun selectedDeviceHasAdjacentFilterAndReset() {
        host(false, emptyDevice = true)
        val picker = compose.onNodeWithTag("tunnels_devices_filter").getBoundsInRoot()
        val reset = compose.onNodeWithTag("tunnels_devices_reset").getBoundsInRoot()
        assertTrue("filter and reset touch targets are adjacent", kotlin.math.abs((picker.right - reset.left).value) < 1f)
        assertTrue("reset touch target >= 48dp", (reset.bottom - reset.top).value >= 47.5f)
        shot("tunnels-header-filtered")
        compose.onNodeWithTag("tunnels_devices_reset").performClick()
        compose.onNodeWithTag("tunnels_devices_reset").assertDoesNotExist()
    }

    @Test fun multipleProfilesUseOneSectionHeadingPerProfile() {
        host(true)
        shot("tunnels-layout-multi")
        compose.onNodeWithTag("tunnels_devices_filter").performClick()
        shot("tunnels-picker-multi")
        compose.onNodeWithTag("tunnels_filter_list").performScrollToNode(hasText("Дом"))
        compose.onNodeWithText("Дом").assertIsDisplayed()
        compose.onNodeWithTag("tunnels_filter_list").performScrollToNode(hasText("way.adsrv.ru"))
        compose.onNodeWithText("way.adsrv.ru").assertIsDisplayed()
    }
}
