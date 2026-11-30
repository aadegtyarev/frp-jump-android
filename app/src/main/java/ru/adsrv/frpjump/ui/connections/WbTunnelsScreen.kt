package ru.adsrv.frpjump.ui.connections

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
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
internal fun WbTunnelsPanel(scope: WbDeviceScope, catalog: WbCatalog?, currentProfile: String?, query: String,
    onWeb: (WbWebTarget) -> Unit, onTerminal: (WbTerminalTarget) -> Unit, onFiles: (WbTerminalTarget) -> Unit) {
    val view by (catalog?.view ?: remember { kotlinx.coroutines.flow.MutableStateFlow(WbCatalogView()) }).collectAsStateWithLifecycle()
    val row = if (currentProfile == scope.profile) wbScopedRow(scope, view) else null
    val currentProfileNow by rememberUpdatedState(currentProfile)
    val coroutine = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var webJob by remember(scope) { mutableStateOf<Job?>(null) }
    var webLoading by remember(scope) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun cancelWeb() { webJob?.cancel(); webJob = null; webLoading = false }
    DisposableEffect(lifecycle, scope, catalog) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) cancelWeb() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); cancelWeb() }
    }
    fun eligible(): DeviceRow? = catalog?.view?.value?.let { wbScopedRow(scope, it) }
        ?.takeIf { currentProfileNow == scope.profile && it.online && !it.stale && !it.disabled }
    fun terminal(files: Boolean) {
        cancelWeb()
        val found = eligible() ?: return
        val target = WbTerminalTarget(scope.profile, scope.organization, scope.name, scope.serial, found.label?.takeIf { it.isNotBlank() } ?: scope.serial)
        if (files) onFiles(target) else onTerminal(target)
    }
    val failed = stringResource(R.string.wb_web_failed)
    val retry = stringResource(R.string.wb_retry)
    val updateWebView = stringResource(R.string.wb_web_update_webview)
    fun web(kind: WbWebKind) {
        if (kind == WbWebKind.SSH_PROBE && !ru.adsrv.frpjump.ui.web.probeSupported()) {
            coroutine.launch { snackbar.showSnackbar(updateWebView) }
            return
        }
        if (catalog == null || webLoading || eligible() == null) return
        snackbar.currentSnackbarData?.dismiss()
        webJob = coroutine.launch {
            try {
                do {
                    val found = eligible() ?: break
                    webLoading = true
                    val target = try { catalog.openWeb(scope.profile, scope.serial, found.label?.takeIf { it.isNotBlank() } ?: scope.serial, kind) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                    webLoading = false
                    if (eligible() == null) break
                    if (target != null) { onWeb(target); break }
                } while (snackbar.showSnackbar(failed, retry, withDismissAction = true, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
            } finally { if (webJob === currentCoroutineContext().job) { webJob = null; webLoading = false } }
        }
    }
    Column(Modifier.fillMaxWidth().testTag("wb_tunnels"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WbTunnelsContent(scope, row, query, webLoading, view.loading, { web(WbWebKind.HOME_UI) }, { terminal(false) }, { terminal(true) }, { web(WbWebKind.SSH_PROBE) }, ::cancelWeb)
        if (view.error != null && catalog != null && currentProfile == scope.profile && view.selected?.id == scope.organization) TextButton(onClick = { coroutine.launch { catalog.refreshController(scope.organization, scope.name, scope.serial) { currentProfileNow == scope.profile } } }) { Text(stringResource(R.string.wb_retry)) }
        SnackbarHost(snackbar)
    }
}

@Composable
internal fun WbTunnelsContent(scope: WbDeviceScope, row: DeviceRow?, query: String, webLoading: Boolean = false, loading: Boolean = false,
    onWeb: () -> Unit, onTerminal: () -> Unit, onFiles: () -> Unit, onProbe: () -> Unit, onCancel: () -> Unit = {}) {
    val colors = AppTheme.colors
    val enabled = row != null && row.online && !row.stale && !row.disabled
    val search = query.trim()
    val deviceMatches = search.isBlank() || ru.adsrv.frpjump.devices.searchMatches(scope.name, search) || ru.adsrv.frpjump.devices.searchMatches(scope.serial, search) || ru.adsrv.frpjump.devices.searchMatches(row?.label, search)
    val sshMatches = deviceMatches || ru.adsrv.frpjump.devices.searchMatches(stringResource(R.string.kind_ssh), search)
    val webMatches = deviceMatches || ru.adsrv.frpjump.devices.searchMatches(stringResource(R.string.kind_web), search)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(row?.label?.takeIf { it.isNotBlank() } ?: scope.serial, modifier = Modifier.padding(start = 4.dp).semantics { heading() }, color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(when {
            row == null && loading -> R.string.device_checking
            row == null -> R.string.wb_controller_unavailable
            row.checking -> R.string.device_checking
            row.stale -> R.string.profile_information_stale
            !row.online || row.disabled -> R.string.state_device_offline
            else -> R.string.device_online
        }), color = colors.muted)
        if (!sshMatches && !webMatches) Text(stringResource(R.string.connections_no_match, search), color = colors.muted,
            modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite })
        if (sshMatches) ConnectionCardSurface(active = false, modifier = Modifier.fillMaxWidth().testTag("wb_ssh_card")) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.kind_ssh), fontSize = 17.sp, modifier = Modifier.weight(1f))
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menu = true }, enabled = enabled, modifier = Modifier.testTag("wb_ssh_menu")) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more)) }
                        ru.adsrv.frpjump.ui.AppDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.wb_ssh_probe)) }, onClick = { menu = false; onProbe() })
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onTerminal, enabled = enabled, modifier = Modifier.testTag("wb_terminal")) { Icon(TerminalGlyph, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.terminal)) }
                    IconButton(onClick = onFiles, enabled = enabled, modifier = Modifier.testTag("wb_files")) { Icon(FolderGlyph, stringResource(R.string.files), tint = if (enabled) colors.accent else colors.muted) }

                }
            }
        }
        if (webLoading) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(20.dp)); TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } }
        if (webMatches) ConnectionCardSurface(active = false, modifier = Modifier.fillMaxWidth().testTag("wb_web_card")) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 2.dp)) {
                Text(stringResource(R.string.kind_web), fontSize = 17.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onWeb, enabled = enabled && !webLoading, modifier = Modifier.testTag("wb_web")) { Icon(GlobeGlyph, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.open)) }
                }
            }
        }
    }
}
