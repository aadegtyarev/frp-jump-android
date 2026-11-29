package ru.adsrv.frpjump.ui.ssh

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
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.ui.FrpJumpTheme
import ru.adsrv.frpjump.wbcloud.WbTerminalSession
import ru.adsrv.frpjump.wbcloud.WbTerminalTarget

@RunWith(AndroidJUnit4::class)
class WbTerminalScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val args get() = InstrumentationRegistry.getArguments()
    private val localized by lazy {
        val config = Configuration(compose.activity.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(args.getString("chatLocale") ?: "en"))
        }
        compose.activity.createConfigurationContext(config)
    }
    private class Socket : WebSocket {
        val cancelled = AtomicBoolean()
        override fun request() = Request.Builder().url("https://synthetic.invalid/ws").build()
        override fun queueSize() = 0L
        override fun send(text: String) = true
        override fun send(bytes: ByteString) = true
        override fun close(code: Int, reason: String?) = true
        override fun cancel() { cancelled.set(true) }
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

    @Test fun loginOpenAndBackClosesSyntheticSession() {
        val socket = Socket()
        val session = WbTerminalSession().apply {
            attach(socket)
            listener.onOpen(socket, Response.Builder().request(socket.request()).protocol(Protocol.HTTP_1_1).code(101).message("synthetic").build())
        }
        val target = WbTerminalTarget("cloud", "org", "id-1", "WB-001", "Controller")
        var showing by mutableStateOf(true)
        var openedTarget: WbTerminalTarget? = null
        var openedUser: String? = null
        var openedPassword: String? = null
        compose.setContent {
            CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides localized.resources.configuration) {
                FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                    if (showing) WbTerminalScreen(target, { showing = false }) { identity, user, password ->
                        openedTarget = identity
                        openedUser = user; openedPassword = password
                        session.listener.onMessage(socket, "synthetic@controller:~$ ".encodeUtf8())
                        session
                    }
                }
            }
        }
        compose.onNodeWithText(localized.getString(R.string.ssh_method_password)).assertIsDisplayed()
        capture("wb-terminal-login")
        compose.onNodeWithText(localized.getString(R.string.ssh_method_password)).performTextInput("synthetic-password")
        compose.onNodeWithText(localized.getString(R.string.wb_sign_in)).performClick()
        compose.waitUntil(5_000) { openedUser != null }
        assertEquals(target, openedTarget)
        assertEquals("root", openedUser)
        assertEquals("synthetic-password", openedPassword)
        compose.onNodeWithText("● root · 1").assertIsDisplayed()
        capture("wb-terminal-open")
        compose.onNodeWithContentDescription(localized.getString(R.string.back)).performClick()
        compose.onNodeWithText(localized.getString(R.string.wb_terminal_leave_text)).assertIsDisplayed()
        capture("wb-terminal-leave")
        compose.onNodeWithText(localized.getString(R.string.close)).performClick()
        compose.waitUntil(5_000) { socket.cancelled.get() }
        assertFalse(showing)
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
