package ru.adsrv.frpjump.ui.connections

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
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
    onAdd: (WbDeviceScope, DeviceRow) -> Unit, savedContent: @Composable (WbSavedRow) -> Unit) {
    val view by (catalog?.view ?: remember { kotlinx.coroutines.flow.MutableStateFlow(WbCatalogView()) }).collectAsStateWithLifecycle()
    val row = if (routeProfile == scope.profile) wbScopedRow(scope, view) else null
    val canAdd = storeAvailable && isOwner() && row != null && !row.stale && !row.disabled
    Column(Modifier.fillMaxWidth().testTag("wb_tunnels"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!storeAvailable) Text(stringResource(R.string.wb_saved_unavailable), color = AppTheme.colors.error)
        WbScopedContent(scope, row, query, savedItems, canAdd, { row?.let { onAdd(scope, it) } }, savedContent)
    }
}

/** The selected controller and global list consume the same saved rows and cards. */
@Composable
internal fun WbScopedContent(scope: WbDeviceScope, row: DeviceRow?, query: String, savedItems: List<WbSavedTunnel>,
    canAdd: Boolean, onAdd: () -> Unit, savedContent: @Composable (WbSavedRow) -> Unit) {
    val rows = savedItems.filter { it.organization == scope.organization && it.controller == scope.name && it.serial == scope.serial }
        .map { WbSavedRow(scope.profile, it) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val matches = rows.filter { wbSavedMatches(it, query, context) }
    val title = row?.label?.takeIf { it.isNotBlank() } ?: rows.firstOrNull()?.item?.deviceTitle ?: scope.serial
    val addLabel = stringResource(R.string.tunnels_add_for, title, scope.profile)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { SharedGroupHeader(title, row, null, true, showDeviceLabel = false) }
        if (rows.isNotEmpty()) GroupAdd(addLabel, canAdd, "wb_add_service", onAdd)
    }
    if (rows.isEmpty()) TunnelEmpty(addLabel, enabled = canAdd, onAdd = onAdd)
    else if (matches.isEmpty()) Text(stringResource(R.string.connections_no_match, query.trim()), color = AppTheme.colors.muted)
    else matches.forEach { savedContent(it) }
}

@Composable
internal fun WbTargetCard(kind: WbSavedKind, title: String, port: Int?, enabled: Boolean, cardTag: String, actionTag: String,
    onOpen: () -> Unit, onFiles: (() -> Unit)? = null, onRemove: (() -> Unit)? = null, filesEnabled: Boolean = enabled) {
    val colors = AppTheme.colors
    val ssh = kind == WbSavedKind.SSH
    val label = stringResource(if (ssh) R.string.terminal else R.string.open)
    val shown = if (kind == WbSavedKind.WEB_SERVICE) title.ifBlank { port.toString() }
        else stringResource(if (ssh) R.string.kind_ssh else if (kind == WbSavedKind.GRAFANA) R.string.wb_grafana else R.string.kind_web)
    val detail = if (kind == WbSavedKind.WEB_SERVICE) "${stringResource(R.string.kind_web)} · $port" else null
    ConnectionCardSurface(active = false, modifier = Modifier.fillMaxWidth().testTag(cardTag).connectionCardActivation(enabled, label, onOpen)) {
        ConnectionCardLayout(showActions = true, dimmed = !enabled,
            header = {
                ConnectionCardTitle(androidx.compose.ui.text.AnnotatedString(shown), modifier = Modifier.weight(1f).padding(vertical = 8.dp), color = colors.ink)
                if (onRemove != null) {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        RoundButton(description = stringResource(R.string.connection_actions, shown), onClick = { menu = true }, modifier = Modifier.testTag("wb_saved_menu")) { size ->
                            Icon(androidx.compose.material.icons.Icons.Filled.MoreVert, null, tint = colors.muted, modifier = Modifier.size(size * 0.56f))
                        }
                        ru.adsrv.frpjump.ui.AppDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.wb_remove_saved)) }, onClick = { menu = false; onRemove() })
                        }
                    }
                }
            },
            body = { if (detail != null) Text(detail, color = colors.muted, fontSize = 14.sp) },
            actions = {
                ConnectionActionLink(label, if (ssh) TerminalGlyph else GlobeGlyph, stringResource(R.string.main_action_named, label, shown), true, enabled, actionTag, onOpen)
                if (ssh && onFiles != null) IconButton(onClick = onFiles, enabled = filesEnabled, modifier = Modifier.testTag("wb_files")) {
                    Icon(FolderGlyph, stringResource(R.string.files), tint = if (filesEnabled) colors.accent else colors.muted)
                }
            })
    }
}
