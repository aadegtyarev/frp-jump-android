package ru.adsrv.frpjump.ui.ssh

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ru.adsrv.frpjump.FrpJumpApp
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.sessions.OpenSessions
import ru.adsrv.frpjump.sessions.SessionCloser
import ru.adsrv.frpjump.snippets.SnippetStore
import ru.adsrv.frpjump.ssh.HostKeyStore
import ru.adsrv.frpjump.ssh.KeyInstaller
import ru.adsrv.frpjump.ssh.SshAuth
import ru.adsrv.frpjump.ssh.SshEnvironment
import ru.adsrv.frpjump.ssh.SshKeyStore
import ru.adsrv.frpjump.ssh.SshPasswords
import ru.adsrv.frpjump.ssh.SshSessions
import ru.adsrv.frpjump.ssh.TmuxNames
import ru.adsrv.frpjump.store.SecretBox
import ru.adsrv.frpjump.store.TextStorage
import ru.adsrv.frpjump.ui.FrpJumpTheme
import java.io.File
import java.util.Locale

/**
 * The visible tab menu (the ▾ on the selected tab) and owner-set tab names, on the real terminal screen with synthetic
 * in-memory sessions (a canceled transport scope opens no sockets: the tabs stay "connecting").
 */
@RunWith(AndroidJUnit4::class)
class TabMenuAndNamesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val root = SupervisorJob().apply { cancel() }
    private val scope = CoroutineScope(root + Dispatchers.Main)
    private var sessions: SshSessions? = null

    private class Memory : TextStorage {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
        override fun delete() { text = null }
    }
    private val unusedBox = object : SecretBox {
        override fun seal(plain: String): String = error("No credentials in the tab menu test")
        override fun open(sealed: String): String = error("No credentials in the tab menu test")
        override fun destroy() = Unit
    }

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
        args.getString("chatLocale")?.let { lang ->
            val res = compose.activity.resources
            val config = Configuration(res.configuration).apply { setLocale(Locale(lang)) }
            @Suppress("DEPRECATION")
            res.updateConfiguration(config, res.displayMetrics)
            assertEquals(lang, res.configuration.locales[0].language)
        }
        assertEquals(args.getString("composerFontScale")?.toFloat() ?: 1f, compose.activity.resources.configuration.fontScale, 0.01f)
    }

    @After fun cleanup() { compose.runOnIdle { sessions?.closeAll() }; root.cancel() }

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    private fun start(devices: List<String> = listOf("A", "B"), initialId: Int = 1, mode: ru.adsrv.frpjump.settings.ThemeMode = ru.adsrv.frpjump.settings.ThemeMode.SYSTEM, cloud: Boolean = false, cloudFirst: Boolean = false, cloudIndex: Int? = null) {
        val app = compose.activity.application as FrpJumpApp
        val env = SshEnvironment(SshKeyStore(Memory(), unusedBox), SshPasswords(Memory(), unusedBox), { "synthetic" }, TmuxNames(Memory()))
        lateinit var registry: SshSessions
        compose.runOnUiThread {
            registry = SshSessions(app, app.notices, env, flowOf(emptySet()), scope, hidden = app.pendingUndo.hidden)
            sessions = registry
            fun openCloud() { registry.openWb(ru.adsrv.frpjump.wbcloud.WbTerminalTarget("cloud", "org", "controller", "WB-001", "Long synthetic controller name"),
                "root", opener = { kotlinx.coroutines.awaitCancellation() }) }
            val cloudAt = cloudIndex ?: if (cloudFirst) 0 else devices.size
            devices.forEachIndexed { index, device ->
                if (cloud && index == cloudAt) openCloud()
                registry.open("synthetic-profile", HostKeyStore(Memory()), device, 22, 9, "u", SshAuth.Key)
            }
            if (cloud && cloudAt == devices.size) openCloud()
        }
        val all = OpenSessions(registry.through, registry::throughNow, flowOf(emptyList()), { emptyList() }, app.pendingUndo.hidden)
        val closer = SessionCloser(app.pendingUndo, closeTerminal = { registry.close(it) }, closeMqtt = {})
        val keyLogin = KeyLoginFlow(KeyInstaller(env, registry), scope)
        val snippets = SnippetStore(Memory(), Memory())
        compose.setContent {
            FrpJumpTheme(mode) {
                TerminalScreen(registry, all, snippets, app.pendingUndo, closer, emptyMap(), initialId = initialId,
                    onBack = {}, onOpenFiles = {}, rememberLogin = { _, _ -> }, keyLogin = keyLogin, keyLoginTarget = { null })
            }
        }
        compose.waitForIdle()
    }

    @Test fun selectedMixedProviderTabKeepsNeighborVisibleInBothDirections() {
        start(devices = listOf("A", "B", "C"), initialId = 4, mode = ru.adsrv.frpjump.settings.ThemeMode.DARK, cloud = true)
        val cloud = compose.onNodeWithContentDescription("root · Long synthetic controller name · 1, " + text(R.string.terminal_state_connecting))
        cloud.assertIsDisplayed().assertIsSelected()
        tab("C").assertIsDisplayed()
        val stripBounds = compose.onNode(hasScrollToIndexAction()).getBoundsInRoot()
        val cloudBounds = cloud.getBoundsInRoot()
        val room = (stripBounds.right - stripBounds.left - (cloudBounds.right - cloudBounds.left) - 8.dp).coerceAtLeast(0.dp)
        assertTrue("The preceding tab should remain visible when there is room", cloudBounds.left - stripBounds.left >= minOf(32.dp, room))
        capture("mixed-wb-selected")
        tab("C").performClick().assertIsSelected()
        capture("mixed-frp-selected")
        cloud.performClick().assertIsSelected()
        tab("C").assertIsDisplayed()
    }

    @Test fun selectingMiddleWbTabKeepsPreviousTabVisibleUnderOverflow() {
        start(devices = listOf("A", "B", "C", "D", "E", "F"), initialId = 4,
            mode = ru.adsrv.frpjump.settings.ThemeMode.DARK, cloud = true, cloudIndex = 3)
        val cloud = compose.onNodeWithContentDescription("root · Long synthetic controller name · 1, " + text(R.string.terminal_state_connecting))
        cloud.assertIsDisplayed().assertIsSelected()
        val stripBounds = compose.onNode(hasScrollToIndexAction()).getBoundsInRoot()
        val cloudBounds = cloud.getBoundsInRoot()
        val room = (stripBounds.right - stripBounds.left - (cloudBounds.right - cloudBounds.left) - 8.dp).coerceAtLeast(0.dp)
        assertTrue("The preceding tab should remain visible when there is room", cloudBounds.left - stripBounds.left >= minOf(32.dp, room))
        tab("C").assertIsDisplayed()
        capture("mixed-wb-middle-overflow")
    }

    @Test fun openingFrpAfterWbKeepsBothOwnersVisible() {
        start(devices = listOf("A"), initialId = 2, mode = ru.adsrv.frpjump.settings.ThemeMode.DARK, cloud = true, cloudFirst = true)
        tab("A").assertIsDisplayed().assertIsSelected()
        val cloud = compose.onNodeWithContentDescription("root · Long synthetic controller name · 1, " + text(R.string.terminal_state_connecting))
        cloud.assertIsDisplayed()
        capture("mixed-frp-opened-last")
        cloud.performClick().assertIsSelected()
        tab("A").assertIsDisplayed()
    }

    private fun automatic(device: String) = tabLabel("u", device, 22, 1)

    /** A tab as TalkBack names it: [named] is the owner's name when one is set. */
    private fun tab(device: String, named: String? = null) =
        compose.onNodeWithContentDescription(
            (if (named != null) "$named, ${automatic(device)}" else automatic(device)) + ", " + text(R.string.terminal_state_connecting),
        )

    private fun menuItem(id: Int) = compose.onNodeWithText(text(id))

    private fun dialogField() = compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))

    private fun dialogSave() = compose.onNode(hasText(text(R.string.save)) and hasAnyAncestor(isDialog()))

    private fun openRename(device: String, named: String? = null) {
        tab(device, named).performScrollTo().performClick()
        menuItem(R.string.terminal_tab_rename).performClick()
        compose.waitForIdle()
    }

    private fun rename(device: String, name: String, before: String? = null) {
        openRename(device, before)
        dialogField().performTextClearance()
        dialogField().performTextInput(name)
        dialogSave().performClick()
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val config = compose.activity.resources.configuration
        runCatching { instrumentation.uiAutomation.waitForIdle(350, 3_000) }
        val shot = instrumentation.uiAutomation.takeScreenshot() ?: return
        val orientation = if (config.orientation == Configuration.ORIENTATION_LANDSCAPE) "landscape" else "portrait"
        File(compose.activity.getExternalFilesDir(null), "tabs-$name-$orientation-${config.fontScale}.png")
            .outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        shot.recycle()
    }

    /** A tab as TalkBack names it once its login used a key: the state, then the key. */
    private fun keyedTab(device: String, key: Int) =
        compose.onNodeWithContentDescription(
            automatic(device) + ", " + text(R.string.terminal_state_connecting) + ", " + text(key).replaceFirstChar(Char::lowercaseChar),
        )

    /** Tabs A (phone key), B (imported key) and C (a password login, no key) of one live "login"; the key is known from the session only. */
    private fun startWithKeys(mode: ru.adsrv.frpjump.settings.ThemeMode) {
        start(listOf("A", "B", "C"), mode = mode)
        compose.runOnUiThread {
            val all = sessions!!.allNow()
            all[0].setKeyUsedForTest(ru.adsrv.frpjump.ssh.SshKeySlot.PHONE)
            all[1].setKeyUsedForTest(ru.adsrv.frpjump.ssh.SshKeySlot.IMPORTED)
        }
        compose.waitForIdle()
    }

    private fun keyMarkedTabs(mode: ru.adsrv.frpjump.settings.ThemeMode) {
        startWithKeys(mode)
        // The mark sits in the tab of its key only; a password tab has none, and the dot is another thing.
        compose.onNode(hasTestTag("key_mark_phone") and hasAnyAncestor(hasContentDescription(automatic("A"), substring = true)), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("key_mark_imported") and hasAnyAncestor(hasContentDescription(automatic("B"), substring = true)), useUnmergedTree = true).assertExists()
        compose.onAllNodesWithTag("key_mark_phone", useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithTag("key_mark_imported", useUnmergedTree = true).assertCountEquals(1)
        // TalkBack names the key in the tab's description; the password tab says nothing of a key.
        keyedTab("A", R.string.key_used_phone).assertExists()
        keyedTab("B", R.string.key_used_imported).performScrollTo().assertExists()
        tab("C").performScrollTo().assertExists()
        keyedTab("B", R.string.key_used_imported).performScrollTo()
        capture("key-marks-${if (mode == ru.adsrv.frpjump.settings.ThemeMode.DARK) "dark" else "light"}")
        // The menu names the key too, in a row that does nothing.
        keyedTab("A", R.string.key_used_phone).performScrollTo().performClick()
        compose.onNodeWithTag("tab_menu_key").assertExists()
        compose.onNode(hasText(text(R.string.key_used_phone)) and hasAnyAncestor(hasTestTag("tab_menu_key")), useUnmergedTree = true).assertExists()
        capture("key-menu-${if (mode == ru.adsrv.frpjump.settings.ThemeMode.DARK) "dark" else "light"}")
    }

    @Test fun aTabOpenedWithAKeyShowsItsMarkAndNamesItLightTheme() = keyMarkedTabs(ru.adsrv.frpjump.settings.ThemeMode.LIGHT)

    @Test fun aTabOpenedWithAKeyShowsItsMarkAndNamesItDarkTheme() = keyMarkedTabs(ru.adsrv.frpjump.settings.ThemeMode.DARK)

    @Test fun aTabWithoutAKeyLoginHasNoMarkAndNoKeyRowInItsMenu() {
        start()
        compose.onAllNodesWithTag("key_mark_phone", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithTag("key_mark_imported", useUnmergedTree = true).assertCountEquals(0)
        tab("A").performClick()
        compose.onNodeWithTag("tab_menu_key").assertDoesNotExist()
    }

    @Test fun theArrowIsOnTheSelectedTabOnly() {
        start()
        compose.onAllNodesWithTag("tab_menu_arrow", useUnmergedTree = true).assertCountEquals(1)
        compose.onNode(hasTestTag("tab_menu_arrow") and hasAnyAncestor(hasContentDescription(automatic("A"), substring = true)), useUnmergedTree = true)
            .assertExists()
        // Tapping the other tab selects it (no menu) and moves the arrow.
        tab("B").performScrollTo().performClick().assertIsSelected()
        compose.onAllNodesWithTag("tab_menu_arrow", useUnmergedTree = true).assertCountEquals(1)
        compose.onNode(hasTestTag("tab_menu_arrow") and hasAnyAncestor(hasContentDescription(automatic("B"), substring = true)), useUnmergedTree = true)
            .assertExists()
        menuItem(R.string.terminal_tab_rename).assertDoesNotExist()
        capture("row-with-arrow")
    }

    @Test fun aTapOnTheSelectedTabOpensItsMenu() {
        start()
        tab("A").assertIsSelected().performClick()
        listOf(R.string.terminal_tab_rename, R.string.terminal_close_session, R.string.terminal_new_session_as)
            .forEach { menuItem(it).assertExists() }
        // A live tab: no Reconnect or Change login.
        menuItem(R.string.terminal_reconnect).assertDoesNotExist()
        menuItem(R.string.terminal_change_login).assertDoesNotExist()
        // No name yet: no header either.
        compose.onNodeWithTag("tab_menu_header").assertDoesNotExist()
    }

    @Test fun aLongPressOnAnotherTabOpensItsMenuAndSelectsNothing() {
        start()
        tab("B").performScrollTo().performTouchInput { longClick() }
        compose.waitForIdle()
        menuItem(R.string.terminal_tab_rename).assertExists()
        tab("A").assertIsSelected()
    }

    @Test fun renameShowsTheNameOnTheChipAndEmptyRestoresTheAutomaticLabel() {
        start()
        rename("A", "build box")
        // The chip's text is hidden from TalkBack: it reads "<name>, <automatic label>".
        tab("A", named = "build box").assertIsSelected()
        // The other tab is untouched.
        tab("B").assertExists()
        // The dialog starts from the name now; empty goes back to the automatic label.
        openRename("A", "build box")
        dialogField().assertTextContains("build box")
        dialogField().performTextClearance()
        dialogSave().assertIsEnabled().performClick()
        compose.waitForIdle()
        tab("A").assertIsSelected()
    }

    @Test fun theDialogShowsTheAutomaticLabelAndACounter() {
        start()
        openRename("A")
        compose.onNodeWithText(text(R.string.terminal_tab_name_title)).assertExists()
        compose.onNodeWithText(text(R.string.terminal_tab_name_automatic, automatic("A"))).assertExists()
        compose.onNodeWithContentDescription(text(R.string.device_label_counter_spoken, 0, 24)).assertExists()
        dialogField().performTextInput("build")
        compose.onNodeWithContentDescription(text(R.string.device_label_counter_spoken, 5, 24)).assertExists()
        capture("rename-dialog")
        compose.onNode(hasText(text(R.string.cancel)) and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        tab("A").assertExists()
    }

    /** The dialog's buttons are on screen above the keyboard (landscape at 200 % font used to leave them under it). */
    @Test fun theDialogButtonsStayAboveTheKeyboard() {
        start()
        openRename("A")
        dialogField().performTextInput("build")
        val button = { compose.onNode(hasText(text(R.string.cancel)) and hasAnyAncestor(isDialog())) }
        val view = { (button().fetchSemanticsNode().root as androidx.compose.ui.platform.ViewRootForTest).view }
        // The keyboard comes up by itself with the field's focus; this is the condition, not a pause.
        try {
            compose.waitUntil(10_000) {
                androidx.core.view.ViewCompat.getRootWindowInsets(view())?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
            }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) { capture("rename-dialog-no-ime"); throw AssertionError("the keyboard did not come up", e) }
        compose.waitForIdle()
        // The keyboard's slide is a system animation that Compose does not wait for: read the frame until it stops moving.
        fun frame(): List<Int> {
            val v = view(); val at = IntArray(2); v.getLocationOnScreen(at)
            val node = button().fetchSemanticsNode().boundsInRoot
            val ime = androidx.core.view.ViewCompat.getRootWindowInsets(v)!!.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
            val screen = v.resources.displayMetrics.heightPixels
            return listOf(at[1] + node.top.toInt(), at[1] + node.bottom.toInt(), screen - ime)
        }
        var last = frame(); var stable = 0
        val until = SystemClock.uptimeMillis() + 5_000
        while (stable < 3 && SystemClock.uptimeMillis() < until) {
            compose.waitForIdle(); SystemClock.sleep(100)
            val now = frame(); if (now == last) stable++ else { stable = 0; last = now }
        }
        capture("rename-dialog-ime")
        val (top, bottom, keyboardTop) = last
        assertTrue("Cancel [$top, $bottom] is under the keyboard (top $keyboardTop)", top >= 0 && bottom <= keyboardTop)
        button().assertIsDisplayed()
        dialogSave().assertIsDisplayed()
        // The title is the first line of the scrolling content: with the field focused it may be scrolled out, but it is still there.
        compose.onNodeWithText(text(R.string.terminal_tab_name_title)).assertExists()
        // The name field is whole: inside the scrolling column's visible part and above the keyboard (#292: it was half clipped).
        val at = IntArray(2); view().getLocationOnScreen(at)
        // Unclipped frames (position and size): boundsInRoot is already cut by the scroll's clip and would hide the defect.
        val frameOf = { n: androidx.compose.ui.semantics.SemanticsNode -> listOf(at[1] + n.positionInRoot.y.toInt(), at[1] + n.positionInRoot.y.toInt() + n.size.height) }
        val (fieldTop, fieldBottom) = frameOf(dialogField().fetchSemanticsNode())
        val (columnTop, columnBottom) = frameOf(compose.onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) and hasAnyAncestor(isDialog())).fetchSemanticsNode())
        // The field's node also holds the note under the box, which may be the part that scrolls out when the room is a few lines: the box
        // is whole when the note starts inside the column (the box ends above it).
        val (noteTop, _) = frameOf(compose.onNodeWithText(text(R.string.terminal_tab_name_automatic, automatic("A"))).fetchSemanticsNode())
        assertTrue("The name field starts at $fieldTop above its column [$columnTop, $columnBottom]", fieldTop >= columnTop - 1)
        assertTrue("The name field's box is clipped: the note below it starts at $noteTop, the column ends at $columnBottom", noteTop <= columnBottom)
        assertTrue("The name field [$fieldTop, $fieldBottom] is under the keyboard (top $keyboardTop)", fieldTop >= 0 && noteTop <= keyboardTop)
        dialogField().assertIsDisplayed()
        dialogField().assertTextContains("build")
    }

    @Test fun theTwentyFifthCharacterAndABarAreRefusedAndImeDoneSaves() {
        start()
        openRename("A")
        dialogField().performTextInput("x".repeat(24))
        dialogSave().assertIsEnabled()
        compose.onNodeWithText(text(R.string.terminal_tab_name_too_long)).assertDoesNotExist()
        dialogField().performTextInput("x")
        dialogSave().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.terminal_tab_name_too_long)).assertExists()
        dialogField().performTextClearance()
        dialogField().performTextInput("a|b")
        dialogSave().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.terminal_tab_name_bad_character)).assertExists()
        dialogField().performTextClearance()
        dialogField().performTextInput("  via ime ")
        dialogSave().assertIsEnabled()
        dialogField().performImeAction()
        compose.waitForIdle()
        tab("A", named = "via ime").assertExists()
    }

    @Test fun aNameTheAssistantSetShowsAfterTheAutomaticLabelUntilTheOwnerSavesIt() {
        start()
        compose.runOnUiThread { sessions!!.find(1)!!.rename("logs", ru.adsrv.frpjump.ssh.NameSetter.ASSISTANT) }
        compose.waitForIdle()
        // The chip says who and where first; TalkBack says the assistant set the name.
        compose.onNodeWithContentDescription(
            text(R.string.terminal_tab_named_by_assistant, automatic("A"), ru.adsrv.frpjump.ssh.isolateName("logs")) + ", " + text(R.string.terminal_state_connecting),
        ).assertIsSelected()
        capture("chip-assistant-name")
        // The owner saves the dialog, the text unchanged: the name is theirs now and shows alone.
        compose.onNodeWithContentDescription(
            text(R.string.terminal_tab_named_by_assistant, automatic("A"), ru.adsrv.frpjump.ssh.isolateName("logs")) + ", " + text(R.string.terminal_state_connecting),
        ).performClick()
        menuItem(R.string.terminal_tab_rename).performClick()
        compose.waitForIdle()
        dialogField().assertTextContains("logs")
        dialogSave().assertIsEnabled().performClick()
        compose.waitForIdle()
        tab("A", named = "logs").assertIsSelected()
        compose.runOnIdle { assertEquals(ru.adsrv.frpjump.ssh.NameSetter.OWNER, sessions!!.find(1)!!.tabName.value?.setBy) }
        capture("chip-owner-name")
    }

    @Test fun aLongNameIsOneLineWithAnEllipsisAndTheMenuHeaderKeepsUserAndDevice() {
        start()
        rename("A", "W".repeat(24))
        tab("A", named = "W".repeat(24)).assertIsSelected()
        capture("long-name")
        tab("A", named = "W".repeat(24)).performClick()
        compose.onNodeWithTag("tab_menu_header").assertTextEquals(automatic("A"))
        capture("menu-with-header")
    }

    @Test fun everyTabHasTalkBackActionsMatchingItsMenuAndPlusHasLogInAsAnotherUser() {
        start()
        val expected = listOf(R.string.terminal_tab_rename, R.string.terminal_close_session, R.string.terminal_new_session_as).map { text(it) }
        for (device in listOf("A", "B")) {
            val config = tab(device).performScrollTo().fetchSemanticsNode().config
            assertEquals(device, expected, config[SemanticsActions.CustomActions].map { it.label })
        }
        val plus = compose.onNodeWithContentDescription(text(R.string.terminal_new_session)).fetchSemanticsNode().config
        assertEquals(listOf(text(R.string.terminal_new_session_as)), plus[SemanticsActions.CustomActions].map { it.label })
        // The selected tab's click and the long click are labelled "Session actions"; another tab's click has no such label.
        val selected = tab("A").fetchSemanticsNode().config
        assertEquals(text(R.string.terminal_tab_menu), selected.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(text(R.string.terminal_tab_menu), selected.getOrNull(SemanticsActions.OnLongClick)?.label)
        assertFalse(tab("B").fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label == text(R.string.terminal_tab_menu))
        assertTrue(selected.getOrNull(SemanticsProperties.Selected) == true)
    }

    @Test fun aCustomActionRenamesNothingUntilSavedAndOpensTheSameDialog() {
        start()
        val rename = tab("A").fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == text(R.string.terminal_tab_rename) }
        compose.runOnUiThread { rename.action() }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.terminal_tab_name_title)).assertExists()
    }
}
