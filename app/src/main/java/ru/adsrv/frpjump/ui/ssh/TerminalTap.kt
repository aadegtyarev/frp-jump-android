package ru.adsrv.frpjump.ui.ssh

import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import com.termux.terminal.KeyHandler
import com.termux.terminal.TerminalBuffer
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.WcWidth
import com.termux.view.TerminalView
import ru.adsrv.frpjump.ssh.SshSession
import ru.adsrv.frpjump.ssh.TerminalTab
import ru.adsrv.frpjump.ssh.SshState
import kotlin.math.abs

/**
 * Tap the command line to move the shell's cursor there: the app sends as
 * many ← or → as [tapCursorMoves] counts, and the shell (readline) moves
 * its cursor and echoes it. Main thread.
 *
 * - Plain shell: only on the normal screen; a full-screen program (`vim`,
 *   `htop`, `less`) gets the tap as before, a mouse click included. The app
 *   cannot see what reads the line there: a program on the normal screen
 *   (a `read` or password prompt, `cat`) gets the arrows too.
 * - tmux (the app's sessions; tmux is always on the alternate screen
 *   toward the app): the tap is kept from tmux as a click, then one exec
 *   asks tmux what the pane runs ([SshSession.askTapToShell],
 *   [TmuxTapGate]): a shell on its own screen gets the arrows if nothing
 *   changed on the screen meanwhile; anything else gets the click it would
 *   have had; no answer in time, nothing.
 * - A tap on a link anywhere else (output, a full-screen program) opens
 *   the link's sheet ([onLink]) and goes no further: nothing is clicked or
 *   typed, and nothing opens until the owner taps "Open" there.
 * - With TalkBack's touch exploration on, taps stay as they were.
 *
 * The arrows go as plain keys (a held Ctrl / Alt / Shift is not used up), in
 * pieces of whole arrows ([arrowPieces]); until they have shown, taps on
 * the command line are dropped ([TapEchoHold]). The
 * keyboard follows the tap setting; under tmux it shows once tmux has answered, as the
 * keyboard coming up resizes the terminal and tmux redraws it, which
 * would otherwise land between the tap and the answer.
 */
class TerminalTap(
    private val view: TerminalView,
    private val session: () -> TerminalTab,
    private val showKeyboard: () -> Unit,
    private val onLink: (String) -> Unit,
) {
    private val gate = TmuxTapGate({ SystemClock.elapsedRealtime() }) { ms, task -> view.postDelayed(task, ms) }
    private val hold = TapEchoHold { SystemClock.elapsedRealtime() }
    private val accessibility = view.context.getSystemService(AccessibilityManager::class.java)

    /**
     * Takes a tap at [event] if it lands on the cursor's line or on a link; false leaves it to the view as before. The cursor's line comes
     * first: a tap there stays the cursor's even when an address is typed on it.
     */
    fun onTap(event: MotionEvent): Boolean {
        if (accessibility?.isTouchExplorationEnabled == true) return false
        val s = session()
        if (view.currentSession !== s.terminal.session) return false
        val emulator = view.mEmulator ?: return false
        val tmux = (s as? SshSession)?.tmux?.inUse == true
        val (column, row) = view.getColumnAndRow(event, true)
        val grid = BufferGrid(emulator)
        val onShellLine = s.state.value == SshState.Open && (tmux || !emulator.isAlternateBufferActive)
        val moves = when (val route = routeTap(grid, onShellLine, tmux, emulator.cursorRow, emulator.cursorCol, row, column)) {
            is TapRoute.Cursor -> route.moves
            // A tap on a link opens its sheet and goes no further: no click for the program, no keyboard. Nothing opens before "Open".
            is TapRoute.Link -> { onLink(route.text); return true }
            TapRoute.Pass -> return false
        }
        val line = cursorLineState(grid, emulator.cursorRow, emulator.cursorCol)
        // The last tap's arrows have not shown yet: counted from this screen, this one would be off.
        if (hold.holds(line)) {
            showKeyboard()
            return true
        }
        if (!tmux) {
            sendArrows(s, moves)
            showKeyboard()
            return true
        }
        // A tap while tmux has not answered the last one is dropped, not sent on as a click.
        val frp = s as? SshSession ?: return false
        val asked = gate.tap(
            session = frp,
            screen = line,
            ask = { answered -> frp.askTapToShell { answer -> view.post { answered(answer) } } },
            screenNow = { s.terminal.session.emulator?.let { cursorLineState(BufferGrid(it), it.cursorRow, it.cursorCol) }.orEmpty() },
            act = { action ->
                when (action) {
                    TapAction.ARROWS -> sendArrows(s, moves)
                    TapAction.CLICK -> click(s, column, row)
                    TapAction.NOTHING -> Unit
                }
                showKeyboard()
            },
        )
        if (!asked) showKeyboard()
        return true
    }

    private fun sendArrows(s: TerminalTab, moves: Int) {
        val terminal = s.terminal.session
        val emulator = terminal.emulator ?: return
        if (moves == 0 || !terminal.isRunning) return
        val key = if (moves < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        val code = KeyHandler.getCode(key, 0, emulator.isCursorKeysApplicationMode, emulator.isKeypadApplicationMode)
            ?: return
        s.typed()
        gate.forget()
        hold.sending()
        writePieces(s, arrowPieces(code, abs(moves)), 0)
    }

    /**
     * Writes [pieces] from [index] on, one per main-thread turn: keys typed
     * meanwhile go between whole arrows, never inside one.
     */
    private fun writePieces(s: TerminalTab, pieces: List<String>, index: Int) {
        val terminal = s.terminal.session
        if (index < pieces.size && terminal.isRunning) {
            terminal.write(pieces[index])
            if (index + 1 < pieces.size) {
                view.post { writePieces(s, pieces, index + 1) }
                return
            }
        }
        hold.sent(terminal.emulator?.let { cursorLineState(BufferGrid(it), it.cursorRow, it.cursorCol) }.orEmpty())
    }

    /** The click the view would have sent for the tap at [column], [row] (screen cells, from 0). */
    private fun click(s: TerminalTab, column: Int, row: Int) {
        val emulator = s.terminal.session.emulator ?: return
        if (!emulator.isMouseTrackingActive) return
        emulator.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON, column + 1, row + 1, true)
        emulator.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON, column + 1, row + 1, false)
    }
}

