package ru.adsrv.frpjump.ui.devices

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ru.adsrv.frpjump.wbcloud.WbWebTarget
import ru.adsrv.frpjump.wbcloud.WbWebKind
import ru.adsrv.frpjump.ui.web.probeSupported
import ru.adsrv.frpjump.wbcloud.openWeb
import androidx.compose.foundation.border
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.devices.DeviceRow
import ru.adsrv.frpjump.ui.enroll.WbSignIn
import ru.adsrv.frpjump.ui.SearchBar
import ru.adsrv.frpjump.ui.SearchGlyph
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ui.HeaderControlHeight
import ru.adsrv.frpjump.ui.HeaderControlRadius
import ru.adsrv.frpjump.ui.HeaderFaceInset
import ru.adsrv.frpjump.ui.mainTabHeaderFrame
import ru.adsrv.frpjump.ui.profiles.ProfileItem
import ru.adsrv.frpjump.wbcloud.WbCatalog
import ru.adsrv.frpjump.wbcloud.WbCatalogView

@Composable
internal fun WbDevicesScreen(vm: DevicesViewModel, profileId: String, catalog: WbCatalog, view: WbCatalogView, state: DevicesUiState,
    profiles: List<ProfileItem>, onProfiles: () -> Unit, onSettings: () -> Unit, onAsk: ((String, DeviceRow) -> Unit)?, onWeb: (WbWebTarget) -> Unit, onTerminal: (ru.adsrv.frpjump.wbcloud.WbTerminalTarget) -> Unit,
    onFiles: (ru.adsrv.frpjump.wbcloud.WbTerminalTarget) -> Unit) {
    var signingIn by remember(catalog) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var paging by remember(catalog) { mutableStateOf<Job?>(null) }
    var webJob by remember(catalog) { mutableStateOf<Job?>(null) }
    var webLoading by remember(catalog) { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun cancelWeb() { webJob?.cancel(); webJob = null; webLoading = null }
    DisposableEffect(lifecycle, catalog, view.selected?.id) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) cancelWeb() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); cancelWeb() }
    }
    val currentOnWeb by rememberUpdatedState(onWeb)
    val failed = stringResource(R.string.wb_web_failed)
    val retry = stringResource(R.string.wb_retry)
    val updateWebView = stringResource(R.string.wb_web_update_webview)
    fun openWeb(row: DeviceRow, kind: WbWebKind) {
        if (kind == WbWebKind.SSH_PROBE && !probeSupported()) {
            scope.launch { snackbar.showSnackbar(updateWebView) }
            return
        }
        if (webLoading != null) return
        cancelWeb()
        snackbar.currentSnackbarData?.dismiss()
        val serial = row.serialNumber ?: return
        webJob = scope.launch {
            try {
                do {
                    val current = catalog.view.value
                    if (current.selected?.id != view.selected?.id || current.controllers.orEmpty().none {
                            it.name == row.name && it.serialNumber == serial && it.online && !it.stale
                        }) break
                    webLoading = row.name
                    val target = try { catalog.openWeb(profileId, serial, row.label?.takeIf { it.isNotBlank() } ?: serial, kind) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                    webLoading = null
                    val latest = catalog.view.value
                    val eligible = latest.selected?.id == view.selected?.id && latest.controllers.orEmpty().any {
                        it.name == row.name && it.serialNumber == serial && it.online && !it.stale
                    }
                    if (!eligible) break
                    if (target != null) { currentOnWeb(target); break }
                } while (snackbar.showSnackbar(failed, retry, withDismissAction = true, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
            } finally { if (webJob === currentCoroutineContext().job) { webLoading = null; webJob = null } }
        }
    }
    fun openSshService(row: DeviceRow, open: (ru.adsrv.frpjump.wbcloud.WbTerminalTarget) -> Unit) {
        cancelWeb()
        snackbar.currentSnackbarData?.dismiss()
        val serial = row.serialNumber
        val organization = view.selected?.id
        val latest = catalog.view.value
        if (state.profile == profileId && serial != null && organization != null && latest.selected?.id == organization &&
            latest.controllers.orEmpty().any { it.name == row.name && it.serialNumber == serial && it.online && !it.stale }) {
            open(ru.adsrv.frpjump.wbcloud.WbTerminalTarget(profileId, organization, row.name, serial, row.label?.takeIf { it.isNotBlank() } ?: serial))
        }
    }
    LaunchedEffect(catalog) { catalog.refresh() }
    if (signingIn) {
        WbSignIn(onBack = { signingIn = false }, onDone = { signingIn = false }, reauthenticate = catalog)
        return
    }
    WbDevicesContent(view, state, profiles.firstOrNull { it.id == profileId }, onProfiles, onSettings,
        onSelect = { org ->
            cancelWeb()
            snackbar.currentSnackbarData?.dismiss()
            paging?.cancel()
            if (org == null) catalog.leaveOrganization() else paging = scope.launch { catalog.select(org) }
        },
        onRefresh = { paging?.cancel(); paging = scope.launch { catalog.pull() } },
        onMore = { paging = scope.launch { catalog.more() } },
        onFilter = { vm.loadCloudFiltered(catalog) }, onSignIn = { signingIn = true },
        onFavorite = { id -> if (state.profile == profileId) vm.toggleFavorite(profileId, id) { error -> if (error != null) scope.launch { snackbar.showSnackbar(error) } } },
        snackbar = snackbar, webLoading = webLoading, onWeb = { openWeb(it, WbWebKind.HOME_UI) }, onSshProbe = { openWeb(it, WbWebKind.SSH_PROBE) },
        onTerminal = { openSshService(it, onTerminal) }, onFiles = { openSshService(it, onFiles) }, onCancelWeb = ::cancelWeb,
        onAsk = onAsk?.let { ask -> { row -> if (state.profile == profileId) ask(profileId, row) } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WbDevicesContent(view: WbCatalogView, state: DevicesUiState, current: ProfileItem?,
    onProfiles: () -> Unit, onSettings: () -> Unit,
    onSelect: (ru.adsrv.frpjump.wbcloud.WbOrganization?) -> Unit,
    onRefresh: () -> Unit, onMore: () -> Unit, onFilter: suspend () -> Unit, onSignIn: () -> Unit,
    onFavorite: (String) -> Unit, onAsk: ((DeviceRow) -> Unit)? = null, snackbar: SnackbarHostState = remember { SnackbarHostState() },
    webLoading: String? = null, onWeb: ((DeviceRow) -> Unit)? = null, onSshProbe: ((DeviceRow) -> Unit)? = null, onTerminal: ((DeviceRow) -> Unit)? = null,
    onFiles: ((DeviceRow) -> Unit)? = null, onCancelWeb: () -> Unit = {}) {
    var query by rememberSaveable(view.selected?.id) { mutableStateOf("") }
    var online by rememberSaveable(view.selected?.id) { mutableStateOf(false) }
    var searching by rememberSaveable(view.selected?.id) { mutableStateOf(false) }
    val open = remember(view.selected?.id) { OpenRow() }
    LaunchedEffect(query, online, view.selected?.id, view.refreshVersion) { if (query.isNotBlank() || online) onFilter() }
    BackHandler(view.selected != null) { onSelect(null) }
    Scaffold(modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)), snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        if (view.selected == null) DevicesHeader(current, onProfiles, onSettings, onSearch = null, showOnline = false)
        else if (searching) SearchBar(query, { query = it }, { searching = false }, true, {},
            stringResource(R.string.devices_search), stringResource(R.string.devices_search_hint), retainQuery = true)
        else Row(Modifier.statusBarsPadding().mainTabHeaderFrame()) {
            TextButton(onClick = { onSelect(null) }, modifier = Modifier.size(48.dp)) { Text("‹") }
            Text(view.selected.name, style = MaterialTheme.typography.titleLarge, maxLines = 1,
                modifier = Modifier.weight(1f).padding(top = 12.dp))
            IconButton(onClick = { searching = true }, modifier = Modifier.size(48.dp)) {
                Box(Modifier.padding(HeaderFaceInset).heightIn(min = HeaderControlHeight)
                    .background(AppTheme.colors.card, RoundedCornerShape(HeaderControlRadius))
                    .border(1.dp, AppTheme.colors.outline, RoundedCornerShape(HeaderControlRadius)).padding(7.dp), contentAlignment = Alignment.Center) {
                    Icon(SearchGlyph, contentDescription = stringResource(R.string.devices_search))
                }
            }
            val onlineLabel = stringResource(R.string.wb_online_only)
            Box(Modifier.heightIn(min = 48.dp).toggleable(online, role = Role.Switch, onValueChange = { online = it })
                .semantics { contentDescription = onlineLabel }, contentAlignment = Alignment.Center) {
                Text("● ${if (view.nextPage == null) view.controllers.orEmpty().count { it.online }.toString() else "–"}", modifier = Modifier
                    .background(if (online) AppTheme.colors.accentContainer else AppTheme.colors.card, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp))
            }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (view.reauthentication) {
                Text(stringResource(R.string.wb_session_expired), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                TextButton(onClick = onSignIn) { Text(stringResource(R.string.wb_reauthenticate)) }
            }
            view.error?.let { Text(stringResource(R.string.wb_catalog_failed)); TextButton(onClick = onRefresh) { Text(stringResource(R.string.wb_retry)) } }
            if (view.loading && view.organizations == null) CircularProgressIndicator(Modifier.padding(16.dp))
            if (view.reauthentication) return@Column
            if (view.selected == null) {
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(view.organizations.orEmpty(), key = { it.id }) { org ->
                        Surface(Modifier.fillMaxWidth().clickable { onSelect(org) }, color = AppTheme.colors.card, shape = RoundedCornerShape(16.dp)) {
                            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(org.name)
                                    view.counts[org.id]?.let { Text(stringResource(R.string.wb_device_count, it), color = AppTheme.colors.muted) }
                                }
                                Text("›", color = AppTheme.colors.muted)
                            }
                        }
                    }
                    if (view.organizations?.isEmpty() == true) item { Text(stringResource(R.string.wb_no_organizations)) }
                }
            } else {
                DeviceRows(state.copy(devices = view.controllers, refreshing = view.loading), query, online, { online = false }, open,
                    onPull = onRefresh, onOpen = null, onEdit = { _, _ -> },
                    onFavorite = onFavorite, onAsk = onAsk, webLoading = webLoading, onWeb = onWeb, onSshProbe = onSshProbe, onTerminal = onTerminal, onFiles = onFiles, onCancelWeb = onCancelWeb,
                    onMore = if (view.nextPage != null && !view.loading && view.error == null && query.isBlank() && !online) onMore else null)
            }
        }
    }
}
