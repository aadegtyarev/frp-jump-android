package ru.adsrv.frpjump.ui.files

import androidx.activity.ComponentActivity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Locale
import org.junit.Before
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.adsrv.frpjump.FrpJumpApp
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.files.*
import ru.adsrv.frpjump.profiles.ProfilesState
import ru.adsrv.frpjump.ui.FrpJumpTheme
import ru.adsrv.frpjump.ui.settings.ProfileInformationFixture

@RunWith(AndroidJUnit4::class)
class WbFilesScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val args get() = InstrumentationRegistry.getArguments()

    @Before fun configureDisplay() {
        val landscape = args.getString("composerOrientation") == "landscape"
        val expected = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        compose.activityRule.scenario.onActivity {
            it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (compose.activity.resources.configuration.orientation != expected && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
        assertEquals(expected, compose.activity.resources.configuration.orientation)
        args.getString("chatLocale")?.let { lang ->
            val resources = compose.activity.resources
            val config = Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }
            @Suppress("DEPRECATION")
            resources.updateConfiguration(config, resources.displayMetrics)
        }
        assertEquals(args.getString("composerFontScale")?.toFloat() ?: 1f, compose.activity.resources.configuration.fontScale, 0.01f)
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        runCatching { InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(350, 3_000) }
        val suffix = "${args.getString("chatLocale") ?: "en"}-${args.getString("composerOrientation") ?: "portrait"}-font${args.getString("composerFontScale") ?: "1.0"}"
        val image = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        File(compose.activity.getExternalFilesDir(null), "$name-$suffix.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    @Test fun sharedScreenBrowsesAndPreviewsReadOnlyCloudFiles() {
        val app = compose.activity.application as FrpJumpApp
        val fixture = ProfileInformationFixture()
        @Suppress("UNCHECKED_CAST")
        val profiles = app.profiles.javaClass.getDeclaredField("_state").apply { isAccessible = true }
            .get(app.profiles) as MutableStateFlow<ProfilesState>
        val oldState = profiles.value
        val access = MutableStateFlow(true)
        val closed = AtomicBoolean()
        val reads = AtomicInteger()
        val bytes = "synthetic preview\n".toByteArray()
        val fakeFs = object : RemoteFs {
            override fun canonicalize(path: String) = path
            override fun list(path: String) = when (path) {
                "/" -> listOf("folder" to RemoteAttrs(NodeKind.DIR))
                "/folder" -> listOf("readme.txt" to RemoteAttrs(NodeKind.FILE, size = bytes.size.toLong()))
                else -> throw RemoteRefusal(Refusal.NO_SUCH)
            }
            override fun stat(path: String) = lstat(path)
            override fun lstat(path: String) = if (path == "/folder/readme.txt") RemoteAttrs(NodeKind.FILE, bytes.size.toLong()) else RemoteAttrs(NodeKind.DIR)
            override fun readlink(path: String): String = throw RemoteRefusal(Refusal.OTHER)
            override fun openRead(path: String): RemoteRead {
                check(path == "/folder/readme.txt")
                reads.incrementAndGet()
                return RemoteRead(ByteArrayInputStream(bytes), bytes.size.toLong())
            }
            override fun createExclusive(path: String): OutputStream = error("read-only")
            override fun rename(from: String, to: String) = error("read-only")
            override fun remove(path: String) = error("read-only")
        }
        var session: FilesSession? = null
        try {
            compose.runOnUiThread {
                profiles.value = oldState.copy(runtimes = oldState.runtimes + ("work" to fixture.state.value.runtimes.getValue("work")))
                val target = WbFilesTarget("work", "org", "serial", "Controller", "root", access) {
                    object : WbFilesConnection {
                        override val fs = fakeFs
                        override fun close() { closed.set(true) }
                    }
                }
                session = FilesSession(app, app.fileTargets.putWb(target))
            }
            val files = checkNotNull(session)
            compose.setContent { FrpJumpTheme { FilesScreen(files, onBack = { files.close() }) } }
            compose.waitUntil(5_000) { files.state.value.status == FilesStatus.Ready }
            compose.onNodeWithText("folder").assertIsDisplayed()
            capture("wb-files-root")
            compose.onNodeWithText("folder").performClick()
            compose.waitUntil(5_000) { files.state.value.path == "/folder" }
            compose.onNodeWithContentDescription(compose.activity.getString(R.string.files_upload)).assertDoesNotExist()
            compose.onNodeWithContentDescription(compose.activity.getString(R.string.files_search)).performClick()
            compose.onNode(hasSetTextAction()).performTextInput("readme")
            compose.onNodeWithText(compose.activity.getString(R.string.files_search_subfolders)).assertDoesNotExist()
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText("readme.txt").assertIsDisplayed().performClick()
            compose.onNodeWithText(compose.activity.getString(R.string.files_open)).performClick()
            compose.waitUntil(5_000) { reads.get() == 1 }
            val viewerSearch = compose.activity.getString(R.string.viewer_search)
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription(viewerSearch).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription(viewerSearch).assertIsDisplayed()
            capture("wb-files-preview")
            assertNull(files.tunnel)
            compose.runOnUiThread { files.close() }
            compose.waitUntil(5_000) { closed.get() }
            assertTrue(closed.get())
        } finally {
            compose.runOnUiThread {
                session?.close()
                profiles.value = oldState
            }
            fixture.close()
        }
    }
}
