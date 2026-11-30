package ru.adsrv.frpjump.ui.connections

import ru.adsrv.frpjump.FrpJumpApp

import ru.adsrv.frpjump.ui.AppDropdownMenu
import ru.adsrv.frpjump.ui.AppAlertDialog
import ru.adsrv.frpjump.ui.mqtt.PluginsSheet
import ru.adsrv.frpjump.ui.userText
import ru.adsrv.frpjump.errors.DevicePortNotOpen
import ru.adsrv.frpjump.locale.Texts
import ru.adsrv.frpjump.tunnel.TunnelManager
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import ru.adsrv.frpjump.ui.AssistantGlyph
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.connections.Connection
import ru.adsrv.frpjump.connections.ConnectionRow
import ru.adsrv.frpjump.connections.LocalPortContext
import ru.adsrv.frpjump.notices.NoticeKind
import ru.adsrv.frpjump.ports.PortKind
import ru.adsrv.frpjump.ssh.SshAuthMethod
import ru.adsrv.frpjump.tunnel.DirectMode
import ru.adsrv.frpjump.tunnel.PendingOp
import ru.adsrv.frpjump.tunnel.SessionCount
import ru.adsrv.frpjump.ssh.SshKeySlot
import ru.adsrv.frpjump.ui.ssh.KeyMark
import ru.adsrv.frpjump.ui.ssh.keyUsedText
import ru.adsrv.frpjump.tunnel.SessionOn
import ru.adsrv.frpjump.tunnel.TunnelRef
import ru.adsrv.frpjump.tunnel.TunnelStatus
import ru.adsrv.frpjump.tunnel.sessionsThrough
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ui.PinGlyph
import ru.adsrv.frpjump.ui.PowerGlyph
import ru.adsrv.frpjump.ui.notice
import ru.adsrv.frpjump.ui.ssh.KeyLoginDialogs
import ru.adsrv.frpjump.ui.ssh.SshLoginDialog

@Composable
fun kindLabel(kind: PortKind): String = stringResource(
    when (kind) {
        PortKind.WEB -> R.string.kind_web
        PortKind.SSH -> R.string.kind_ssh
        PortKind.TCP -> R.string.kind_tcp
        PortKind.MQTT -> R.string.kind_mqtt
    },
)

/** The connection's name; "Port N" for a tunnel no saved connection names. */
@Composable
fun rowName(row: ConnectionRow): String =
    if (row.saved) connectionLabel(row.connection) else stringResource(R.string.connection_unsaved, row.connection.port)

/** How a state reads: its colour family. */
enum class Tone { GOOD, WARN, BAD, NEUTRAL }

/** The tunnel's state in the words used everywhere; null when not connected and nothing is going on. */
@Composable
fun stateOf(row: ConnectionRow): Pair<String, Tone>? {
    val tunnel = row.tunnel
    return when {
        row.pending == PendingOp.DISCONNECTING -> stringResource(R.string.state_disconnecting) to Tone.NEUTRAL
        tunnel == null && row.pending == PendingOp.CONNECTING -> stringResource(R.string.state_connecting) to Tone.NEUTRAL
        tunnel == null -> null
        // Whatever the tunnel itself does: the device has not opened it yet.
        tunnel.state.waitingForDevice -> stringResource(R.string.state_waiting_device) to Tone.NEUTRAL
        else -> when (tunnel.state.status) {
            TunnelStatus.CONNECTING -> stringResource(R.string.state_connecting) to Tone.NEUTRAL
            TunnelStatus.TRYING -> stringResource(R.string.state_trying_direct) to Tone.NEUTRAL
            TunnelStatus.DIRECT -> stringResource(R.string.state_direct) to Tone.GOOD
            // With direct off it is simply how tunnels work; otherwise direct would be better.
            TunnelStatus.RELAYED -> when (tunnel.direct) {
                DirectMode.OFF -> stringResource(R.string.state_through_server) to Tone.GOOD
                // The owner's own choice: nothing to warn about.
                DirectMode.KEPT -> stringResource(R.string.state_kept_through_server) to Tone.NEUTRAL
                DirectMode.ON -> stringResource(R.string.state_through_server) to Tone.WARN
            }
            TunnelStatus.FAILED -> stringResource(R.string.state_failed) to Tone.BAD
        }
    }
}

