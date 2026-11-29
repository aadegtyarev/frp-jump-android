package ru.adsrv.frpjump.ui.ssh

import android.content.Context
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import com.termux.view.TerminalView
import com.termux.terminal.TerminalSession
import kotlin.math.abs

/**
 * Holds a Termux view and owns its keyboard focus. Normally the keyboard
 * can compose text and Termux sends it on commit when Direct input is off.
 * Settings › Terminal › Direct input defaults to sending changes immediately, useful for shell
 * commands and sticky Ctrl/Alt/Shift. That mode also asks for no suggestions.
 * [TerminalView] is final, so this parent supplies EditorInfo and optionally
 * wraps its connection. Hardware key events pass through in either mode.
 * The terminal stays focusable for selection but hands focus straight back.
 */
class TerminalInput(context: Context, val terminal: TerminalView) : FrameLayout(context) {
    init {
        isFocusable = true
        isFocusableInTouchMode = true
        descendantFocusability = FOCUS_BEFORE_DESCENDANTS
        addView(terminal, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        terminal.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                if (onEditorKeyboard == null) requestFocus()
                else if (keyboardOnTap) onEditorKeyboard?.invoke()
            }
        }
    }

    /**
     * Offered each tap (a short touch that did not move) before the view
     * acts on it; true takes it: the view gets a cancel instead of the
     * lift, so it neither clicks (mouse reporting) nor counts a tap; the
     * taker handles focus and the keyboard setting. See [TerminalTap].
     */
    var onTap: ((MotionEvent) -> Boolean)? = null

    /** While Text mode owns the IME, terminal taps must return focus to that editor. */
    var onEditorKeyboard: (() -> Unit)? = null
    var keyboardOnTap: Boolean = false
    var inputAllowed: () -> Boolean = { true }
    var onMiddlePaste: () -> Unit = {}
    private var middleGesture = false
    private var consumeMouseUp = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) consumeMouseUp = false
            if (consumeMouseUp && (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)) {
                consumeMouseUp = false
                return true
            }
            if (!middleGesture && event.actionMasked == MotionEvent.ACTION_DOWN && event.buttonState and MotionEvent.BUTTON_TERTIARY != 0) {
                middleGesture = true
                if (inputAllowed()) onMiddlePaste()
            }
            if (middleGesture || event.buttonState and MotionEvent.BUTTON_TERTIARY != 0) {
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) middleGesture = false
                return true
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) &&
            (middleGesture || event.actionButton == MotionEvent.BUTTON_TERTIARY || event.buttonState and MotionEvent.BUTTON_TERTIARY != 0)) {
            if (!middleGesture && event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS) {
                middleGesture = true
                if (inputAllowed()) onMiddlePaste()
            }
            if (event.actionMasked == MotionEvent.ACTION_CANCEL ||
                (event.actionMasked == MotionEvent.ACTION_BUTTON_RELEASE &&
                    (event.actionButton == MotionEvent.BUTTON_TERTIARY || event.buttonState and MotionEvent.BUTTON_TERTIARY == 0))) {
                middleGesture = false
                consumeMouseUp = true
            }
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var tapX = 0f
    private var tapY = 0f
    private var tapping = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tapX = event.x
                tapY = event.y
                // A tap that ends a selection, or a real mouse, stays the view's.
                tapping = !terminal.isSelectingText && !event.isFromSource(InputDevice.SOURCE_MOUSE)
            }
            MotionEvent.ACTION_MOVE ->
                if (abs(event.x - tapX) > touchSlop || abs(event.y - tapY) > touchSlop) tapping = false
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tapping = false
            MotionEvent.ACTION_UP -> {
                val tap = tapping && !terminal.isSelectingText &&
                    event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()
                tapping = false
                if (tap && onTap?.invoke(event) == true) return true
            }
        }
        return false
    }

    /**
     * Focuses the input and shows the soft keyboard when enabled for a tap; [explicit]
     * for ⌨, so it shows after Back hid it and with a hardware keyboard too.
     */
    fun showKeyboard(explicit: Boolean = false) {
        onEditorKeyboard?.let {
            if (explicit || keyboardOnTap) it()
            return
        }
        requestFocus()
        if (!explicit && !keyboardOnTap) return
        val flags = if (explicit) 0 else InputMethodManager.SHOW_IMPLICIT
        context.getSystemService(InputMethodManager::class.java).showSoftInput(this, flags)
    }

    fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
    }

    private val inertConnection = object : BaseInputConnection(View(context), true) {
        override fun sendKeyEvent(event: KeyEvent): Boolean = false
    }
    private var activeConnection: InputConnectionWrapper? = null

    fun finishComposition() {
        activeConnection?.let { connection ->
            connection.finishComposingText()
            connection.setTarget(inertConnection)
        }
        activeConnection = null
    }

    fun attachSession(session: TerminalSession) {
        if (terminal.currentSession === session) return
        finishComposition()
        terminal.stopTextSelectionMode()
        terminal.attachSession(session)
        if (isFocused && onEditorKeyboard == null) context.getSystemService(InputMethodManager::class.java).restartInput(this)
    }

    /** Switching mode finishes the old composition once, then asks the IME for a fresh connection. */
    var directInput: Boolean = true
        set(value) {
            if (field == value) return
            finishComposition()
            field = value
            if (isFocused) context.getSystemService(InputMethodManager::class.java).restartInput(this)
        }

    override fun onCheckIsTextEditor() = onEditorKeyboard == null

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (onEditorKeyboard != null || !inputAllowed()) return null
        finishComposition()
        val connection = terminal.onCreateInputConnection(outAttrs) ?: return null
        outAttrs.inputType = terminalInputType(directInput)
        val target = if (directInput) ComposingForwarder(connection) else connection
        return InputConnectionWrapper(target, true).also { activeConnection = it }
    }

    override fun onKeyPreIme(keyCode: Int, event: KeyEvent) =
        if (onEditorKeyboard == null && inputAllowed()) terminal.onKeyPreIme(keyCode, event) else super.onKeyPreIme(keyCode, event)

    override fun onKeyDown(keyCode: Int, event: KeyEvent) =
        if (onEditorKeyboard == null && inputAllowed()) terminal.onKeyDown(keyCode, event) else super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent) =
        if (onEditorKeyboard == null && inputAllowed()) terminal.onKeyUp(keyCode, event) else super.onKeyUp(keyCode, event)

    override fun onKeyMultiple(keyCode: Int, repeatCount: Int, event: KeyEvent) =
        if (onEditorKeyboard == null && inputAllowed()) terminal.onKeyMultiple(keyCode, repeatCount, event) else super.onKeyMultiple(keyCode, repeatCount, event)

    /**
     * Keeps Termux's editable empty: composing text goes to the terminal as
     * it changes, and a later change or the commit sends only the difference.
     * Termux sends each character through its key path, which applies the
     * sticky Ctrl / Alt from the extra keys; the sticky Shift is read by
     * Termux's text path, which upper-cases the next character.
     */
    private inner class ComposingForwarder(target: InputConnection) : InputConnectionWrapper(target, false) {
        private var sent = ""

        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            if (terminal.currentSession == null) return true
            sendDelta(text.toString())
            sent = text.toString()
            return true
        }

        override fun finishComposingText(): Boolean {
            sent = ""
            return super.finishComposingText()
        }

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            if (sent.isEmpty()) return super.commitText(text, newCursorPosition)
            sendDelta(text.toString())
            sent = ""
            return true
        }

        private fun sendDelta(next: String) {
            val delta = composingDelta(sent, next)
            // Termux turns each deleted character into a DEL key.
            if (delta.erase > 0) super.deleteSurroundingText(delta.erase, 0)
            if (delta.append.isNotEmpty()) super.commitText(delta.append, 1)
        }
    }
}
