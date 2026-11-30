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
internal fun WbTunnelsPanel(scope: WbDeviceScope, catalog: WbCatalog?, routeProfile: String?, query: String,
    onWeb: (WbWebTarget) -> Unit, onTerminal: (WbTerminalTarget) -> Unit, onFiles: (WbTerminalTarget) -> Unit,
    isOwner: () -> Boolean = { true }) {
    val view by (catalog?.view ?: remember { kotlinx.coroutines.flow.MutableStateFlow(WbCatalogView()) }).collectAsStateWithLifecycle()
    val row = if (routeProfile == scope.profile) wbScopedRow(scope, view) else null
    val routeProfileNow by rememberUpdatedState(routeProfile)
    val coroutine = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var webJob by remember(scope) { mutableStateOf<Job?>(null) }
    var webLoading by remember(scope) { mutableStateOf(false) }
    var services by remember(scope, catalog) { mutableStateOf<List<WbService>?>(null) }
    var servicesLoading by remember(scope, catalog) { mutableStateOf(false) }
    var servicesError by remember(scope, catalog) { mutableStateOf(false) }
    var editing by remember(scope) { mutableStateOf(false) }
    var saving by remember(scope) { mutableStateOf(false) }
    var uncertain by remember(scope) { mutableStateOf(false) }
    var servicesJob by remember(scope, catalog) { mutableStateOf<Job?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var started by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    fun cancelWeb() { webJob?.cancel(); webJob = null; webLoading = false }
    DisposableEffect(lifecycle, scope, catalog) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) started = true
            if (event == Lifecycle.Event.ON_STOP) { started = false; cancelWeb(); servicesJob?.cancel(); services = null }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); cancelWeb(); servicesJob?.cancel() }
    }
    fun eligible(): DeviceRow? = catalog?.view?.value?.let { wbScopedRow(scope, it) }
        ?.takeIf { isOwner() && routeProfileNow == scope.profile && it.online && !it.stale && !it.disabled }
    fun loadServices() {
        if (catalog == null || eligible() == null || servicesLoading || saving) return
        servicesJob?.cancel()
        servicesJob = coroutine.launch {
            servicesLoading = true
            try {
                val result = catalog.services(scope.organization, scope.name, scope.serial) { isOwner() && eligible() != null }
                check(result.all { validWbServicePort(it.port) && it.displayName.length <= 64 } && result.distinctBy { it.port }.size == result.size)
                if (eligible() != null) { services = result; servicesError = false; uncertain = false }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { servicesError = true }
            finally { servicesLoading = false }
        }
    }
    LaunchedEffect(scope, catalog, row?.online, row?.stale, row?.disabled, routeProfile, started, servicesLoading) {
        if (eligible() == null) services = null
        else if (started && services == null && !servicesError) loadServices()
    }
    fun saveService(port: Int, name: String) {
        if (catalog == null || eligible() == null || saving || uncertain || services == null || services!!.any { it.port == port }) return
        servicesJob?.cancel()
        servicesJob = coroutine.launch {
            saving = true
            uncertain = true
            try {
                val saved = catalog.addService(scope.organization, scope.name, scope.serial, port, name) { isOwner() && eligible() != null }
                check(saved.port == port)
                if (eligible() != null) { services = services.orEmpty() + saved; uncertain = false; editing = false }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            finally { saving = false }
        }
    }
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
        if (catalog == null || webLoading || eligible() == null || (kind is WbWebKind.ServicePort && services.orEmpty().none { it.port == kind.port })) return
        snackbar.currentSnackbarData?.dismiss()
        webJob = coroutine.launch {
            try {
                do {
                    val found = eligible() ?: break
                    webLoading = true
                    val target = try {
                        if (kind is WbWebKind.ServicePort) {
                            check(catalog.confirmController(scope.organization, scope.name, scope.serial))
                        }
                        catalog.openWeb(scope.profile, scope.serial, found.label?.takeIf { it.isNotBlank() } ?: scope.serial, kind) { isOwner() && eligible() != null && (kind !is WbWebKind.ServicePort || services.orEmpty().any { it.port == kind.port }) }
                    }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                    webLoading = false
                    if (eligible() == null) break
                    if (target != null) { onWeb(target); break }
                } while (snackbar.showSnackbar(failed, retry, withDismissAction = true, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
            } finally { if (webJob === currentCoroutineContext().job) { webJob = null; webLoading = false } }
        }
    }
    Column(Modifier.fillMaxWidth().testTag("wb_tunnels"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WbTunnelsContent(scope, row, query, webLoading, view.loading, { web(WbWebKind.HOME_UI) }, { terminal(false) }, { terminal(true) }, { web(WbWebKind.SSH_PROBE) }, ::cancelWeb,
            services = if (eligible() != null) services.orEmpty() else emptyList(), onAdd = { editing = true }.takeIf { eligible() != null && services != null && !servicesLoading }, onService = { web(WbWebKind.ServicePort(it.port)) })
        if (servicesLoading) CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp))
        if (servicesError && eligible() != null) TextButton(onClick = ::loadServices) { Text(stringResource(R.string.wb_web_services_failed) + " · " + stringResource(R.string.wb_retry)) }
        if (editing) WbServiceSheet(row?.label?.takeIf { it.isNotBlank() } ?: scope.serial, services.orEmpty(), saving, uncertain, servicesLoading, eligible() != null,
            onDismiss = { if (!saving) editing = false }, onSave = ::saveService, onRefresh = ::loadServices)
        if (view.error != null && catalog != null && routeProfile == scope.profile && view.selected?.id == scope.organization) TextButton(onClick = { coroutine.launch { catalog.refreshController(scope.organization, scope.name, scope.serial) { routeProfileNow == scope.profile } } }) { Text(stringResource(R.string.wb_retry)) }
        SnackbarHost(snackbar)
    }
}

@Composable
internal fun WbTunnelsContent(scope: WbDeviceScope, row: DeviceRow?, query: String, webLoading: Boolean = false, loading: Boolean = false,
    onWeb: () -> Unit, onTerminal: () -> Unit, onFiles: () -> Unit, onProbe: () -> Unit, onCancel: () -> Unit = {},
    services: List<WbService> = emptyList(), onAdd: (() -> Unit)? = null, onService: (WbService) -> Unit = {}) {
    val colors = AppTheme.colors
    val addLabel = stringResource(R.string.wb_new_web_service)
    val enabled = row != null && row.online && !row.stale && !row.disabled
    val search = query.trim()
    val deviceMatches = search.isBlank() || ru.adsrv.frpjump.devices.searchMatches(scope.name, search) || ru.adsrv.frpjump.devices.searchMatches(scope.serial, search) || ru.adsrv.frpjump.devices.searchMatches(row?.label, search)
    val sshMatches = deviceMatches || ru.adsrv.frpjump.devices.searchMatches(stringResource(R.string.kind_ssh), search)
    val webMatches = deviceMatches || ru.adsrv.frpjump.devices.searchMatches(stringResource(R.string.kind_web), search)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(row?.label?.takeIf { it.isNotBlank() } ?: scope.serial, modifier = Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (onAdd != null) IconButton(onClick = onAdd, modifier = Modifier.testTag("wb_add_service")) { Icon(ru.adsrv.frpjump.ui.PlusGlyph, contentDescription = addLabel, tint = colors.accent) }
        }
        Text(stringResource(when {
            row == null && loading -> R.string.device_checking
            row == null -> R.string.wb_controller_unavailable
            row.checking -> R.string.device_checking
            row.stale -> R.string.profile_information_stale
            !row.online || row.disabled -> R.string.state_device_offline
            else -> R.string.device_online
        }), color = colors.muted)
        val matchedServices = services.filter { deviceMatches || ru.adsrv.frpjump.devices.searchMatches(it.displayName, search) || ru.adsrv.frpjump.devices.searchMatches(it.port.toString(), search) || webMatches }
        if (!sshMatches && !webMatches && matchedServices.isEmpty()) Text(stringResource(R.string.connections_no_match, search), color = colors.muted,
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
        if (webMatches) WbWebCard(stringResource(R.string.kind_web), null, "wb_web_card", "wb_web", enabled && !webLoading, onWeb)
        matchedServices.forEach { service ->
            WbWebCard(service.displayName.ifBlank { service.port.toString() }, "${stringResource(R.string.kind_web)} · ${service.port}",
                "wb_service_${service.port}", "wb_service_open_${service.port}", enabled && !webLoading) { onService(service) }
        }
    }
}

@Composable
private fun WbWebCard(title: String, detail: String?, cardTag: String, actionTag: String, enabled: Boolean, onOpen: () -> Unit) {
    val colors = AppTheme.colors
    ConnectionCardSurface(active = false, modifier = Modifier.fillMaxWidth().testTag(cardTag)) {
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 2.dp)) {
            Text(title, fontSize = 17.sp, color = colors.ink)
            if (detail != null) Text(detail, color = colors.muted, fontSize = 13.sp)
            TextButton(onClick = onOpen, enabled = enabled, modifier = Modifier.testTag(actionTag)) {
                Icon(GlobeGlyph, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.open))
            }
        }
    }
}