/**
 * Whether tapping [row]'s state offers "Retry direct" / "Keep through the
 * server": it goes through the server because direct did not work, or
 * because the owner kept it so on this network.
 */
fun offersDirectChoice(row: ConnectionRow): Boolean {
    val tunnel = row.tunnel ?: return false
    if (row.pending != null || tunnel.state.status != TunnelStatus.RELAYED) return false
    return tunnel.direct == DirectMode.KEPT || (tunnel.direct == DirectMode.ON && tunnel.state.directFailed)
}

/** What went wrong with [row], in plain words: its last connect/disconnect, or frpc's reason. */
fun problemOf(row: ConnectionRow): String? = row.error?.userText() ?: row.tunnel?.let { tunnel ->
    tunnel.state.takeIf { it.status == TunnelStatus.FAILED }?.let { state ->
        when {
            // The typed flags, worded now: who holds a pinned port, or that the device has not opened its port.
            state.pinnedPortTaken -> Texts.get(R.string.local_port_taken_pinned, tunnel.localPort, TunnelManager.PINNED_RETRY_MS / 1000)
            state.deviceMissing -> DevicePortNotOpen(tunnel.port).userText()
            else -> state.detail
        }
    }
}

/** Text and container colours of a [Tone]. */
@Composable
fun toneColors(tone: Tone): Pair<Color, Color> {
    val c = AppTheme.colors
    return when (tone) {
        Tone.GOOD -> c.onAccentContainer to c.accentContainer
        Tone.WARN -> c.onWarningContainer to c.warningContainer
        Tone.BAD -> c.onErrorContainer to c.errorContainer
        Tone.NEUTRAL -> c.muted to c.tile
    }
}

/**
 * `127.0.0.1:<local port>` in monospace, or in the body font with tabular digits ([mono] false); where that does not
 * fit, `:<local port>` (a cut address is no use). A small pin before it
 * when the port is [pinned] to the connection.
 */
@Composable
fun LocalAddress(port: Int, size: Int = 13, modifier: Modifier = Modifier, pinned: Boolean = false, mono: Boolean = true) {
    var short by remember(port) { mutableStateOf(false) }
    if (pinned) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(PinGlyph, contentDescription = stringResource(R.string.local_port_pinned_mark), tint = AppTheme.colors.muted, modifier = Modifier.size(size.dp + 1.dp))
            LocalAddress(port, size, Modifier.weight(1f, fill = false), mono = mono)
        }
        return
    }
    Text(
        if (short) ":$port" else localAddress(port),
        // Not monospace: the body font with tabular digits, so a port keeps its width.
        style = if (mono) LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace) else LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        fontSize = size.sp,
        color = AppTheme.colors.muted,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        onTextLayout = { if (!short && it.hasVisualOverflow) short = true },
        modifier = modifier,
    )
}

fun localAddress(port: Int) = "127.0.0.1:$port"

/**
 * The main action of an active connection: Open, Terminal ("Terminal · 2"
 * with [sessions] of 2 or more open), Explore (the MQTT explorer), or Copy (the
 * address; short, it shares the row with Disconnect).
 */
@Composable
fun mainActionLabel(row: ConnectionRow, sessions: SessionCount = SessionCount.NONE): String = when {
    !row.saved -> stringResource(R.string.copy)
    else -> when (row.connection.kind) {
        PortKind.WEB -> stringResource(R.string.open)
        PortKind.SSH -> if (sessions.total >= 2) stringResource(R.string.terminal_count, sessions.total) else stringResource(R.string.terminal)
        PortKind.TCP -> stringResource(R.string.copy)
        PortKind.MQTT -> stringResource(R.string.mqtt_explore)
    }
}

