package ru.adsrv.frpjump.ui.connections

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.material3.*
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.devices.DeviceRow
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ui.FolderGlyph
import ru.adsrv.frpjump.ui.TerminalGlyph
import ru.adsrv.frpjump.ui.GlobeGlyph
import ru.adsrv.frpjump.wbcloud.*

/** Exact organization and controller selected on Devices. */
data class WbDeviceScope(val profile: String, val organization: String, val name: String, val serial: String)
internal fun wbScope(value: List<String>?): WbDeviceScope? = value?.takeIf { it.size == 5 && it[0] == "wb" && it.drop(1).all(String::isNotBlank) }
    ?.let { WbDeviceScope(it[1], it[2], it[3], it[4]) }

internal fun wbScopedRow(scope: WbDeviceScope, view: WbCatalogView): DeviceRow? =
    if (view.selected?.id != scope.organization || view.reauthentication) null else
        view.controllers.orEmpty().singleOrNull { it.name == scope.name && it.serialNumber == scope.serial }

@Composable
internal fun WbTunnelsPanel(scope: WbDeviceScope, catalog: WbCatalog?, routeProfile: String?, query: String,
    isOwner: () -> Boolean, savedItems: List<WbSavedTunnel>, storeAvailable: Boolean,
    onAdd: (WbDeviceScope, DeviceRow) -> Unit, savedContent: @Composable (WbSavedRow) -> Unit, showAdd: Boolean = true, visibleKeys: Set<String>? = null) {
    val view by (catalog?.view ?: remember { kotlinx.coroutines.flow.MutableStateFlow(WbCatalogView()) }).collectAsStateWithLifecycle()
    val row = if (routeProfile == scope.profile) wbScopedRow(scope, view) else null
    val canAdd = storeAvailable && isOwner() && row != null && !row.stale && !row.disabled
    Column(Modifier.fillMaxWidth().testTag("wb_tunnels"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!storeAvailable) Text(stringResource(R.string.wb_saved_unavailable), color = AppTheme.colors.error)
        WbScopedContent(scope, row, query, savedItems, canAdd, { row?.let { onAdd(scope, it) } }, savedContent, showAdd, visibleKeys)
    }
}

/** The selected controller and global list consume the same saved rows and cards. */
@Composable
internal fun WbScopedContent(scope: WbDeviceScope, row: DeviceRow?, query: String, savedItems: List<WbSavedTunnel>,
    canAdd: Boolean, onAdd: () -> Unit, savedContent: @Composable (WbSavedRow) -> Unit, showAdd: Boolean = true, visibleKeys: Set<String>? = null) {
    val rows = savedItems.filter { it.organization == scope.organization && it.controller == scope.name && it.serial == scope.serial }
        .map { WbSavedRow(scope.profile, it) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val matches = rows.filter { (visibleKeys == null || it.selectionKey() in visibleKeys) && wbSavedMatches(it, query, context) }
    val title = row?.label?.takeIf { it.isNotBlank() } ?: rows.firstOrNull()?.item?.deviceTitle ?: scope.serial
    val addLabel = stringResource(R.string.tunnels_add_for, title, scope.profile)
    val ordered = matches.filter { it.item.favorite } + matches.filterNot { it.item.favorite }
    val favoriteCount = ordered.count { it.item.favorite }
    @Composable fun heading() {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SharedGroupHeader(title, row, null, true, showDeviceLabel = false) }
            if (rows.isNotEmpty() && showAdd) GroupAdd(addLabel, canAdd, "wb_add_service", onAdd)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (favoriteCount > 0) SectionHeading(stringResource(R.string.connections_favorites), stringResource(R.string.connections_favorites_spoken), first = true)
        ordered.forEachIndexed { index, item ->
            if (index == favoriteCount) heading()
            key(item.selectionKey()) { savedContent(item) }
        }
        if (favoriteCount == ordered.size) heading()
        if (rows.isEmpty() && showAdd) TunnelEmpty(addLabel, enabled = canAdd, onAdd = onAdd)
        else if (rows.isNotEmpty() && matches.isEmpty() && !(visibleKeys != null && query.isNotBlank() && rows.any { wbSavedMatches(it, query, context) }))
        Text(stringResource(R.string.connections_no_match, query.trim()), color = AppTheme.colors.muted)
    }
}

