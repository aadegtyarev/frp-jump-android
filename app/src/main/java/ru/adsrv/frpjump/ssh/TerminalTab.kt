package ru.adsrv.frpjump.ssh

import com.termux.terminal.RemoteTerminal
import kotlinx.coroutines.flow.StateFlow
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.locale.Texts

/** A terminal owned by the app; connection-specific operations stay with its adapter. */
interface TerminalTab {
    val id: Int
    val assistantReference: String
    val profile: String
    val user: String
    val device: String
    val number: Int
    val terminal: RemoteTerminal
    val state: StateFlow<SshState>
    val tabName: StateFlow<TabName?>
    val pasteBracketed: Boolean
    fun typed()
    fun renameTerminal(name: String?)
    fun captureTerminalPasteTarget(): TerminalPasteTarget?
    fun pasteTerminal(text: String, destination: TerminalPasteTarget, enter: Boolean): Boolean
    fun paste(text: String): Boolean
    fun resize(columns: Int, rows: Int)
    fun close(reason: String = Texts.get(R.string.ssh_closed), endTmux: Boolean = false)
}

/** Recheck the same incarnation and its owning access before issuing or opening a reference. */
internal fun terminalReferenceAllowed(tab: TerminalTab, reference: String, owners: List<TerminalTab>, hidden: Set<String>, locked: Boolean): Boolean {
    if (locked || tab.assistantReference != reference || tab.state.value != SshState.Open || owners.none { it === tab }) return false
    val tunnel = (tab as? SshSession)?.let { ru.adsrv.frpjump.tunnel.TunnelRef(it.profile, it.device, it.port) }
    if (ru.adsrv.frpjump.sessions.sessionHidden(hidden, ru.adsrv.frpjump.tunnel.SessionKind.TERMINAL, tab.id, tunnel)) return false
    return tab !is WbTransport || tab.allowsOwnerContext()
}

/** An opaque destination captured before a confirmation or delayed insertion. */
interface TerminalPasteTarget
