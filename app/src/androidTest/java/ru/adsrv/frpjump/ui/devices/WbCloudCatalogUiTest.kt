package ru.adsrv.frpjump.ui.devices

import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import ru.adsrv.frpjump.devices.DisplayChange
import ru.adsrv.frpjump.devices.DisplayFailure
import ru.adsrv.frpjump.store.SecretBox
import ru.adsrv.frpjump.store.TextStorage
import ru.adsrv.frpjump.ui.FrpJumpTheme
import ru.adsrv.frpjump.ui.profiles.ProfileItem
import ru.adsrv.frpjump.wbcloud.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class WbCloudCatalogUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun filteredOrganizationRetainsSuspendedPageAndLoadsAllThree() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pages = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = if (request.url.encodedPath == "/api/v1/organizations/") """[{"id":"org","name":"Workshop"}]""" else {
                val page = request.url.queryParameter("page")!!.toInt()
                pages += page
                if (page == 2) { started.countDown(); check(release.await(10, TimeUnit.SECONDS)) }
                val start = (page - 1) * 100 + 1
                val rows = (start..minOf(start + 99, 201)).joinToString(",") { """{"id":"controller-$it","serialNumber":"SN-$it","isAgentOk":true}""" }
                val next = if (page < 3) "\"https://synthetic.invalid/next\"" else "null"
                """{"count":201,"next":$next,"results":[$rows]}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("synthetic").body(body.toResponseBody()).build()
        }.build()
        val api = WbCloudApi("https://synthetic.invalid/".toHttpUrl(), client)
        val storage = object : TextStorage { var text: String? = null; override fun read() = text; override fun write(text: String) { this.text = text }; override fun delete() { text = null } }
        val box = object : SecretBox { override fun seal(plain: String) = plain; override fun open(sealed: String) = sealed; override fun destroy() {} }
        val session = WbSession(storage, box, api)
        val catalog = WbCatalog(session, api)
        runBlocking { session.saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "b")); catalog.refresh() }
        val actions = object : CatalogActions {
            override fun liveCatalog(id: String) = catalog.takeIf { id == "cloud" }
            override suspend fun startCatalog(id: String, cloud: WbCatalog) {}
            override suspend fun pullCatalog() {}
            override fun shown(visible: Boolean) {}
            override fun ownsDevice(profile: String, device: String) = false
            override fun pullProfile(profile: String) {}
            override fun saveDisplay(profile: String, device: String, change: DisplayChange, done: (DisplayFailure?) -> Unit) = done(null)
            override fun toggleFavorite(profile: String, device: String, done: (String?) -> Unit) = done(null)
        }
        val profile = ProfileItem("cloud", "Cloud", "crimson", null, false, 0, true, false, cloud = true)
        compose.setContent {
            val view by catalog.view.collectAsState()
            FrpJumpTheme { SharedDevicesContent(listOf(CatalogProfile("cloud", null, emptySet(), catalog, view)), actions, listOf(profile), {}, { _, _ -> }, {}, null, { _, _, _ -> }) }
        }
        try {
            compose.onNodeWithText("Workshop").performClick()
            compose.waitUntil(5000) { catalog.view.value.controllers?.size == 100 }
            compose.onNodeWithTag("devices_search_open").performClick()
            compose.onNodeWithTag("search_field").performTextInput("controller")
            assertTrue("page 2 began", started.await(5, TimeUnit.SECONDS))
            release.countDown()
            compose.waitUntil(10_000) { catalog.view.value.controllers?.size == 201 }
            assertEquals(listOf(1, 2, 3), pages.toList())
            assertNull(catalog.view.value.nextPage)
        } finally { release.countDown() }
    }
}
