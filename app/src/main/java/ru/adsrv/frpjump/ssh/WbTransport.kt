package ru.adsrv.frpjump.ssh

import com.termux.terminal.RemoteClipboardClient
import com.termux.terminal.RemoteTerminal
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.locale.Texts
import ru.adsrv.frpjump.wbcloud.WbTerminalSignInFailure
import ru.adsrv.frpjump.wbcloud.WbTerminalSession
import ru.adsrv.frpjump.wbcloud.WbTerminalTarget

/** One WB gateway channel; the session owner supplies identity and lifetime. */
class WbTransport internal constructor(
    override val id: Int,
    val target: WbTerminalTarget,
    override val user: String,
    override val number: Int,
    client: TerminalSessionClient,
    private val canCopy: (TerminalSession) -> Boolean,
    historyRows: Int,
    private val scope: CoroutineScope,
    tabName: TabName? = null,
    private val ownerAccess: () -> Boolean = { false },
    val authMethod: SshAuthMethod? = null,
    val keyChoice: SshKeyChoice? = null,
) : TerminalTab {
    internal fun allowsOwnerContext(): Boolean = ownerAccess()
    override val assistantReference: String = "[terminal:${java.util.UUID.randomUUID()}]"
    override val profile = target.profile
    override val device = target.title
    private val safeClient = object : TerminalSessionClient by client, RemoteClipboardClient {
        override fun onRemoteCopy(session: TerminalSession, text: String?) = Unit
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
            if (canCopy(session)) client.onCopyTextToClipboard(session, text)
        }
        override fun logError(tag: String?, message: String?) = Unit
        override fun logWarn(tag: String?, message: String?) = Unit
        override fun logInfo(tag: String?, message: String?) = Unit
        override fun logDebug(tag: String?, message: String?) = Unit
        override fun logVerbose(tag: String?, message: String?) = Unit
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) = Unit
        override fun logStackTrace(tag: String?, e: Exception?) = Unit
    }
    override val terminal = RemoteTerminal(safeClient, historyRows = historyRows, allowRemotePaste = false)
    private val _state = MutableStateFlow<SshState>(SshState.Connecting)
    override val state: StateFlow<SshState> = _state
    private val _tabName = MutableStateFlow(tabName)
    override val tabName: StateFlow<TabName?> = _tabName
    private var connection: WbTerminalSession? = null
    @Volatile private var job: Job? = null
    private var closed = false

    internal fun open(opener: suspend () -> WbTerminalSession, onAdmitted: (WbTransport) -> Unit, onFailure: (WbTransport, Exception) -> Unit) {
        val task = scope.launch(start = CoroutineStart.LAZY) {
            try {
                admit(opener(), onAdmitted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!closed) {
                    connection?.close()
                    connection = null
                    _state.value = SshState.Ended(Texts.get(if (e is WbTerminalSignInFailure) R.string.wb_terminal_sign_in_failed else R.string.wb_terminal_failed))
                    terminal.finish()
                    onFailure(this@WbTransport, e)
                }
            }
        }
        job = task
        task.invokeOnCompletion { if (job === task) job = null }
        task.start()
    }

    /** Takes ownership of an already authenticated channel. */
    internal fun admit(opened: WbTerminalSession, onAdmitted: (WbTransport) -> Unit) {
        if (closed) { opened.close(); return }
        connection = opened
        try {
            opened.resize(terminal.columns, terminal.rows)
            _state.value = SshState.Open
            terminal.pump(opened.input, opened.output) {
                scope.launch { if (!closed && connection === opened) end(opened) }
            }
            if (!closed && connection === opened) runCatching { onAdmitted(this@WbTransport) }
        } catch (e: Throwable) {
            connection = null
            opened.close()
            throw e
        }
    }

    private fun end(opened: WbTerminalSession) {
        opened.close()
        connection = null
        _state.value = SshState.Ended(Texts.get(R.string.ssh_closed))
        terminal.finish()
    }

    override val pasteBracketed: Boolean get() = terminal.bracketedPaste
    override fun typed() = Unit
    override fun renameTerminal(name: String?) { _tabName.value = name?.let { TabName(it) } }
    private class Destination(val connection: WbTerminalSession, val input: RemoteTerminal.InputTarget) : TerminalPasteTarget
    override fun captureTerminalPasteTarget(): TerminalPasteTarget? {
        val current = connection ?: return null
        val input = terminal.captureInputTarget() ?: return null
        return if (!closed && connection === current && _state.value == SshState.Open) Destination(current, input) else null
    }
    override fun pasteTerminal(text: String, destination: TerminalPasteTarget, enter: Boolean): Boolean =
        destination is Destination && !closed && connection === destination.connection &&
            _state.value == SshState.Open && terminal.paste(text, destination.input, enter)
    override fun paste(text: String): Boolean = captureTerminalPasteTarget()?.let { pasteTerminal(text, it, false) } ?: false
    override fun resize(columns: Int, rows: Int) { connection?.let { runCatching { it.resize(columns, rows) } } }
    override fun close(reason: String, endTmux: Boolean) {
        if (closed) return
        closed = true
        job?.cancel()
        connection?.close()
        connection = null
        _state.value = SshState.Ended(reason)
        terminal.finish()
    }
}