/** The terminal sessions of an SSH row as [count] has them; nothing for none. */
fun ConnectionRow.sessionsIn(open: List<SessionOn>): SessionCount =
    if (connection.kind != PortKind.SSH || !saved) SessionCount.NONE else sessionsThrough(open, TunnelRef(profile, connection.device, connection.port))

/**
 * "1 session" / "2 sessions" by an SSH row's address, when [SessionCount.showsPill]:
 * a red dot first when any of them has ended (its tab offers Reconnect).
 */
@Composable
fun SessionsPill(count: SessionCount) {
    if (!count.showsPill) return
    val c = AppTheme.colors
    val total = pluralStringResource(R.plurals.terminal_sessions_count, count.total, count.total)
    val spoken = if (count.ended > 0) total + ", " + pluralStringResource(R.plurals.terminal_sessions_ended, count.ended, count.ended) else total
    Row(
        Modifier
            .clearAndSetSemantics { contentDescription = spoken }
            .background(c.tile, CircleShape)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (count.ended > 0) Box(Modifier.size(6.dp).background(c.error, CircleShape))
        Text(total, fontSize = 13.sp, color = c.muted, maxLines = 1, softWrap = false)
    }
}

/**
 * The key the open sessions of an SSH row logged in with: its mark and name, one item per key (the phone's first), none for password logins
 * and none once the sessions are gone. A session's own memory: it is stored nowhere. Items of an [InlineFlow].
 */
@Composable
fun SessionKeys(count: SessionCount) {
    val c = AppTheme.colors
    count.keys.forEach { slot ->
        val spoken = keyUsedText(slot)
        Row(
            Modifier.testTag("card_key_mark").clearAndSetSemantics { contentDescription = spoken },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            KeyMark(slot, onTerm = false, describe = false)
            Text(stringResource(if (slot == SshKeySlot.IMPORTED) R.string.key_name_imported else R.string.key_name_phone), fontSize = 13.sp, color = c.muted, maxLines = 1, softWrap = false)
        }
    }
}

/**
 * Runs an action that brings a tunnel up after asking for notifications the
 * first time: a notification enqueued while the permission is undecided is
 * dropped, and the service's notification is what "Disconnect all" lives
 * on. The action runs either way.
 */
@Composable
fun rememberNotificationsFirst(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    val waiting = remember { mutableStateOf<(() -> Unit)?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        waiting.value?.invoke()
        waiting.value = null
    }
    return { action ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            waiting.value = action
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            action()
        }
    }
}

/** Which dialog or sheet a connections screen shows. */
@Stable
class ConnectionUi {
    var login by mutableStateOf<ConnectionRow?>(null)
    var terminalPicker by mutableStateOf<ConnectionRow?>(null)

    /** The row whose "Files" was tapped: the same login dialog, for a file screen. */
    var filesLogin by mutableStateOf<ConnectionRow?>(null)

    var editing by mutableStateOf<ConnectionRow?>(null)
    var menu by mutableStateOf<String?>(null)

    /** The row whose "Through the server" was tapped: Retry direct / Keep through the server. */
    var direct by mutableStateOf<ConnectionRow?>(null)
}

/** What a tap on a connection's card (anywhere but its buttons) does: the same as its main action. */
enum class CardTap {
    /** Up: the main action itself (Open, Terminal, Explore, Copy). */
    MAIN,

    /** Down: connect, then the main action once it is up. */
    CONNECT_THEN_MAIN,

    /** Being disconnected: nothing (a tap on its disabled power button lands on the card). */
    NONE,
}

fun cardTap(row: ConnectionRow): CardTap = when {
    row.pending == PendingOp.DISCONNECTING -> CardTap.NONE
    row.tunnel != null -> CardTap.MAIN
    else -> CardTap.CONNECT_THEN_MAIN
}

