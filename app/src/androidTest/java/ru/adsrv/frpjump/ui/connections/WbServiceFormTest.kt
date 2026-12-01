package ru.adsrv.frpjump.ui.connections

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.connections.Connection
import ru.adsrv.frpjump.connections.LocalPortContext
import ru.adsrv.frpjump.ports.PortKind
import ru.adsrv.frpjump.devices.DeviceRow
import ru.adsrv.frpjump.settings.ThemeMode
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ui.FrpJumpTheme
import ru.adsrv.frpjump.wbcloud.WbService
import ru.adsrv.frpjump.wbcloud.WbSavedKind
import ru.adsrv.frpjump.wbcloud.WbSavedTunnel
import java.io.File
import java.util.Locale

class WbServiceFormTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val args get() = InstrumentationRegistry.getArguments()
    @Before fun display() {
        val landscape = args.getString("composerOrientation") == "landscape"
        compose.activityRule.scenario.onActivity { it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        val expected = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        val until = SystemClock.uptimeMillis() + 5000
        while (compose.activity.resources.configuration.orientation != expected && SystemClock.uptimeMillis() < until) SystemClock.sleep(50)
        assertEquals(expected, compose.activity.resources.configuration.orientation)
        args.getString("composerFontScale")?.toFloat()?.let { assertEquals(it, compose.activity.resources.configuration.fontScale, 0.01f) }
        @Suppress("DEPRECATION")
        compose.activity.resources.updateConfiguration(Configuration(compose.activity.resources.configuration).apply { setLocale(Locale.forLanguageTag(args.getString("chatLocale") ?: "en")) }, compose.activity.resources.displayMetrics)
    }
    @Test fun addAndOpenAreDistinctAndFormIsReachable() {
        var editing by mutableStateOf(false)
        var opened = 0
        var saved: WbSaveChoice? = null
        val service = WbService("id", 8080, "Panel", "Panel")
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                Box(Modifier.fillMaxSize().background(AppTheme.colors.ground)) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                    WbScopedContent(WbDeviceScope("profile", "org", "id", "WB-1"), DeviceRow("id", true, null, false, label = "Boiler", serialNumber = "WB-1"), "",
                        listOf(WbSavedTunnel("org", "id", "WB-1", "Boiler", WbSavedKind.WEB_SERVICE, "id", 8080, "Panel")), true,
                        onAdd = { editing = true }, savedContent = { row ->
                            WbTargetCard(row.item.kind, row.item.title, row.item.port, true, "wb_service_8080", "wb_service_open_8080", { opened++ })
                        })
                    }
                    if (editing) WbServiceSheet("Boiler", listOf(service), false, false, false, true,
                        onDismiss = { editing = false }, onSave = { choice -> saved = choice; editing = false }, onRefresh = {})
                }
            }
        }
        compose.onNodeWithTag("wb_service_open_8080").performScrollTo().performClick()
        assertEquals(1, opened)
        compose.onNodeWithTag("wb_add_service").performScrollTo().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.kind_web)).performClick()
        compose.onNodeWithTag("wb_service_port").performScrollTo().assertIsDisplayed()
        capture("wb-web-service-form")
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextClearance()
        fields[0].performTextInput("22")
        compose.onNodeWithTag("wb_service_save").assertIsNotEnabled()
        fields[0].performTextClearance()
        fields[0].performTextInput("8081")
        fields[1].performTextInput("Dashboard")
        compose.onNodeWithTag("wb_service_save").performScrollTo().assertIsEnabled()
        capture("wb-web-service-filled")
        compose.onNodeWithTag("wb_service_save").performClick()
        assertEquals(WbSaveChoice.NewWeb(8081, "Dashboard"), saved)
        assertEquals(1, opened)
    }
    @Test fun existingCloudServiceIsExplicitlyAdopted() {
        var saved: WbSaveChoice? = null
        val service = WbService("service", 8080, "Panel", "Panel")
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                WbServiceSheet("Boiler", listOf(service), false, false, false, true,
                    onDismiss = {}, onSave = { saved = it }, onRefresh = {})
            }
        }
        compose.onNodeWithText(compose.activity.getString(R.string.kind_web)).performClick()
        compose.onNodeWithText("Panel · 8080").performScrollTo().performClick()
        compose.onNodeWithTag("wb_service_save").performScrollTo().performClick()
        assertEquals(WbSaveChoice.Existing(service), saved)
    }

    @Test fun grafanaUsesSharedEditorWithoutPortAndDoesNotOpenOnSave() {
        var saved: WbSaveChoice? = null
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                WbServiceSheet("Boiler", emptyList(), false, false, false, true,
                    onDismiss = {}, onSave = { saved = it }, onRefresh = {},
                    servicesAvailable = false)
            }
        }
        compose.onNodeWithText("Grafana").performClick()
        compose.onNodeWithTag("wb_service_port").assertDoesNotExist()
        compose.onNodeWithTag("wb_service_name").assertDoesNotExist()
        capture("wb-grafana-form")
        compose.onNodeWithTag("wb_service_save").performScrollTo().assertIsEnabled().performClick()
        assertEquals(WbSaveChoice.Grafana, saved)
    }

    @Test fun webServicesAreRequestedOnlyWhenWebIsSelected() {
        var webSelections = 0
        var saved: WbSaveChoice? = null
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restoration.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                WbServiceSheet("Boiler", emptyList(), false, false, false, true,
                    onDismiss = {}, onSave = { saved = it }, onRefresh = {}, servicesAvailable = false,
                    onWebSelected = { webSelections++ })
            }
        }
        compose.runOnIdle { assertEquals(0, webSelections) }
        compose.onNodeWithText("Grafana").performClick()
        compose.onNodeWithTag("wb_service_save").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(WbSaveChoice.Grafana, saved)
            assertEquals(0, webSelections)
        }
        compose.onNodeWithText(compose.activity.getString(R.string.kind_web)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, webSelections) }
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle { assertEquals(2, webSelections) }
    }

    @Test fun allCloudKindsStayVisibleAndWebDraftSurvivesSwitches() {
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                WbServiceSheet("Boiler", emptyList(), false, false, false, true,
                    onDismiss = {}, onSave = {}, onRefresh = {})
            }
        }
        compose.onNodeWithTag("wb_service_port").assertDoesNotExist()
        compose.onNodeWithTag("wb_service_name").assertDoesNotExist()
        compose.onNodeWithText("Grafana").assertIsDisplayed()
        capture("wb-kinds-ssh")
        compose.onNodeWithText(compose.activity.getString(R.string.kind_web)).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.wb_web_home_hint)).performScrollTo().assertIsDisplayed()
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextClearance(); fields[0].performTextInput("8081")
        fields[1].performTextInput("Draft")
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitForIdle()
        compose.onNodeWithText("Grafana").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Grafana").assertIsSelected()
        compose.onNodeWithTag("wb_service_save").performScrollTo().assertIsEnabled()
        capture("wb-grafana-local-save")
        compose.onNodeWithText(compose.activity.getString(R.string.kind_web)).performScrollTo().assertIsDisplayed().performClick()
        compose.onAllNodes(hasSetTextAction())[0].assert(hasText("8081"))
        compose.onAllNodes(hasSetTextAction())[1].assert(hasText("Draft"))
        capture("wb-web-draft")
    }

    @Test fun localGrafanaSaveFailureRemainsVisibleAndRetryable() {
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                WbServiceSheet("Boiler", emptyList(), false, false, false, true,
                    onDismiss = {}, onSave = {}, onRefresh = {}, saveError = true)
            }
        }
        compose.onNodeWithText("Grafana").performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.wb_shortcut_save_failed)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("wb_service_save").performScrollTo().assertIsEnabled()
    }

    @Test fun frpSheetStartsWithSshAndSavesWithConnectNow() {
        var saved: Connection? = null
        var connectNow = false
        compose.setContent {
            FrpJumpTheme(mode = ThemeMode.DARK) {
                Box(Modifier.fillMaxSize().background(AppTheme.colors.ground)) {
                    ConnectionSheet("Boiler", null, false, emptyList(), LocalPortContext("profile"),
                        onSave = { connection, connect, done -> saved = connection; connectNow = connect; done(null) },
                        onDismiss = {})
                }
            }
        }
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].assert(hasText("22"))
        capture("frp-tunnel-form")
        compose.onNodeWithText(compose.activity.getString(R.string.save)).performScrollTo().performClick()
        assertEquals(PortKind.SSH, saved?.kind)
        assertEquals(22, saved?.port)
        assertEquals(ru.adsrv.frpjump.ssh.SshLogin.DEFAULT_USER, saved?.sshUser)
        assertEquals(true, connectNow)
    }

    private fun capture(name: String) {
        compose.waitForIdle(); SystemClock.sleep(700)
        val image = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        val suffix = "${args.getString("chatLocale") ?: "en"}-${args.getString("composerOrientation") ?: "portrait"}-font${args.getString("composerFontScale") ?: "1.0"}"
        File(compose.activity.getExternalFilesDir(null), "$name-$suffix.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
}
