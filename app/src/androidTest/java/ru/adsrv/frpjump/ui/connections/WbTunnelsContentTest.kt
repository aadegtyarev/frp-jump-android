package ru.adsrv.frpjump.ui.connections

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.devices.DeviceRow
import ru.adsrv.frpjump.ui.FrpJumpTheme

class WbTunnelsContentTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun builtInCardsDispatchTheirOwnActions() {
        var action = ""
        var query by mutableStateOf("")
        var pending by mutableStateOf(false)
        compose.setContent {
            FrpJumpTheme {
                WbTunnelsContent(WbDeviceScope("profile", "org", "controller", "WB-1"),
                    DeviceRow("controller", true, null, false, label = "Boiler", serialNumber = "WB-1"), query, webLoading = pending,
                    onWeb = { action = "web"; pending = true }, onTerminal = { action = "terminal" },
                    onFiles = { action = "files" },
                    onCancel = { pending = false; action = "cancel" })
            }
        }
        compose.onNodeWithTag("wb_ssh_card").assertIsDisplayed()
        compose.onNodeWithTag("wb_web_card").assertIsDisplayed()
        compose.onNodeWithTag("wb_terminal").performClick()
        assertEquals("terminal", action)
        compose.onNodeWithTag("wb_files").performClick()
        assertEquals("files", action)
        compose.onNodeWithTag("wb_web").performClick()
        assertEquals("web", action)
        compose.runOnIdle { query = "SSH" }
        compose.onNodeWithText(compose.activity.getString(R.string.cancel)).assertIsDisplayed().performClick()
        assertEquals("cancel", action)
    }
    @Test fun cardAndPrimaryActionUseSameCallbackAndOfflineDisablesBoth() {
        var online by mutableStateOf(true)
        var terminals = 0
        var opens = 0
        compose.setContent {
            FrpJumpTheme {
                WbTunnelsContent(WbDeviceScope("profile", "org", "controller", "WB-1"),
                    DeviceRow("controller", online, null, false, label = "Boiler", serialNumber = "WB-1"), "",
                    onWeb = { opens++ }, onTerminal = { terminals++ }, onFiles = {})
            }
        }
        compose.onNodeWithTag("wb_ssh_card").performClick()
        compose.onNodeWithTag("wb_terminal").performClick()
        compose.onNodeWithTag("wb_web_card").performClick()
        compose.onNodeWithTag("wb_web").performClick()
        assertEquals(2, terminals)
        assertEquals(2, opens)
        compose.runOnIdle { online = false }
        compose.onNodeWithTag("wb_ssh_card").assertIsNotEnabled()
        compose.onNodeWithTag("wb_terminal").assertIsNotEnabled()
        compose.onNodeWithTag("wb_web_card").assertIsNotEnabled()
        compose.onNodeWithTag("wb_web").assertIsNotEnabled()
        assertEquals(2, terminals)
        assertEquals(2, opens)
    }

}