/**
 * The tunnels with a "connect, then open" under way, by profile and
 * [ConnectionRow.tunnelKey]: one open per tunnel, however often its cards are
 * tapped while it comes up (the spinner shows it is coming).
 */
class PendingOpens {
    private val keys = mutableSetOf<String>()

    /** False when one is already under way for [row]'s tunnel. */
    @Synchronized
    fun start(row: ConnectionRow): Boolean = keys.add(keyOf(row))

    @Synchronized
    fun done(row: ConnectionRow) {
        keys.remove(keyOf(row))
    }

    private fun keyOf(row: ConnectionRow) = "${row.profile}/${row.tunnelKey}"
}

/** What TalkBack reads as the card's action ([cardTap]); null when it has none. */
@Composable
fun cardTapLabel(row: ConnectionRow, sessions: SessionCount): String? = when (cardTap(row)) {
    CardTap.MAIN -> mainActionLabel(row, sessions)
    CardTap.CONNECT_THEN_MAIN -> stringResource(R.string.connect_and_open)
    CardTap.NONE -> null
}

/** Everything a row can do, wired to [actions] and the screen's navigation. */
class RowActions(
    val connect: (ConnectionRow) -> Unit,
    val main: (ConnectionRow) -> Unit,
    /** A tap on the card ([cardTap]). */
    val tap: (ConnectionRow) -> Unit,
    val disconnect: (ConnectionRow) -> Unit,
    val copy: (ConnectionRow) -> Unit,
    val browser: (ConnectionRow) -> Unit,
    val sshApp: (ConnectionRow) -> Unit,
    /** "Files" of a saved SSH connection, connected or not. */
    val files: (ConnectionRow) -> Unit,
    val change: (ConnectionRow) -> Unit,
    val delete: (ConnectionRow) -> Unit,
    /** Tapped "Through the server". */
    val directChoice: (ConnectionRow) -> Unit,
    /** "Use key login" of a saved SSH connection. */
    val keyLogin: (ConnectionRow) -> Unit,
    /** Whether the menu offers "Use key login": the method remembered for its port is Password. */
    val offersKeyLogin: (ConnectionRow) -> Boolean,
    /** "Change login": the login dialog, then a terminal with what it gave. */
    val changeLogin: (ConnectionRow) -> Unit,
    /** "Open as MQTT" of a saved TCP connection: it becomes MQTT and its explorer opens. */
    val openAsMqtt: (ConnectionRow) -> Unit,
    /** Puts a saved connection in the favourites, or takes it out (as it is now). */
    val favorite: (ConnectionRow) -> Unit = {},
    /** "Ask the assistant" about a saved connection: the chat opens with a draft, nothing is sent. Null while the assistant is off. */
    val ask: ((ConnectionRow) -> Unit)? = null,
)

private fun openNewTerminal(row: ConnectionRow, actions: ConnectionActions, ui: ConnectionUi, onOpenTerminal: (Int) -> Unit) {
    val login = actions.loginAtOnce(row)
    val opened = login?.let { actions.openSsh(row, it.user, it.method, password = "", remember = true) }
    if (opened != null) onOpenTerminal(opened) else ui.login = row
}

