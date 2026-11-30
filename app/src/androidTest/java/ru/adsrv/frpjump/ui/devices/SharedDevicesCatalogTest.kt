package ru.adsrv.frpjump.ui.devices

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.After
import org.junit.Rule
import org.junit.Test
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.devices.DeviceList
import ru.adsrv.frpjump.devices.DeviceRow
import ru.adsrv.frpjump.devices.DisplayChange
import ru.adsrv.frpjump.devices.DisplayFailure
import ru.adsrv.frpjump.settings.ThemeMode
import ru.adsrv.frpjump.store.SecretBox
import ru.adsrv.frpjump.store.TextStorage
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ui.FrpJumpTheme
import ru.adsrv.frpjump.ui.profiles.ProfileItem
import ru.adsrv.frpjump.wbcloud.*
import java.io.File
import java.util.Locale

class SharedDevicesCatalogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val args get() = InstrumentationRegistry.getArguments()
    private lateinit var originalConfiguration: Configuration
    @Before fun display() {
        val landscape = args.getString("composerOrientation") == "landscape"
        compose.activityRule.scenario.onActivity { it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        val expected = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        val deadline = SystemClock.uptimeMillis() + 5000
        while (compose.activity.resources.configuration.orientation != expected && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
        assertEquals(expected, compose.activity.resources.configuration.orientation)
        val resources = compose.activity.resources
        args.getString("composerFontScale")?.toFloat()?.let { assertEquals(it, resources.configuration.fontScale, 0.01f) }
        originalConfiguration = Configuration(resources.configuration)
        @Suppress("DEPRECATION")
        resources.updateConfiguration(Configuration(originalConfiguration).apply { setLocale(Locale.forLanguageTag(args.getString("chatLocale") ?: "en")) }, resources.displayMetrics)
    }
    @After fun restoreLocale() {
        val resources = compose.activity.resources
        @Suppress("DEPRECATION")
        resources.updateConfiguration(originalConfiguration, resources.displayMetrics)
    }

    @Test fun mixedCatalogRoutesExactOwnerAndCapturesScreen() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = if (request.url.encodedPath == "/api/v1/organizations/") """[{"id":"org","name":"Workshop"}]""" else """{"count":1,"next":null,"results":[{"id":"controller","serialNumber":"WB-1","description":"Boiler","isAgentOk":true}]}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("synthetic").body(body.toResponseBody()).build()
        }.build()
        val api = WbCloudApi("https://synthetic.invalid/".toHttpUrl(), client)
        val storage = object : TextStorage { var value: String? = null; override fun read() = value; override fun write(text: String) { value = text }; override fun delete() { value = null } }
        val box = object : SecretBox { override fun seal(plain: String) = plain; override fun open(sealed: String) = sealed; override fun destroy() {} }
        val session = WbSession(storage, box, api)
        val catalog = WbCatalog(session, api)
        runBlocking { session.saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "b")); catalog.refresh() }
        var cloudFavorites by mutableStateOf(emptySet<String>())
        var assistantOn by mutableStateOf(false)
        var asked: ru.adsrv.frpjump.assistant.chat.ChatAttachment? = null
        var currentCloud: WbCatalog? = catalog
        val actions = object : CatalogActions {
            override fun liveCatalog(id: String) = currentCloud.takeIf { id == "cloud" }
            override suspend fun startCatalog(id: String, cloud: WbCatalog) {}
            override suspend fun pullCatalog() {}
            override fun shown(visible: Boolean) {}
            override fun ownsDevice(profile: String, device: String) = profile == "frp" && device == "beelink"
            override fun pullProfile(profile: String) {}
            override fun saveDisplay(profile: String, device: String, change: DisplayChange, done: (DisplayFailure?) -> Unit) = done(null)
            override fun toggleFavorite(profile: String, device: String, done: (String?) -> Unit) {
                if (profile == "cloud") cloudFavorites = if (device in cloudFavorites) cloudFavorites - device else cloudFavorites + device
                done(null)
            }
        }
        val profiles = listOf(
            ProfileItem("frp", "Home", "blue", null, false, 0, true, false),
            ProfileItem("cloud", "Cloud account", "crimson", null, false, 0, false, false, cloud = true),
        )
        var routed = ""
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            val cloudView by catalog.view.collectAsState()
            val parts = listOf(CatalogProfile("frp", DeviceList(devices = listOf(DeviceRow("beelink", true, null, false, label = "red"))), setOf("beelink"), null, null),
                CatalogProfile("cloud", null, cloudFavorites, catalog, cloudView))
            FrpJumpTheme(mode = ThemeMode.DARK) {
                Box(Modifier.fillMaxSize().background(AppTheme.colors.ground)) {
                    SharedDevicesContent(parts, actions, profiles, {}, { profile, device -> routed = "$profile/$device" }, {}, if (assistantOn) ({ asked = it }) else null,
                        { profile, org, device -> routed = "$profile/$org/${device.name}" })
                }
            }
        }
        capture("shared-devices-initial")
        compose.onNodeWithTag("device_beelink").performScrollTo().assertIsDisplayed().performClick()
        assertEquals("frp/beelink", routed)
        compose.onNodeWithTag("devices_catalog").performScrollToNode(hasText("Workshop"))
        compose.onNodeWithText("Workshop").performClick()
        compose.waitUntil(5000) { catalog.view.value.controllers != null }
        capture("shared-devices-mixed")
        scrollToController()
        compose.onNodeWithTag("device_controller").assertIsDisplayed()
        capture("shared-devices-mixed-scrolled")
        fun controllerMenu() = compose.onNode(hasContentDescription(compose.activity.getString(R.string.more)) and hasAnyAncestor(hasTestTag("device_controller")), useUnmergedTree = true)
        controllerMenu().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.terminal_ask_assistant)).assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(R.string.favorite_add)).performClick()
        compose.runOnIdle { assertEquals(setOf("controller"), cloudFavorites) }
        scrollToController()
        compose.onNodeWithTag("device_controller").performTouchInput { swipeRight() }
        compose.runOnIdle { assertEquals(setOf("controller"), cloudFavorites) }
        compose.onNodeWithTag("device_favorite_action").performClick()
        compose.runOnIdle { assertTrue(cloudFavorites.isEmpty()) }
        compose.runOnIdle { assistantOn = true }
        scrollToController()
        compose.onNodeWithTag("device_controller").performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(null, asked) }
        compose.onNodeWithTag("device_ask_action").assertIsDisplayed()
        capture("shared-devices-wb-ask-swipe")
        compose.onNodeWithTag("device_ask_action").performClick()
        compose.runOnIdle {
            val context = checkNotNull(asked)
            assertEquals("wb_device", context.kind)
            assertEquals("cloud", context.profileId)
            assertEquals("org", context.organizationId)
            assertEquals("controller", context.controllerId)
            assertEquals("WB-1", context.serial)
            assertEquals("Workshop", context.organization)
            assertTrue(context.label.contains("Boiler"))
            assertTrue(context.valid())
            assertEquals(null, context.toolReference())
            asked = null
        }
        scrollToController()
        controllerMenu().performClick()
        capture("shared-devices-wb-ask-menu")
        compose.onNodeWithText(compose.activity.getString(R.string.terminal_ask_assistant)).performClick()
        compose.runOnIdle { assertEquals("controller", asked?.controllerId); asked = null }
        scrollToController()
        compose.onNodeWithTag("device_controller").performTouchInput { swipeRight() }
        compose.onNodeWithTag("device_favorite_action").performClick()
        compose.runOnIdle { assertEquals(setOf("controller"), cloudFavorites) }
        compose.onNodeWithTag("devices_catalog").performScrollToNode(hasTestTag("device_beelink"))
        compose.onNode(hasContentDescription(compose.activity.getString(R.string.more)) and hasAnyAncestor(hasTestTag("device_beelink")), useUnmergedTree = true).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.terminal_ask_assistant)).performClick()
        compose.runOnIdle { assertEquals("device", asked?.kind); assertEquals("frp", asked?.profileId); assertEquals("beelink", asked?.device); asked = null }
        val row = checkNotNull(catalog.view.value.controllers?.single())
        assertEquals(row, currentCloudDevice(actions, "cloud", "org", catalog, row))
        assertEquals(null, currentCloudDevice(actions, "cloud", "other", catalog, row))
        assertEquals(null, currentCloudDevice(actions, "cloud", "org", catalog, row.copy(serialNumber = "WB-other")))
        compose.runOnIdle { currentCloud = null }
        assertEquals(null, currentCloudDevice(actions, "cloud", "org", catalog, row))
        compose.runOnIdle { currentCloud = catalog }
        scrollToController()
        compose.onNodeWithTag("device_controller").performClick()
        assertEquals("cloud/org/controller", routed)
        compose.onNodeWithTag("devices_search_open").performClick()
        compose.onNodeWithTag("search_field").performTextInput("Boiler")
        compose.onNodeWithTag("search_field").performImeAction()
        scrollToController()
        compose.onNodeWithTag("device_controller").assertIsDisplayed()
        compose.onNodeWithTag("device_beelink").assertDoesNotExist()
        compose.onNodeWithTag("devices_search_open").performClick()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.connections_clear_query)).performClick()
        compose.onNodeWithTag("search_field").performImeAction()
        compose.onNodeWithTag("devices_group_filter").performClick()
        compose.onNodeWithTag("devices_group_choice_wb/cloud/org").performClick()
        compose.onNodeWithTag("devices_group_done").performClick()
        compose.onNodeWithText("Home").assertDoesNotExist()
        scrollToController()
        compose.onNodeWithTag("device_controller").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Home").assertDoesNotExist()
        scrollToController()
        compose.onNodeWithTag("device_controller").assertIsDisplayed()
    }

    private fun scrollToController() {
        compose.onNodeWithTag("devices_catalog").performScrollToNode(hasTestTag("device_controller"))
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        SystemClock.sleep(800)
        val image = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        val suffix = "${args.getString("chatLocale") ?: "en"}-${args.getString("composerOrientation") ?: "portrait"}-font${args.getString("composerFontScale") ?: "1.0"}"
        File(compose.activity.getExternalFilesDir(null), "$name-$suffix.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
}
