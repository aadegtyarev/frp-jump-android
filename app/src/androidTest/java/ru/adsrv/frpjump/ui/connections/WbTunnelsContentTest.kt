package ru.adsrv.frpjump.ui.connections

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import ru.adsrv.frpjump.devices.DeviceRow
import ru.adsrv.frpjump.ui.FrpJumpTheme
import ru.adsrv.frpjump.wbcloud.WbSavedKind
import ru.adsrv.frpjump.wbcloud.WbSavedTunnel

class WbTunnelsContentTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun scopedControllerShowsOnlySavedRowsAndOneEmptyAdd() {
        var saved by mutableStateOf(emptyList<WbSavedTunnel>())
        var add = 0
        val scope = WbDeviceScope("profile", "org", "controller", "WB-1")
        val ssh = WbSavedTunnel("org", "controller", "WB-1", "Boiler", WbSavedKind.SSH)
        compose.setContent {
            FrpJumpTheme {
                Column {
                    WbScopedContent(scope, DeviceRow("controller", true, null, false, label = "Boiler", serialNumber = "WB-1"), "", saved, true,
                        onAdd = { add++ }, savedContent = { row -> WbTargetCard(row.item.kind, row.item.title, row.item.port, true, "wb_ssh_card", "wb_terminal", {}, {}) })
                }
            }
        }
        compose.onNodeWithTag("tunnels_empty_add").assertIsDisplayed().performClick()
        compose.onNodeWithTag("wb_add_service").assertDoesNotExist()
        compose.onNodeWithTag("wb_ssh_card").assertDoesNotExist()
        assertEquals(1, add)
        compose.runOnIdle { saved = listOf(ssh) }
        compose.onNodeWithTag("tunnels_empty_add").assertDoesNotExist()
        compose.onNodeWithTag("wb_add_service").assertIsDisplayed()
        compose.onNodeWithTag("wb_ssh_card").assertIsDisplayed()
    }

    @Test fun cardAndPrimaryActionUseSameCallbackAndOfflineDisablesBoth() {
        var online by mutableStateOf(true)
        var terminals = 0
        compose.setContent {
            FrpJumpTheme {
                WbTargetCard(WbSavedKind.SSH, "", null, online, "wb_ssh_card", "wb_terminal", { terminals++ }, {})
            }
        }
        compose.onNodeWithTag("wb_ssh_card").performClick()
        compose.onNodeWithTag("wb_terminal").performClick()
        assertEquals(2, terminals)
        compose.runOnIdle { online = false }
        compose.onNodeWithTag("wb_ssh_card").assertIsNotEnabled()
        compose.onNodeWithTag("wb_terminal").assertIsNotEnabled()
        assertEquals(2, terminals)
    }
    @Test fun liveTerminalRemainsActionableWhileOfflineFilesStayDisabled() {
        var opened = 0
        compose.setContent {
            FrpJumpTheme {
                WbTargetCard(WbSavedKind.SSH, "", null, true, "wb_ssh_card", "wb_terminal", { opened++ }, {}, filesEnabled = false)
            }
        }
        compose.onNodeWithTag("wb_terminal").assertIsEnabled().performClick()
        compose.onNodeWithTag("wb_files").assertIsNotEnabled()
        assertEquals(1, opened)
    }
}