@Composable
fun rememberRowActions(
    ui: ConnectionUi,
    actions: ConnectionActions,
    onOpenWeb: (ConnectionRow) -> Unit,
    onOpenTerminal: (sessionId: Int) -> Unit,
    onOpenFiles: (targetId: Int) -> Unit,
    onOpenMqtt: (sessionId: Int) -> Unit,
    /** Opens the assistant chat with this text as the draft; null while the assistant is off. */
    onAskAssistant: ((ru.adsrv.frpjump.assistant.chat.ChatAttachment) -> Unit)? = null,
): RowActions {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val notificationsFirst = rememberNotificationsFirst()
    // Opens after connecting only while this screen is shown: leaving it cancels them.
    val screenScope = rememberCoroutineScope()
    val opening = remember { PendingOpens() }
    val copy = { row: ConnectionRow ->
        row.tunnel?.let {
            val address = localAddress(it.localPort)
            clipboard.setText(AnnotatedString(address))
            context.notice(context.getString(R.string.address_copied, address), NoticeKind.DONE, key = "copied")
        }
        Unit
    }
    val main = { row: ConnectionRow ->
        when {
            row.tunnel == null -> Unit
            !row.saved -> copy(row)
            else -> when (row.connection.kind) {
                PortKind.TCP -> copy(row)
                PortKind.WEB -> onOpenWeb(row)
                // Back to the explorer session of this connection, or a new one; the screen shows it connecting.
                PortKind.MQTT -> actions.openMqtt(row)?.let(onOpenMqtt)
                    ?: context.notice(context.getString(if (row.tunnel == null) R.string.files_tunnel_down else R.string.profile_gone), NoticeKind.WARN)
                PortKind.SSH -> {
                    val choices = actions.terminalChoices(row)
                    when (val destination = terminalDestination(choices.map { it.id })) {
                        TerminalDestination.New -> openNewTerminal(row, actions, ui, onOpenTerminal)
                        is TerminalDestination.Existing -> onOpenTerminal(destination.id)
                        TerminalDestination.Choose -> ui.terminalPicker = row
                    }
                }
            }
        }
    }
    return RowActions(
        connect = { row -> notificationsFirst { actions.connect(row) } },
        main = main,
        tap = { row ->
            when (cardTap(row)) {
                CardTap.MAIN -> main(row)
                // No login to use at once: its dialog first, whose Connect brings the tunnel up (nothing up for a cancel).
                CardTap.CONNECT_THEN_MAIN -> if (row.saved && row.connection.kind == PortKind.SSH && actions.loginAtOnce(row) == null) {
                    ui.login = row
                } else {
                    notificationsFirst {
                        if (opening.start(row)) {
                            screenScope.launch {
                                try {
                                    actions.connectedRow(row)?.let(main)
                                } finally {
                                    opening.done(row)
                                }
                            }
                        }
                    }
                }
                CardTap.NONE -> Unit
            }
        },
        // No question: it shows down at once, with Undo on the notice; its sessions close when that goes.
        disconnect = actions::disconnect,
        copy = copy,
        browser = { row -> row.tunnel?.let { openInBrowser(context, row.connection, it.localPort) } },
        sshApp = { row -> row.tunnel?.let { openSshExternally(context, row.connection.sshUser, it.localPort) } },
        files = { row ->
            // Back to the file session kept on this tunnel, in its folder.
            val kept = actions.keptFiles(row)
            val login = if (kept == null) actions.loginAtOnce(row) else null
            when {
                kept != null -> onOpenFiles(kept)
                login == null -> ui.filesLogin = row
                else -> {
                    // As the dialog's Connect: the tunnel first; the file screen waits for it.
                    if (row.tunnel == null && row.pending == null) notificationsFirst { actions.connect(row) }
                    actions.openFiles(row, login.user, login.method, password = "", remember = true)?.let(onOpenFiles)
                }
            }
        },
        change = { ui.editing = it },
        // No question: it goes at once, with Undo on the notice.
        delete = actions::delete,
        directChoice = { ui.direct = it },
        // Down, the tunnel is brought up for it, as Connect does.
        keyLogin = { row -> if (row.tunnel == null) notificationsFirst { actions.startKeyLogin(row) } else actions.startKeyLogin(row) },
        offersKeyLogin = { row -> actions.sshLogin(row).method == SshAuthMethod.PASSWORD },
        changeLogin = { ui.login = it },
        // Down, the tunnel is brought up for it, as Connect does.
        openAsMqtt = { row ->
            val open = { actions.openAsMqtt(row, onOpenMqtt) }
            if (row.tunnel == null && row.pending == null) notificationsFirst(open) else open()
        },
        favorite = { row -> actions.setFavorite(row, !row.connection.favorite) },
        ask = onAskAssistant?.let { openChat ->
            { row ->
                val profileName = profileLabel(row.profile, (context.applicationContext as FrpJumpApp).profiles.state.value.index.profiles.associate { it.id to it.name })
                if (actions.ownsSaved(row)) openChat(connectionContext(context, row, profileName))
            }
        },
    )
}