@Composable
internal fun WbTargetCard(kind: WbSavedKind, title: String, port: Int?, enabled: Boolean, cardTag: String, actionTag: String,
    onOpen: () -> Unit, onFiles: (() -> Unit)? = null, onRemove: (() -> Unit)? = null, filesEnabled: Boolean = enabled,
    favorite: Boolean = false, deviceName: String? = null, revealed: Boolean = false, onCloseReveal: () -> Unit = {},
    onSelect: (() -> Unit)? = null, onFavorite: (() -> Unit)? = null, onAsk: (() -> Unit)? = null,
    terminal: ru.adsrv.frpjump.ssh.WbTransport? = null, onChangeLogin: (() -> Unit)? = null, active: Boolean = false) {
    val colors = AppTheme.colors
    val ssh = kind == WbSavedKind.SSH
    val terminalState = terminal?.state?.collectAsStateWithLifecycle()?.value
    val label = stringResource(if (ssh) R.string.terminal else R.string.open)
    val shown = if (kind == WbSavedKind.WEB_SERVICE) title.ifBlank { port.toString() }
        else stringResource(if (ssh) R.string.kind_ssh else if (kind == WbSavedKind.GRAFANA) R.string.wb_grafana else R.string.kind_web)
    val detail = when {
        ssh -> buildString {
            append(stringResource(R.string.wb_ssh_transport))
            if (terminalState == ru.adsrv.frpjump.ssh.SshState.Open && terminal?.authMethod != null) {
                append(" · "); append(terminal.user); append(" · ")
                append(stringResource(if (terminal.authMethod == ru.adsrv.frpjump.ssh.SshAuthMethod.KEY) R.string.ssh_method_key else R.string.ssh_method_password))
            }
        }
        kind == WbSavedKind.WEB_SERVICE -> "${stringResource(R.string.kind_web)} · $port"
        else -> null
    }
    val favoriteLabel = stringResource(if (favorite) R.string.favorite_remove else R.string.favorite_add)
    val askLabel = stringResource(R.string.terminal_ask_assistant)
    fun whenClosed(action: () -> Unit) { if (revealed) onCloseReveal() else action() }
    val cardModifier = Modifier.fillMaxWidth().testTag(cardTag).semantics {
        if (!enabled && !revealed && onSelect != null) onLongClick { onSelect(); true }
        customActions = listOfNotNull(onAsk?.let { ask -> CustomAccessibilityAction(askLabel) { ask(); true } },
            onFavorite?.let { action -> CustomAccessibilityAction(favoriteLabel) { action(); true } })
    }.then(if (enabled || revealed) Modifier.connectionCardActivation(true, if (revealed) null else label,
        onClick = { if (revealed) onCloseReveal() else onOpen() }, onLongClick = onSelect?.let { { whenClosed(it) } })
        else if (onSelect != null) Modifier.pointerInput(onSelect) { detectTapGestures(onLongPress = { onSelect() }) }
        else Modifier.connectionCardActivation(false, label, onClick = onOpen))
    ConnectionCardSurface(active = active, modifier = cardModifier) {
        ConnectionCardLayout(showActions = true, dimmed = !enabled,
            header = {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    val favoriteSpoken = stringResource(R.string.favorite_spoken)
                    ConnectionCardTitle(buildAnnotatedString {
                        append(shown)
                        if (favorite && deviceName == null) withStyle(SpanStyle(color = colors.muted, fontSize = 14.sp, fontWeight = FontWeight.Normal)) { append(" ★") }
                    }, modifier = if (favorite) Modifier.clearAndSetSemantics { contentDescription = "$shown, $favoriteSpoken" } else Modifier, color = colors.ink)
                    deviceName?.let { Text(it, color = colors.muted, fontSize = 13.sp) }
                }
                if (onRemove != null) {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        RoundButton(description = stringResource(R.string.connection_actions, shown), onClick = { whenClosed { menu = true } }, modifier = Modifier.testTag("wb_saved_menu")) { size ->
                            Icon(androidx.compose.material.icons.Icons.Filled.MoreVert, null, tint = colors.muted, modifier = Modifier.size(size * 0.56f))
                        }
                        ru.adsrv.frpjump.ui.AppDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (onChangeLogin != null) DropdownMenuItem(text = { Text(stringResource(R.string.terminal_change_login)) }, onClick = { menu = false; onChangeLogin() })
                            if (onFavorite != null) FavoriteAskMenuItems(favorite, onAsk = onAsk?.let { ask -> { menu = false; ask() } }, onFavorite = { menu = false; onFavorite() })
                            DropdownMenuItem(text = { Text(stringResource(R.string.wb_remove_saved)) }, onClick = { menu = false; onRemove() })
                        }
                    }
                }
            },
            body = {
                if (detail != null) Text(detail, color = colors.muted, fontSize = 14.sp)
                if (ssh) {
                    val connecting = !active && terminalState == ru.adsrv.frpjump.ssh.SshState.Connecting
                    val status = when {
                        active -> stringResource(R.string.terminal_state_open)
                        connecting -> stringResource(R.string.terminal_state_connecting)
                        else -> stringResource(R.string.wb_no_open_sessions)
                    }
                    Text(if (active || connecting) "${stringResource(R.string.terminal)} · $status" else status,
                        color = if (active) colors.accent else colors.muted, fontSize = 14.sp)
                }
            },
            actions = {
                ConnectionActionLink(label, if (ssh) TerminalGlyph else GlobeGlyph, stringResource(R.string.main_action_named, label, shown), true, enabled, actionTag) { whenClosed(onOpen) }
                if (ssh && onFiles != null) IconButton(onClick = { whenClosed(onFiles) }, enabled = filesEnabled, modifier = Modifier.testTag("wb_files")) {
                    Icon(FolderGlyph, stringResource(R.string.files), tint = if (filesEnabled) colors.accent else colors.muted)
                }
            })
    }
}
