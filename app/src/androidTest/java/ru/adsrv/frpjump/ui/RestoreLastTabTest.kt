package ru.adsrv.frpjump.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic navigation instances use the production startup and destination observer. */
@RunWith(AndroidJUnit4::class)
class RestoreLastTabTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val prefs by lazy { compose.activity.getSharedPreferences("test_main_tab", Context.MODE_PRIVATE) }
    private lateinit var nav: NavHostController
    private var generation by mutableIntStateOf(0)
    private var gate = Routes.DEVICES
    private var notification: String? = null
    private val route get() = compose.runOnUiThread { nav.currentDestination?.route }

    @After fun clear() { prefs.edit().clear().commit() }

    private fun host() {
        prefs.edit().clear().commit()
        compose.setContent {
            key(generation) {
                nav = rememberNavController()
                val tabs = androidx.compose.runtime.remember { MainTabMemory(prefs) }
                RememberMainTab(nav, tabs)
                LaunchedEffect(Unit) {
                    val destination = notification ?: return@LaunchedEffect
                    if (notificationRouteAllowed(tabs.awaitDestination(nav))) nav.navigate(destination)
                }
                NavHost(nav, Routes.LOADING) {
                    composable(Routes.LOADING) { LaunchedEffect(Unit) { tabs.start(nav, gate) } }
                    listOf(Routes.DEVICES, Routes.CONNECTIONS, Routes.SESSIONS, Routes.SETTINGS,
                        Routes.CHAT, Routes.TERMINAL, Routes.ENROLL, Routes.REMOVED, Routes.STORAGE).forEach { destination ->
                        composable(destination) { Text(destination) }
                    }
                }
            }
        }
        waitFor(Routes.DEVICES)
    }

    private fun waitFor(destination: String) = compose.waitUntil(10_000) { route == destination }
    private fun relaunch(expected: String) {
        val old = compose.runOnUiThread { nav }
        compose.runOnUiThread { generation++ }
        compose.waitUntil(10_000) { compose.runOnUiThread { nav !== old && nav.currentDestination?.route == expected } }
    }
    private fun stored() = prefs.getString("tab", null)
    private fun select(tab: Tab) { compose.runOnUiThread { nav.goToTab(tab) }; waitFor(Routes.of(tab)) }
    private fun back() { compose.runOnUiThread { nav.popBackStack() } }

    @Test fun defaultsAndRestoresAllTabsWithBackToDevices() {
        host()
        assertEquals(Routes.DEVICES, stored())
        for (tab in listOf(Tab.CONNECTIONS, Tab.SESSIONS, Tab.DEVICES)) {
            select(tab)
            relaunch(Routes.of(tab))
            assertEquals(Routes.of(tab), stored())
            if (tab != Tab.DEVICES) {
                back(); waitFor(Routes.DEVICES)
                assertEquals(Routes.DEVICES, stored())
                relaunch(Routes.DEVICES)
            }
        }
        prefs.edit().putString("tab", "unknown").commit()
        relaunch(Routes.DEVICES)
        assertEquals(Routes.DEVICES, stored())
    }

    @Test fun overlaysLeaveTabAndNotificationsOpenAboveRestoredTab() {
        host()
        select(Tab.SESSIONS)
        for (overlay in listOf(Routes.SETTINGS, Routes.CHAT, Routes.terminal(7))) {
            compose.runOnUiThread { nav.navigate(overlay) }
            compose.waitForIdle()
            assertEquals(Routes.SESSIONS, stored())
            back(); waitFor(Routes.SESSIONS)
        }
        notification = Routes.CHAT
        relaunch(Routes.CHAT)
        assertEquals(Routes.SESSIONS, stored())
        back(); waitFor(Routes.SESSIONS)
        back(); waitFor(Routes.DEVICES)
    }

    @Test fun profileGatesTakePriorityAndDoNotOverwriteTheTab() {
        host()
        select(Tab.CONNECTIONS)
        notification = Routes.CHAT
        for (destination in listOf(Routes.ENROLL, Routes.REMOVED, Routes.STORAGE)) {
            gate = destination
            relaunch(destination)
            assertEquals(Routes.CONNECTIONS, stored())
        }
        notification = null
        gate = Routes.DEVICES
        relaunch(Routes.CONNECTIONS)
    }
}