internal fun connectionContext(context: android.content.Context, row: ConnectionRow, profileName: String): ru.adsrv.frpjump.assistant.chat.ChatAttachment {
    val c = row.connection
    return ru.adsrv.frpjump.assistant.chat.ChatAttachment("tunnel", "${connectionLabel(context, c)} · ${c.device} · $profileName".take(256),
        profileId = row.profile, device = c.device, port = c.port, connectionId = if (row.saved) c.id else "",
        reference = if (row.saved) "[tunnel:${java.util.UUID.randomUUID()}]" else "", tunnelKind = c.kind.name, https = c.https)
}

/** [ConnectionActions.localPortContext] kept up to date while the sheet is open. */
@Composable
fun rememberLocalPortContext(actions: ConnectionActions, profile: String): LocalPortContext {
    val flow = remember(actions, profile) { actions.localPortContexts(profile) }
    return flow.collectAsStateWithLifecycle(remember(actions, profile) { actions.localPortContext(profile) }).value
}

/** Whether [row] has a "⋮" menu: an unsaved tunnel has nothing in it but Disconnect, which is on the row. */
fun hasMenu(row: ConnectionRow): Boolean = row.saved

/** The rare actions of a row, in a "⋮" menu (or on a long press). */
@Composable
fun ConnectionMenu(expanded: Boolean, row: ConnectionRow, actions: RowActions, onDismiss: () -> Unit) {
    val kind = row.connection.kind
    AppDropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        val item = @Composable { label: Int, action: (ConnectionRow) -> Unit ->
            DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                onDismiss()
                action(row)
            })
        }
        if (row.saved) {
            FavoriteAskMenuItems(row.connection.favorite, onAsk = actions.ask?.let { ask -> { onDismiss(); ask(row) } },
                onFavorite = { onDismiss(); actions.favorite(row) })
        }
        if (row.tunnel != null) {
            // TCP's main action is Copy already.
            if (row.saved && kind != PortKind.TCP) item(R.string.copy_address, actions.copy)
            if (row.saved && kind == PortKind.WEB) item(R.string.open_in_browser, actions.browser)
            if (row.saved && kind == PortKind.SSH) item(R.string.open_in_ssh_app, actions.sshApp)
        }
        // Down, the tunnel is brought up once the login is given.
        if (row.saved && kind == PortKind.SSH && row.tunnel == null) item(R.string.files, actions.files)
        // Terminal logs in at once with what is remembered: another user or method is chosen here.
        if (row.saved && kind == PortKind.SSH) item(R.string.terminal_change_login, actions.changeLogin)
        if (row.saved && kind == PortKind.SSH && actions.offersKeyLogin(row)) item(R.string.key_login, actions.keyLogin)
        if (row.saved && kind == PortKind.TCP) item(R.string.mqtt_open_as, actions.openAsMqtt)
        if (row.saved) {
            item(R.string.change, actions.change)
            item(R.string.delete, actions.delete)
        }
    }
}

@Composable
internal fun FavoriteAskMenuItems(favorite: Boolean, onAsk: (() -> Unit)?, onFavorite: () -> Unit) {
    onAsk?.let { ask -> DropdownMenuItem(
        text = { Text(stringResource(R.string.terminal_ask_assistant)) },
        leadingIcon = { Icon(AssistantGlyph, contentDescription = null, modifier = Modifier.size(20.dp)) },
        onClick = ask, modifier = Modifier.testTag("menu_ask_assistant")) }
    DropdownMenuItem(text = { Text(stringResource(if (favorite) R.string.favorite_remove else R.string.favorite_add)) },
        leadingIcon = { Text(if (favorite) "☆" else "★", fontSize = 18.sp) },
        onClick = onFavorite, modifier = Modifier.testTag("menu_favorite"))
}

