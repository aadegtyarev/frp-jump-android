package ru.adsrv.frpjump.ui.ssh

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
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
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.FrpJumpApp
import ru.adsrv.frpjump.sessions.OpenSessions
import ru.adsrv.frpjump.sessions.SessionCloser
import ru.adsrv.frpjump.snippets.SnippetStore
import ru.adsrv.frpjump.ssh.*
import ru.adsrv.frpjump.store.SecretBox
import ru.adsrv.frpjump.store.TextStorage
import ru.adsrv.frpjump.tunnel.SessionKind
import ru.adsrv.frpjump.undo.PendingUndo
import ru.adsrv.frpjump.wbcloud.WbTerminalAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flowOf
import ru.adsrv.frpjump.ui.FrpJumpTheme
import ru.adsrv.frpjump.wbcloud.WbTerminalSession
import ru.adsrv.frpjump.wbcloud.WbTerminalTarget

@RunWith(AndroidJUnit4::class)
class WbTerminalScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val args get() = InstrumentationRegistry.getArguments()
    private lateinit var originalConfiguration: Configuration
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
        val resources = compose.activity.resources
        originalConfiguration = Configuration(resources.configuration)
        @Suppress("DEPRECATION")
        resources.updateConfiguration(Configuration(originalConfiguration).apply {
            setLocale(Locale.forLanguageTag(args.getString("chatLocale") ?: "en"))
        }, resources.displayMetrics)
    }

    @After fun restoreConfiguration() {
        @Suppress("DEPRECATION")
        compose.activity.resources.updateConfiguration(originalConfiguration, compose.activity.resources.displayMetrics)
    }

    private class Memory : TextStorage {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
        override fun delete() { text = null }
    }
    private val box = object : SecretBox {
        override fun seal(plain: String): String = error("No persistent secrets")
        override fun open(sealed: String): String = error("No persistent secrets")
        override fun destroy() = Unit
    }

    @Test fun sharedLoginAndTerminalOwnSyntheticSession() {
        val app = compose.activity.application as FrpJumpApp
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.Main)
        val env = SshEnvironment(SshKeyStore(Memory(), box), SshPasswords(Memory(), box), { "synthetic" }, TmuxNames(Memory()))
        val registry = SshSessions(app, app.notices, env, flowOf(emptySet()), scope, hidden = app.pendingUndo.hidden)
        val all = OpenSessions(registry.through, registry::throughNow, flowOf(emptyList()), { emptyList() }, app.pendingUndo.hidden)
        val closer = SessionCloser(app.pendingUndo, closeTerminal = { registry.close(it) }, closeMqtt = {})
        val keyLogin = KeyLoginFlow(KeyInstaller(env, registry), scope)
        val snippets = SnippetStore(Memory(), Memory())
        val socket = Socket()
        val connection = WbTerminalSession().apply {
            attach(socket)
            listener.onOpen(socket, Response.Builder().request(socket.request()).protocol(Protocol.HTTP_1_1).code(101).message("synthetic").build())
        }
        val target = WbTerminalTarget("cloud", "org", "id-1", "WB-001", "Controller")
        var id by mutableStateOf<Int?>(null)
        var openedUser: String? = null
        var openedPassword: String? = null
        var asked: ru.adsrv.frpjump.ssh.TerminalTab? = null
        var quote: String? = "not-called"
        compose.setContent {
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration,
                LocalActivityResultRegistryOwner provides compose.activity,
            ) {
                FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                    val current = id
                    if (current == null) SshLoginDialog(target.title, SshLogin(method = SshAuthMethod.PASSWORD), { false },
                        onConnect = { _, _, _, _ -> }, onDismiss = {}, confirmLabel = localized.getString(R.string.wb_sign_in),
                        wb = WbLoginDialog(onConnect = { user, auth, _ ->
                            openedUser = user
                            openedPassword = (auth as WbTerminalAuth.Password).value
                            id = registry.openWb(target, user, opener = {
                                connection.listener.onMessage(socket, "synthetic@controller:~$ ".encodeUtf8())
                                connection
                            }).id
                        }, hasPasswordToForget = { false }, onForgetPassword = {}))
                    else TerminalScreen(registry, all, snippets, app.pendingUndo, closer, emptyMap(), initialId = current,
                        onBack = {}, onAskAssistant = { tab, text -> asked = tab; quote = text }, onOpenFiles = {}, rememberLogin = { _, _ -> }, keyLogin = keyLogin, keyLoginTarget = { null })
                }
            }
        }
        val password = compose.onNode(hasSetTextAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        password.performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(localized.getString(R.string.ssh_user), useUnmergedTree = true).assertExists()
        capture("wb-terminal-login")
        password.performTextInput("synthetic-password")
        compose.onNodeWithText(localized.getString(R.string.wb_sign_in)).performClick()
        compose.waitUntil(5_000) { openedUser != null && registry.ownerTabs.value.firstOrNull()?.state?.value == SshState.Open }
        assertEquals("root", openedUser)
        assertEquals("synthetic-password", openedPassword)
        compose.onNodeWithContentDescription("root · Controller · 1, " + localized.getString(R.string.terminal_state_open)).assertIsDisplayed()
        capture("wb-terminal-open")
        compose.onNodeWithContentDescription(localized.getString(R.string.more)).performClick()
        compose.onNodeWithTag("terminal_ask_assistant").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(id, asked?.id); assertNull(quote) }
        compose.onNodeWithContentDescription("root · Controller · 1, " + localized.getString(R.string.terminal_state_open)).performClick()
        compose.onNodeWithText(localized.getString(R.string.terminal_close_session)).performClick()
        compose.runOnIdle { app.pendingUndo.commit(PendingUndo.sessionKey(SessionKind.TERMINAL, id!!)) }
        compose.waitUntil(5_000) { socket.cancelled.get() }
        job.cancel()
    }

    @Test fun vaultKeyDisclosureCancelAndConfirmUseExactChoice() {
        val key = SshKeyChoice(SshKeySlot.PHONE, "ssh-ed25519 YWJj synthetic", "revision")
        var selected: SshKeyChoice? = null
        var selectedUser: String? = null
        var remembered = true
        compose.setContent {
            CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides localized.resources.configuration,
                LocalActivityResultRegistryOwner provides compose.activity) {
                FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                    SshLoginDialog("Controller", SshLogin(method = SshAuthMethod.KEY), { false },
                        onConnect = { _, _, _, _ -> }, onDismiss = {}, confirmLabel = localized.getString(R.string.wb_sign_in),
                        wb = WbLoginDialog(onConnect = { _, _, _ -> }, hasPasswordToForget = { false }, onForgetPassword = {}, keys = listOf(key),
                            onKey = { user, choice, remember -> selectedUser = user; selected = choice; remembered = remember }))
                }
            }
        }
        compose.onNodeWithText(localized.getString(R.string.phone_key)).performScrollTo().performClick()
        capture("wb-vault-key-choice")
        compose.onNodeWithText(localized.getString(R.string.wb_sign_in)).performClick()
        compose.onNodeWithText(localized.getString(R.string.wb_key_consent_title)).assertIsDisplayed()
        capture("wb-vault-key-disclosure")
        compose.onAllNodesWithText(localized.getString(R.string.cancel)).onLast().performClick()
        assertNull(selected)
        compose.onNodeWithText(localized.getString(R.string.wb_sign_in)).performClick()
        compose.onNodeWithText(localized.getString(R.string.key_transfer_continue)).performClick()
        assertEquals(key, selected)
        assertEquals("root", selectedUser)
        assertFalse(remembered)
    }

    @Test fun failedAdmissionKeepsEndedTabAndAdmittedChannelReplacesIt() {
        val app = compose.activity.application as FrpJumpApp
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.Main)
        val env = SshEnvironment(SshKeyStore(Memory(), box), SshPasswords(Memory(), box), { "synthetic" }, TmuxNames(Memory()))
        val registry = SshSessions(app, app.notices, env, flowOf(emptySet()), scope, hidden = app.pendingUndo.hidden)
        val target = WbTerminalTarget("cloud", "org", "id-1", "WB-001", "Controller")
        lateinit var old: ru.adsrv.frpjump.ssh.WbTransport
        compose.runOnIdle { old = registry.openWb(target, "root", opener = { throw java.io.IOException("synthetic refusal") }) }
        compose.waitUntil(5_000) { old.state.value is SshState.Ended }
        compose.runOnIdle {
            try {
                registry.openWb(target, "root", replaceId = old.id, opener = { throw java.io.IOException("synthetic refusal") })
                org.junit.Assert.fail("Replacement must be admitted first")
            } catch (_: IllegalArgumentException) { }
        }
        assertEquals(old, registry.ownerTabs.value.single())
        val socket = Socket()
        val connection = WbTerminalSession().apply {
            attach(socket)
            listener.onOpen(socket, Response.Builder().request(socket.request()).protocol(Protocol.HTTP_1_1).code(101).message("synthetic").build())
        }
        val admitted = kotlinx.coroutines.runBlocking { ru.adsrv.frpjump.wbcloud.wbAdmittedChannel({ true }) { connection } }
        compose.runOnIdle {
            val replacement = registry.openWb(target, "root", replaceId = old.id, first = admitted, opener = { error("not used") })
            assertEquals(replacement, registry.ownerTabs.value.single())
            assertEquals(SshState.Open, replacement.state.value)
            registry.close(replacement.id)
        }
        job.cancel()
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
