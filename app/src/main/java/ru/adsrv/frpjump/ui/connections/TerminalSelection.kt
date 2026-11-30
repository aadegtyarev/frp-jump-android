package ru.adsrv.frpjump.ui.connections

import ru.adsrv.frpjump.sessions.sessionHidden
import ru.adsrv.frpjump.tunnel.SessionKind
import ru.adsrv.frpjump.tunnel.TunnelRef

/** Exact visible terminal sessions on a tunnel, keeping the owner's order. */
internal fun <T> matchingTerminalSessions(
    sessions: List<T>, tunnel: TunnelRef, hidden: Set<String>, tunnelOf: (T) -> TunnelRef, idOf: (T) -> Int,
): List<T> = sessions.filter { tunnelOf(it) == tunnel && !sessionHidden(hidden, SessionKind.TERMINAL, idOf(it), tunnel) }

internal sealed interface TerminalDestination {
    data object New : TerminalDestination
    data class Existing(val id: Int) : TerminalDestination
    data object Choose : TerminalDestination
}

/** One choice is opened directly; multiple choices require the owner to choose. */
internal fun terminalDestination(ids: List<Int>): TerminalDestination = when (ids.size) {
    0 -> TerminalDestination.New
    1 -> TerminalDestination.Existing(ids.single())
    else -> TerminalDestination.Choose
}

/** Existing live WB channels for the exact controller, independent of its display title. */
internal fun <T> matchingWbTerminals(tabs: List<T>, target: ru.adsrv.frpjump.wbcloud.WbTerminalTarget, hidden: Set<String>,
    targetOf: (T) -> ru.adsrv.frpjump.wbcloud.WbTerminalTarget, idOf: (T) -> Int, live: (T) -> Boolean): List<T> =
    tabs.filter { tab ->
        val actual = targetOf(tab)
        actual.profile == target.profile && actual.organization == target.organization &&
            actual.controller == target.controller && actual.serial == target.serial && live(tab) &&
            !sessionHidden(hidden, SessionKind.TERMINAL, idOf(tab), null)
    }

internal fun wbReentryState(state: ru.adsrv.frpjump.ssh.SshState, freshAvailable: Boolean): Boolean =
    state == ru.adsrv.frpjump.ssh.SshState.Open || freshAvailable && state !is ru.adsrv.frpjump.ssh.SshState.Ended

internal fun wbTerminalChoices(tabs: List<ru.adsrv.frpjump.ssh.TerminalTab>, target: ru.adsrv.frpjump.wbcloud.WbTerminalTarget, hidden: Set<String>, freshAvailable: Boolean): List<ru.adsrv.frpjump.ssh.WbTransport> =
    matchingWbTerminals(tabs.filterIsInstance<ru.adsrv.frpjump.ssh.WbTransport>(), target, hidden,
        { it.target }, { it.id }, { wbReentryState(it.state.value, freshAvailable) })