/** The existing tabs for one tunnel; selecting or creating still goes through the owning action. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun TerminalChoicesSheet(device: String, choices: List<ru.adsrv.frpjump.ssh.TerminalTab>, onDismiss: () -> Unit, onChoose: (ru.adsrv.frpjump.ssh.TerminalTab) -> Unit, onNew: () -> Unit, newEnabled: Boolean = true) {
    val sheet = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = AppTheme.colors
    ru.adsrv.frpjump.ui.AppModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = colors.card) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            ru.adsrv.frpjump.ui.SheetHeader(sheet, onDismiss = onDismiss) {
                Text(stringResource(R.string.sessions_picker_title, device), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            LazyColumn(Modifier.weight(1f, fill = false).testTag("sessions_picker_list"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(choices, key = { it.id }) { session ->
                    val custom by session.tabName.collectAsStateWithLifecycle()
                    val state by session.state.collectAsStateWithLifecycle()
                    val (status, statusColor) = terminalStateText(state)
                    Surface(onClick = { onChoose(session) }, color = colors.card, shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.outline), modifier = Modifier.fillMaxWidth().testTag("sessions_picker_${session.id}")) {
                        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SessionTile(dot = null) { TerminalIcon() }
                            Column(Modifier.weight(1f)) {
                                Text(terminalSessionLabel(session, custom), color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(status, color = statusColor, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            Button(onClick = onNew, enabled = newEnabled, colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent), modifier = Modifier.padding(vertical = 8.dp).testTag("sessions_picker_new")) { Text(stringResource(R.string.terminal_new_session)) }
        }
    }
}

/**
 * The dialogs and the sheet of a connections screen: SSH login, change. [existing] lists a profile's connections, for the sheet's checks.
 */
