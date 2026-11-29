package ru.adsrv.frpjump.ui.devices

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.devices.DeviceRow
import ru.adsrv.frpjump.ui.FrpJumpTheme
import ru.adsrv.frpjump.ui.profiles.ProfileItem
import ru.adsrv.frpjump.wbcloud.WbCatalogView
import ru.adsrv.frpjump.wbcloud.WbOrganization

@RunWith(AndroidJUnit4::class)
class WbCloudCatalogUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val args get() = InstrumentationRegistry.getArguments()
    private val north = WbOrganization("north", "Север")
    private val orgs = listOf(north, WbOrganization("logistics", "Логистика"))
    private val rows = listOf(
        DeviceRow("id-1", true, null, false, label = "Котельная", serialNumber = "WB-001"),
        DeviceRow("id-2", false, null, false, label = "Склад", serialNumber = "WB-002"),
    )
    private val profile = ProfileItem("cloud", "WB Cloud", "crimson", null, false, 0, true, false)
    private val localized by lazy {
        val configuration = Configuration(compose.activity.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(args.getString("chatLocale") ?: "en"))
        }
        compose.activity.createConfigurationContext(configuration)
    }

    @Before fun configureDisplay() {
        val landscape = args.getString("composerOrientation") == "landscape"
        val expected = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        compose.activityRule.scenario.onActivity {
            it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (compose.activity.resources.configuration.orientation != expected && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
        assertEquals(expected, compose.activity.resources.configuration.orientation)
        assertEquals(args.getString("composerFontScale")?.toFloat() ?: 1f, compose.activity.resources.configuration.fontScale, 0.01f)
    }

    @Test fun organizationsScopeSearchFilterBackAndExpired() {
        val filterCalls = AtomicInteger()
        val signIns = AtomicInteger()
        var view by mutableStateOf(WbCatalogView(organizations = orgs))
        compose.setContent {
            CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides localized.resources.configuration) {
                FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                    WbDevicesContent(view, DevicesUiState(profile = "cloud"), profile, {}, {},
                        onSelect = { view = view.copy(selected = it, controllers = if (it == null) null else rows) },
                        onRefresh = {}, onMore = {}, onFilter = { filterCalls.incrementAndGet() },
                        onSignIn = { signIns.incrementAndGet() }, onFavorite = {})
                }
            }
        }
        compose.onNodeWithText("Север").assertIsDisplayed()
        compose.onNodeWithText("Логистика").assertIsDisplayed()
        capture("wb-organizations")
        compose.onNodeWithText("Север").performClick()
        compose.onNodeWithText("Котельная").assertIsDisplayed()
        compose.onNodeWithText("WB-001").assertIsDisplayed()
        compose.onNodeWithText("Склад").assertIsDisplayed()
        capture("wb-controllers")
        compose.onNodeWithText("● 1").performClick()
        compose.onNodeWithText("Котельная").assertIsDisplayed()
        compose.onNodeWithText("Склад").assertDoesNotExist()
        assertTrue(filterCalls.get() > 0)
        compose.onNodeWithText("● 1").performClick()
        compose.onNodeWithContentDescription(localized.getString(R.string.devices_search)).performClick()
        compose.onNodeWithText(localized.getString(R.string.devices_search_hint)).performTextInput("WB-002")
        compose.onNodeWithText("Склад").assertIsDisplayed()
        compose.onNodeWithText("Котельная").assertDoesNotExist()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Логистика").assertIsDisplayed()
        compose.runOnIdle { view = view.copy(reauthentication = true) }
        compose.onNodeWithText(localized.getString(R.string.wb_reauthenticate)).assertIsDisplayed()
        capture("wb-expired")
        compose.onNodeWithText(localized.getString(R.string.wb_reauthenticate)).performClick()
        assertEquals(1, signIns.get())
    }

    @Test fun retryReloadsLaterPagesWithAnUnchangedSearch() {
        var view by mutableStateOf(WbCatalogView(organizations = orgs, selected = north, controllers = rows.take(1), nextPage = 2))
        val loads = AtomicInteger()
        compose.setContent {
            CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides localized.resources.configuration) {
                FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                    WbDevicesContent(view, DevicesUiState(profile = "cloud"), profile, {}, {}, onSelect = {},
                        onRefresh = { view = view.copy(error = null, controllers = rows.take(1), nextPage = 2, refreshVersion = view.refreshVersion + 1) },
                        onMore = {}, onFilter = { loads.incrementAndGet(); view = view.copy(controllers = rows, nextPage = null) },
                        onSignIn = {}, onFavorite = {})
                }
            }
        }
        compose.onNodeWithContentDescription(localized.getString(R.string.devices_search)).performClick()
        compose.onNodeWithText(localized.getString(R.string.devices_search_hint)).performTextInput("WB-002")
        compose.onNodeWithText("Склад").assertIsDisplayed()
        compose.runOnIdle { view = view.copy(error = ru.adsrv.frpjump.errors.DomainError.UnexpectedAnswer) }
        val before = loads.get()
        compose.onNodeWithText(localized.getString(R.string.wb_retry)).performClick()
        compose.waitUntil(5_000) { loads.get() > before }
        compose.onNodeWithText("Склад").assertIsDisplayed()
    }

    @Test fun retryReloadsLaterPagesWithAnUnchangedOnlineFilter() {
        val laterOnline = rows[1].copy(online = true)
        var view by mutableStateOf(WbCatalogView(organizations = orgs, selected = north, controllers = rows.take(1), nextPage = 2))
        val loads = AtomicInteger()
        compose.setContent {
            CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides localized.resources.configuration) {
                FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                    WbDevicesContent(view, DevicesUiState(profile = "cloud"), profile, {}, {}, onSelect = {},
                        onRefresh = { view = view.copy(error = null, controllers = rows.take(1), nextPage = 2, refreshVersion = view.refreshVersion + 1) },
                        onMore = {}, onFilter = { loads.incrementAndGet(); view = view.copy(controllers = rows.take(1) + laterOnline, nextPage = null) },
                        onSignIn = {}, onFavorite = {})
                }
            }
        }
        compose.onNodeWithContentDescription(localized.getString(R.string.wb_online_only)).performClick()
        compose.onNodeWithText("Склад").assertIsDisplayed()
        compose.runOnIdle { view = view.copy(error = ru.adsrv.frpjump.errors.DomainError.UnexpectedAnswer) }
        val before = loads.get()
        compose.onNodeWithText(localized.getString(R.string.wb_retry)).performClick()
        compose.waitUntil(5_000) { loads.get() > before }
        compose.onNodeWithText("Склад").assertIsDisplayed()
    }

    @Test fun webActionShowsOnlyForOnlineControllerAndCanCancel() {
        var loading by mutableStateOf<String?>(null)
        var selected: String? = null
        compose.setContent {
            CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides localized.resources.configuration) {
                FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                    WbDevicesContent(WbCatalogView(organizations = orgs, selected = north, controllers = rows),
                        DevicesUiState(profile = "cloud"), profile, {}, {}, onSelect = {}, onRefresh = {},
                        onMore = {}, onFilter = {}, onSignIn = {}, onFavorite = {}, webLoading = loading,
                        onWeb = { selected = it.name; loading = it.name }, onCancelWeb = { loading = null })
                }
            }
        }
        compose.onAllNodesWithContentDescription(localized.getString(R.string.wb_web_open)).assertCountEquals(1)
        capture("wb-web-action")
        compose.onNodeWithContentDescription(localized.getString(R.string.wb_web_open)).performClick()
        assertEquals("id-1", selected)
        compose.onNodeWithContentDescription(localized.getString(R.string.cancel)).assertIsDisplayed()
        compose.onNodeWithText(localized.getString(R.string.terminal_state_connecting)).assertIsDisplayed()
        capture("wb-web-connecting")
        compose.onNodeWithContentDescription(localized.getString(R.string.cancel)).performClick()
        compose.onNodeWithContentDescription(localized.getString(R.string.wb_web_open)).assertIsDisplayed()
    }

    @Test fun sshProbeMenuIsOnlyOnEligibleControllers() {
        var selected: String? = null
        compose.setContent {
            CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides localized.resources.configuration) {
                FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                    WbDevicesContent(WbCatalogView(organizations = orgs, selected = north, controllers = rows),
                        DevicesUiState(profile = "cloud"), profile, {}, {}, onSelect = {}, onRefresh = {},
                        onMore = {}, onFilter = {}, onSignIn = {}, onFavorite = {}, onSshProbe = { selected = it.name })
                }
            }
        }
        val menus = compose.onAllNodesWithContentDescription(localized.getString(R.string.more))
        menus[0].performClick()
        compose.onNodeWithText(localized.getString(R.string.wb_ssh_probe)).assertIsDisplayed()
        capture("wb-ssh-probe-menu")
        compose.onNodeWithText(localized.getString(R.string.wb_ssh_probe)).performClick()
        assertEquals("id-1", selected)
        compose.onNodeWithText("Склад").performScrollTo()
        compose.onAllNodesWithContentDescription(localized.getString(R.string.more)).onLast().performClick()
        compose.onNodeWithText(localized.getString(R.string.wb_ssh_probe)).assertDoesNotExist()
    }

    @Test fun terminalMenuIsOnlyOnEligibleControllers() {
        var selected: String? = null
        compose.setContent {
            CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides localized.resources.configuration) {
                FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                    WbDevicesContent(WbCatalogView(organizations = orgs, selected = north, controllers = rows),
                        DevicesUiState(profile = "cloud"), profile, {}, {}, onSelect = {}, onRefresh = {},
                        onMore = {}, onFilter = {}, onSignIn = {}, onFavorite = {},
                        onTerminal = { selected = it.name }, onSshProbe = {})
                }
            }
        }
        compose.onAllNodesWithContentDescription(localized.getString(R.string.more))[0].performClick()
        compose.onNodeWithText(localized.getString(R.string.terminal)).assertIsDisplayed()
        compose.onNodeWithText(localized.getString(R.string.wb_ssh_probe)).assertIsDisplayed()
        capture("wb-terminal-menu")
        compose.onNodeWithText(localized.getString(R.string.terminal)).performClick()
        assertEquals("id-1", selected)
        compose.onNodeWithText("Склад").performScrollTo()
        compose.onAllNodesWithContentDescription(localized.getString(R.string.more)).onLast().performClick()
        compose.onNodeWithText(localized.getString(R.string.terminal)).assertDoesNotExist()
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        runCatching { InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(350, 3_000) }
        val suffix = "${args.getString("chatLocale") ?: "en"}-${args.getString("composerOrientation") ?: "portrait"}-font${args.getString("composerFontScale") ?: "1.0"}"
        val image = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        File(compose.activity.getExternalFilesDir(null), "$name-$suffix.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
}