/** [emulator]'s screen and scrollback as [TapGrid]; read on the main thread, where the emulator takes its input. */
internal class BufferGrid(emulator: TerminalEmulator) : TapGrid {
    private val screen: TerminalBuffer = emulator.screen
    override val columns = emulator.mColumns
    override val firstRow = -screen.activeTranscriptRows
    override val lastRow = emulator.mRows - 1

    /** Per row: what each column holds, worked out once. */
    private val cells = HashMap<Int, ByteArray>()

    override fun wraps(row: Int): Boolean {
        screen.allocateFullLineIfNecessary(screen.externalToInternalRow(row))
        return screen.getLineWrap(row)
    }

    override fun style(row: Int, column: Int): Long =
        screen.allocateFullLineIfNecessary(screen.externalToInternalRow(row)).getStyle(column)

    override fun isWideTail(row: Int, column: Int) = cellsOf(row)[column] == WIDE_TAIL

    override fun isBlank(row: Int, column: Int) = cellsOf(row)[column] == BLANK

    override fun text(row: Int, column: Int): String = when (cellsOf(row)[column]) {
        WIDE_TAIL -> ""
        BLANK -> " "
        else -> texts.getValue(row)[column]
    }

    /** Per row: the text of each column that starts a character. */
    private val texts = HashMap<Int, Array<String>>()

    /** Walks the row's text by display width, as the emulator lays it out. */
    private fun cellsOf(row: Int): ByteArray = cells.getOrPut(row) {
        val line = screen.allocateFullLineIfNecessary(screen.externalToInternalRow(row))
        val kinds = ByteArray(columns) { BLANK }
        val strings = Array(columns) { " " }
        val text = line.mText
        val used = line.spaceUsed
        var index = 0
        var column = 0
        while (index < used && column < columns) {
            val codePoint = Character.codePointAt(text, index)
            index += Character.charCount(codePoint)
            val width = WcWidth.width(codePoint)
            if (width <= 0) {
                // A combining mark: part of the character before it.
                if (column > 0) strings[column - 1] += String(Character.toChars(codePoint))
                continue
            }
            if (codePoint != ' '.code) kinds[column] = TEXT
            strings[column] = String(Character.toChars(codePoint))
            if (width == 2 && column + 1 < columns) kinds[column + 1] = WIDE_TAIL
            column += width
        }
        texts[row] = strings
        kinds
    }

    private companion object {
        const val BLANK: Byte = 0
        const val TEXT: Byte = 1
        const val WIDE_TAIL: Byte = 2
    }
}

/** The links on the rows [session] shows now (scrolled back into the history too), each once, in reading order; empty when the view shows another session. */
internal fun TerminalView.screenLinks(session: TerminalTab): List<String> {
    if (currentSession !== session.terminal.session) return emptyList()
    val emulator = mEmulator ?: return emptyList()
    return linksOnScreen(BufferGrid(emulator), (session as? SshSession)?.tmux?.inUse == true, topRow)
}