@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
fun ConnectionDialogs(
    ui: ConnectionUi,
    actions: ConnectionActions,
    existing: (profile: String) -> List<Connection>,
    /** The screen's rows as they are now, for the sheet's lock. */
    rows: List<ConnectionRow>,
    onOpenTerminal: (sessionId: Int) -> Unit,
    /** Opens the file screen whose login has this id. */
    onOpenFiles: (targetId: Int) -> Unit,
    resolveSshRow: (() -> ConnectionRow?)? = null,
) {
    val notificationsFirst = rememberNotificationsFirst()
    val sessionChanges by actions.sessions.collectAsStateWithLifecycle(emptyList())
    val context = LocalContext.current
    ui.terminalPicker?.let { row ->
        val choices = remember(row, sessionChanges) { actions.terminalChoices(row) }
        val dismiss = { ui.terminalPicker = null }
        fun currentRow(): ConnectionRow? {
            if (resolveSshRow != null) return resolveSshRow()?.takeIf(ConnectionRow::opensFromReference)
            return rows.firstOrNull {
                it.profile == row.profile && it.connection.id == row.connection.id &&
                    it.connection.device == row.connection.device && it.connection.port == row.connection.port
            }?.let(actions::currentTerminalRow)
        }
        TerminalChoicesSheet(row.connection.device, choices, dismiss, onChoose = { session ->
            dismiss()
            val latest = currentRow()
            val chosen = latest?.let { actions.terminalChoices(it).firstOrNull { option -> option.id == session.id } }
            if (chosen != null) onOpenTerminal(chosen.id)
            else context.notice(context.getString(if (latest == null) R.string.files_tunnel_down else R.string.terminal_session_gone), NoticeKind.WARN)
        }, onNew = {
            dismiss()
            currentRow()?.let { latest -> openNewTerminal(latest, actions, ui, onOpenTerminal) }
                ?: context.notice(context.getString(R.string.files_tunnel_down), NoticeKind.WARN)
        })
    }
    KeyLoginDialogs(actions.keyLogin)
    ui.filesLogin?.let { row ->
        SshLoginDialog(
            target = "${row.connection.device}:${row.connection.port}",
            initial = actions.sshLogin(row),
            hasRememberedPassword = { actions.hasRememberedPassword(row, it) },
            onConnect = { user, method: SshAuthMethod, password, remember ->
                ui.filesLogin = null
                // As Terminal needs it: the tunnel first; the file screen waits for it.
                if (row.tunnel == null && row.pending == null) notificationsFirst { actions.connect(row) }
                actions.openFiles(row, user, method, password, remember)?.let(onOpenFiles)
            },
            onDismiss = { ui.filesLogin = null },
        )
    }
    ui.login?.let { row ->
        SshLoginDialog(
            target = "${row.connection.device}:${row.connection.port}",
            initial = actions.sshLogin(row),
            hasRememberedPassword = { actions.hasRememberedPassword(row, it) },
            onConnect = { user, method: SshAuthMethod, password, remember ->
                ui.login = null
                // "Change login" from "⋮" may come with the tunnel down: it is brought up first.
                val current = if (resolveSshRow == null) row else resolveSshRow()?.takeIf {
                    it.pending == null && (row.tunnel == null || it.opensFromReference())
                }
                if (current == null) {
                    context.notice(context.getString(R.string.files_tunnel_down), NoticeKind.WARN)
                } else {
                    val open = { actions.openSshWhenUp(current, user, method, password, remember, onOpenTerminal) }
                    if (current.tunnel == null && current.pending == null) notificationsFirst(open) else open()
                }
            },
            onDismiss = { ui.login = null },
        )
    }
    ui.direct?.let { row ->
        val kept = row.tunnel?.direct == DirectMode.KEPT
        val device = row.connection.device
        AppAlertDialog(
            onDismissRequest = { ui.direct = null },
            title = { Text(stringResource(if (kept) R.string.state_kept_through_server else R.string.state_through_server)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(if (kept) R.string.direct_kept_text else R.string.direct_failed_text, device))
                    androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            ui.direct = null
                            actions.retryDirect(row)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AppTheme.colors.accent),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.retry_direct)) }
                    if (!kept) {
                        OutlinedButton(
                            onClick = {
                                ui.direct = null
                                actions.keepThroughServer(row)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.keep_through_server), color = AppTheme.colors.accent) }
                    }
                }
            },
            // The two answers are the buttons above, full width; tapping outside closes it.
            confirmButton = {},
        )
    }
    ui.editing?.let { row ->
        // Live, not as the row was when "Change" was tapped: a tunnel may come up meanwhile.
        val now = rows.firstOrNull { it.key == row.key } ?: row
        var plugins by rememberSaveable { mutableStateOf(false) }
        ConnectionSheet(
            device = row.connection.device,
            editing = row.connection,
            portLocked = now.active || now.pending != null,
            existing = existing(row.profile),
            ports = rememberLocalPortContext(actions, row.profile),
            onSave = { connection, _, done -> actions.save(row.profile, connection, previous = row.connection, connectNow = false, onDone = done) },
            onDismiss = { ui.editing = null },
            onPlugins = { plugins = true },
        )
        if (plugins) {
            PluginsSheet(row.profile, row.connection.id, subtitle = connectionLabel(LocalContext.current, row.connection), onDismiss = { plugins = false })
        }
    }
}

private fun openInBrowser(context: Context, connection: Connection, localPort: Int) {
    val scheme = if (connection.https) "https" else "http"
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$scheme://127.0.0.1:$localPort/")))
    } catch (_: ActivityNotFoundException) {
        context.notice(context.getString(R.string.no_browser), NoticeKind.WARN)
    }
}

/** Hands the tunnel to an SSH app (Termius, JuiceSSH, …); a toast if none is installed. */
private fun openSshExternally(context: Context, user: String, localPort: Int) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("ssh://${Uri.encode(user)}@127.0.0.1:$localPort")))
    } catch (_: ActivityNotFoundException) {
        context.notice(context.getString(R.string.no_ssh_app), NoticeKind.WARN)
    }
}
