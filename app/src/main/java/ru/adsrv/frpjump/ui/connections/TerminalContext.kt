package ru.adsrv.frpjump.ui.connections

import ru.adsrv.frpjump.assistant.chat.ChatAttachment
import ru.adsrv.frpjump.ssh.SshSession
import ru.adsrv.frpjump.ssh.TerminalTab
import ru.adsrv.frpjump.ssh.WbTransport

/** Local owner-selected identity; a reference carries no terminal operation authority. */
internal fun terminalContext(tab: TerminalTab, profile: String, terminal: String): ChatAttachment {
    val ssh = tab as? SshSession
    val identity = if (ssh != null) "${tab.user}@${tab.device}:${ssh.port}" else "${tab.user}@${tab.device} · WB Cloud"
    return ChatAttachment(if (tab is WbTransport) "wb_session" else "ssh_session", "${sessionDisplayTitle(tab.tabName.value, tab.number, terminal)} · $profile · $identity".take(256),
        profileId = tab.profile, device = tab.device, port = ssh?.port ?: 0, user = tab.user,
        sessionId = if (tab is WbTransport) 0 else tab.id, reference = tab.assistantReference)
}
