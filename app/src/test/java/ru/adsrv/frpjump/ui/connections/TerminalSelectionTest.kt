package ru.adsrv.frpjump.ui.connections

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.adsrv.frpjump.tunnel.SessionKind
import ru.adsrv.frpjump.tunnel.TunnelRef
import ru.adsrv.frpjump.undo.PendingUndo

class TerminalSelectionTest {
    private data class Choice(val id: Int, val tunnel: TunnelRef)
    @Test fun `route uses exact identity and excludes pending sessions and tunnels`() {
        val target = TunnelRef("work", "router", 22)
        val choices = listOf(Choice(1, target), Choice(2, target), Choice(3, TunnelRef("home", "router", 22)),
            Choice(4, TunnelRef("work", "other", 22)), Choice(5, TunnelRef("work", "router", 2222)))
        fun select(hidden: Set<String>, list: List<Choice> = choices) = matchingTerminalSessions(list, target, hidden, Choice::tunnel, Choice::id).map { it.id }
        assertEquals(TerminalDestination.Choose, terminalDestination(select(emptySet())))
        assertEquals(TerminalDestination.Existing(2), terminalDestination(select(setOf(PendingUndo.sessionKey(SessionKind.TERMINAL, 1)))))
        assertEquals(TerminalDestination.New, terminalDestination(select(setOf(PendingUndo.tunnelKey("work", "router", 22)))))
        assertEquals(TerminalDestination.New, terminalDestination(select(emptySet(), choices.drop(2))))
        assertEquals(listOf(1, 2), select(setOf(PendingUndo.sessionKey(SessionKind.MQTT, 1))))
    }
    @Test fun `WB selection uses exact controller without title and ignores ended and pending`() {
        val target = ru.adsrv.frpjump.wbcloud.WbTerminalTarget("p", "org", "id", "WB-1", "new label")
        data class CloudTab(val id: Int, val target: ru.adsrv.frpjump.wbcloud.WbTerminalTarget, val live: Boolean)
        val tabs = listOf(CloudTab(1, target.copy(title = "old"), true), CloudTab(2, target, true),
            CloudTab(3, target.copy(controller = "replacement"), true), CloudTab(4, target.copy(organization = "other"), true),
            CloudTab(5, target.copy(profile = "other"), true), CloudTab(6, target.copy(serial = "WB-2"), true), CloudTab(7, target, false))
        fun select(hidden: Set<String>) = matchingWbTerminals(tabs, target, hidden, CloudTab::target, CloudTab::id, CloudTab::live).map { it.id }
        assertEquals(TerminalDestination.Choose, terminalDestination(select(emptySet())))
        assertEquals(TerminalDestination.Existing(2), terminalDestination(select(setOf(PendingUndo.sessionKey(SessionKind.TERMINAL, 1)))))
        assertEquals(TerminalDestination.New, terminalDestination(select(setOf(PendingUndo.sessionKey(SessionKind.TERMINAL, 1), PendingUndo.sessionKey(SessionKind.TERMINAL, 2)))))
    }
    @Test fun `offline reentry requires an already open channel`() {
        org.junit.Assert.assertTrue(wbReentryState(ru.adsrv.frpjump.ssh.SshState.Open, false))
        org.junit.Assert.assertFalse(wbReentryState(ru.adsrv.frpjump.ssh.SshState.Connecting, false))
        org.junit.Assert.assertTrue(wbReentryState(ru.adsrv.frpjump.ssh.SshState.Connecting, true))
        org.junit.Assert.assertFalse(wbReentryState(ru.adsrv.frpjump.ssh.SshState.Ended("closed"), true))
    }
}
