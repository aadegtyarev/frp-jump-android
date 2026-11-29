package ru.adsrv.frpjump.ui.ssh

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.termux.terminal.RemoteTerminal
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalInputIsolationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class Sink : ByteArrayOutputStream() {
        @Synchronized fun text() = toString("UTF-8")
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> stub(type: Class<T>): T = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
        when (method.returnType) {
            java.lang.Boolean.TYPE -> false
            java.lang.Float.TYPE -> 1f
            java.lang.Integer.TYPE -> 0
            else -> null
        }
    } as T

    @Test fun lateInputConnectionCannotWriteToAnotherTerminal() {
        for (direct in listOf(false, true)) {
            val firstSink = Sink()
            val secondSink = Sink()
            val firstFeed = PipedOutputStream()
            val secondFeed = PipedOutputStream()
            lateinit var first: RemoteTerminal
            lateinit var second: RemoteTerminal
            lateinit var input: TerminalInput
            lateinit var old: InputConnection
            compose.runOnUiThread {
                val client = stub(TerminalSessionClient::class.java)
                first = RemoteTerminal(client)
                second = RemoteTerminal(client)
                first.pump(PipedInputStream(firstFeed), firstSink) { }
                second.pump(PipedInputStream(secondFeed), secondSink) { }
                val view = TerminalView(compose.activity, null)
                view.setTerminalViewClient(stub(TerminalViewClient::class.java))
                view.setTextSize(24)
                input = TerminalInput(compose.activity, view)
                input.directInput = direct
                val width = View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
                val height = View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY)
                input.measure(width, height)
                input.layout(0, 0, 800, 600)
                input.attachSession(first.session)
                assertNotNull("first terminal emulator", view.mEmulator)
                old = checkNotNull(input.onCreateInputConnection(EditorInfo()))
                if (direct) old.setComposingText("first", 1) else old.commitText("first", 1)
            }
            compose.waitUntil(5_000) { firstSink.text().contains("first") }
            assertEquals("first", firstSink.text())
            compose.runOnUiThread {
                input.attachSession(second.session)
                assertNotNull("second terminal emulator", input.terminal.mEmulator)
                old.commitText("late-canary", 1)
                old.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_X))
                old.closeConnection()
                checkNotNull(input.onCreateInputConnection(EditorInfo())).commitText("second", 1)
            }
            compose.waitUntil(5_000) { secondSink.text().contains("second") }
            assertEquals("first", firstSink.text())
            assertEquals("second", secondSink.text())
            compose.runOnUiThread { first.finish(); second.finish() }
            firstFeed.close()
            secondFeed.close()
        }
    }

    @Test fun middleMouseGestureInvokesPasteOnceAndHonoursInputGuard() {
        compose.runOnUiThread {
            val input = TerminalInput(compose.activity, TerminalView(compose.activity, null))
            var allowed = true
            var pastes = 0
            input.inputAllowed = { allowed }
            input.onMiddlePaste = { pastes++ }
            fun mouse(action: Int, buttons: Int): MotionEvent {
                val properties = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
                val coords = MotionEvent.PointerCoords().apply { x = 1f; y = 1f; pressure = 1f; size = 1f }
                return MotionEvent.obtain(1, 1, action, 1, arrayOf(properties), arrayOf(coords), 0, buttons,
                    1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
            }
            fun touch(action: Int, buttons: Int) = mouse(action, buttons).let { event ->
                try { input.dispatchTouchEvent(event) } finally { event.recycle() }
            }
            fun generic(action: Int, buttons: Int) = mouse(action, buttons).let { event ->
                try { input.dispatchGenericMotionEvent(event) } finally { event.recycle() }
            }
            touch(MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_TERTIARY)
            generic(MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.BUTTON_TERTIARY)
            generic(MotionEvent.ACTION_BUTTON_RELEASE, MotionEvent.BUTTON_TERTIARY)
            assertTrue(touch(MotionEvent.ACTION_MOVE, MotionEvent.BUTTON_TERTIARY))
            assertEquals(1, pastes)
            generic(MotionEvent.ACTION_BUTTON_RELEASE, 0)
            touch(MotionEvent.ACTION_UP, 0)
            assertEquals(1, pastes)
            allowed = false
            touch(MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_TERTIARY)
            touch(MotionEvent.ACTION_UP, 0)
            assertEquals(1, pastes)
            assertFalse(input.inputAllowed())
        }
    }
}
