package ru.adsrv.frpjump.ui.enroll

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.ui.FrpJumpTheme
import ru.adsrv.frpjump.wbcloud.WbSignInFailure
import ru.adsrv.frpjump.wbcloud.WbSignInReason

@RunWith(AndroidJUnit4::class)
class WbCloudEntryUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun text(id: Int) = compose.activity.getString(id)

    @Before fun configureDisplay() {
        val args = InstrumentationRegistry.getArguments()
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

    @Test fun choiceSignInSecondFactorBackAndConfirm() {
        val calls = mutableListOf<Triple<String, String, String?>>()
        val done = AtomicInteger()
        compose.setContent {
            var cloud by remember { mutableStateOf(false) }
            FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                if (cloud) WbSignIn(onBack = { cloud = false }, onDone = { done.incrementAndGet() }, authenticate = { email, password, code ->
                    calls.add(Triple(email, password, code))
                    if (code == null) throw WbSignInFailure(WbSignInReason.SECOND_FACTOR)
                }) else ProviderChoice(onFrp = {}, onCloud = { cloud = true }, onBack = {})
            }
        }
        compose.onNodeWithText("WB Cloud").assertIsDisplayed()
        capture("wb-choice")
        compose.onNodeWithText("WB Cloud").performClick()
        compose.onNodeWithText(text(R.string.wb_email)).assertIsDisplayed()
        capture("wb-login")
        compose.onNodeWithText(text(R.string.wb_email)).performTextInput("person@example.invalid")
        compose.onNodeWithText(text(R.string.wb_password)).performTextInput("synthetic-password")
        compose.onNodeWithText(text(R.string.wb_sign_in)).performClick()
        compose.onNodeWithText(text(R.string.wb_confirm_title)).assertIsDisplayed()
        capture("wb-otp")
        back()
        compose.onNodeWithText(text(R.string.wb_email)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.wb_sign_in)).performClick()
        compose.onNodeWithText(text(R.string.wb_code)).performTextInput("123456")
        compose.onNodeWithText(text(R.string.wb_confirm), useUnmergedTree = false).performClick()
        compose.waitUntil(5_000) { done.get() == 1 }
        assertEquals(listOf(
            Triple("person@example.invalid", "synthetic-password", null),
            Triple("person@example.invalid", "synthetic-password", null),
            Triple("person@example.invalid", "synthetic-password", "123456"),
        ), calls)
    }

    @Test fun populatedSignInShowsServiceError() {
        compose.setContent {
            FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                WbSignIn(onBack = {}, onDone = {}, authenticate = { _, _, _ ->
                    throw WbSignInFailure(WbSignInReason.SERVICE)
                })
            }
        }
        compose.onNodeWithText(text(R.string.wb_email)).performSemanticsAction(SemanticsActions.OnAutofillText) { it(AnnotatedString("person@example.invalid")) }
        compose.onNodeWithText(text(R.string.wb_password)).performSemanticsAction(SemanticsActions.OnAutofillText) { it(AnnotatedString("synthetic-password")) }
        compose.onNodeWithText(text(R.string.wb_sign_in)).performClick()
        compose.onNodeWithText(text(R.string.wb_service_failed)).assertIsDisplayed()
        capture("wb-login-error")
    }

    @Test fun leavingHeldLoginCancelsIt() {
        val entered = AtomicBoolean()
        val cancelled = AtomicBoolean()
        val done = AtomicInteger()
        val left = AtomicInteger()
        compose.setContent {
            FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                WbSignIn(onBack = { left.incrementAndGet() }, onDone = { done.incrementAndGet() }, authenticate = { _, _, _ ->
                    entered.set(true)
                    try { awaitCancellation() } finally { cancelled.set(true) }
                })
            }
        }
        compose.onNodeWithText(text(R.string.wb_email)).performTextInput("person@example.invalid")
        compose.onNodeWithText(text(R.string.wb_password)).performTextInput("synthetic-password")
        compose.onNodeWithText(text(R.string.wb_sign_in)).performClick()
        compose.waitUntil(5_000) { entered.get() }
        back()
        compose.waitUntil(5_000) { cancelled.get() }
        assertEquals(1, left.get())
        assertEquals(0, done.get())
    }

    @Test fun backWaitsForTheLocalActivationCommit() {
        val entered = AtomicBoolean()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val done = AtomicInteger()
        val left = AtomicInteger()
        compose.setContent {
            FrpJumpTheme(mode = ru.adsrv.frpjump.settings.ThemeMode.DARK) {
                WbSignIn(onBack = { left.incrementAndGet() }, onDone = { done.incrementAndGet() },
                    authenticate = { _, _, _ -> }, activate = { entered.set(true); release.await() })
            }
        }
        compose.onNodeWithText(text(R.string.wb_email)).performTextInput("person@example.invalid")
        compose.onNodeWithText(text(R.string.wb_password)).performTextInput("synthetic-password")
        compose.onNodeWithText(text(R.string.wb_sign_in)).performClick()
        compose.waitUntil(5_000) { entered.get() }
        back()
        assertEquals(0, left.get())
        assertEquals(0, done.get())
        release.complete(Unit)
        compose.waitUntil(5_000) { done.get() == 1 }
    }

    private fun back() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        runCatching { instrumentation.uiAutomation.waitForIdle(350, 3_000) }
        val config = compose.activity.resources.configuration
        val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        val file = File(instrumentation.targetContext.externalCacheDir, "$name-${config.orientation}-${config.fontScale}.png")
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
}
