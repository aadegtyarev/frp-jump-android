package ru.adsrv.frpjump.ui.connections

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.rememberModalBottomSheetState
import ru.adsrv.frpjump.ui.AppModalBottomSheet
import ru.adsrv.frpjump.ui.SheetHeader
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.adsrv.frpjump.FrpJumpApp
import ru.adsrv.frpjump.locale.Texts
import ru.adsrv.frpjump.notices.NoticeKind
import ru.adsrv.frpjump.connections.onTunnelCount
import ru.adsrv.frpjump.connections.TunnelsView
import ru.adsrv.frpjump.connections.tunnelsView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import ru.adsrv.frpjump.ui.mainTabHeaderFrame
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.snapshotFlow
import ru.adsrv.frpjump.tunnel.SessionOn
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import ru.adsrv.frpjump.ui.AssistantGlyph
import ru.adsrv.frpjump.ui.devices.OpenRow
import ru.adsrv.frpjump.ui.devices.SwipeReveal
import ru.adsrv.frpjump.ui.devices.closesOpenRow
import ru.adsrv.frpjump.ui.devices.touchesRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.connections.ConnectionRow
import ru.adsrv.frpjump.connections.DeviceGroup
import kotlinx.coroutines.awaitCancellation
import ru.adsrv.frpjump.tunnel.Waiting
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ui.caption
import ru.adsrv.frpjump.settings.GrantTarget
import ru.adsrv.frpjump.ui.devices.DeviceTile
import ru.adsrv.frpjump.ui.userText
import ru.adsrv.frpjump.ui.userMessage
import ru.adsrv.frpjump.ui.wasOnline

/**
 * The Connections tab: every saved connection of every profile, under its
 * device; devices with active connections first, then online ones, then
 * the rest. Each connection is the device card's own card. Search by
 * device or connection name once there are many.
 */
typealias WbCardRenderer = @Composable (WbSavedRow, WbCardUi) -> Unit
typealias WbScopedRenderer = @Composable (WbDeviceScope, String, Boolean, Set<String>?, @Composable (WbSavedRow, String?) -> Unit) -> Unit

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ConnectionsScreen(
    vm: ConnectionsViewModel,
    scopeRequest: ArrayList<String>? = null,
    onScopeConsumed: () -> Unit = {},
    onOpenWeb: (ConnectionRow) -> Unit,
    onOpenTerminal: (sessionId: Int) -> Unit,
    onOpenFiles: (targetId: Int) -> Unit,
    onOpenMqtt: (sessionId: Int) -> Unit,
    /** Opens the assistant chat with this draft (nothing is sent); null while the assistant is off: no such menu item and no such swipe. */
    onAskAssistant: ((ru.adsrv.frpjump.assistant.chat.ChatAttachment) -> Unit)? = null,
    onSettings: () -> Unit,
    cloudContent: WbScopedRenderer? = null,
    savedCloudContent: WbCardRenderer? = null,
    onAskSelected: ((List<ConnectionRow>, List<WbSavedRow>) -> Boolean)? = null,
    onCloudAdd: (WbSavedRow) -> Unit = {},
    wbActive: Set<WbDeviceScope> = emptySet(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val sessions by vm.actions.sessions.collectAsStateWithLifecycle(emptyList())
    val grants by vm.actions.assistantGrants.collectAsStateWithLifecycle()
    val ui = remember { ConnectionUi() }
    val actions = rememberRowActions(ui, vm.actions, onOpenWeb, onOpenTerminal, onOpenFiles, onOpenMqtt, onAskAssistant)
    // While the tab shows, the device lists are kept fresh, as on Devices.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            vm.shown(true)
            try {
                awaitCancellation()
            } finally {
                vm.shown(false)
            }
        }
    }
    val (onlyOn, setOnlyOn) = rememberOnlyOnFilter()
    var adding by remember { mutableStateOf<DeviceGroup?>(null) }
    ConnectionsContent(state, sessions, grants, ui, actions, scopeRequest, onScopeConsumed, onlyOn, setOnlyOn,
        onPull = vm::pull, onCloudPull = vm::pullCloud, onDisconnectAll = { done -> vm.actions.disconnectAll(done) },
        onDisconnectSelected = vm.actions::disconnectSelected, onForgetAssistant = vm.actions::forgetAssistant,
        onAdd = { adding = it }, onSettings = onSettings, cloudContent = cloudContent, savedCloudContent = savedCloudContent, onCloudAdd = onCloudAdd, onAskSelected = onAskSelected, wbActive = wbActive,
        cloudRefreshing = { scope ->
            val fallback = remember { kotlinx.coroutines.flow.MutableStateFlow(ru.adsrv.frpjump.wbcloud.WbCatalogView()) }
            val view by (vm.cloudCatalog(scope)?.view ?: fallback).collectAsStateWithLifecycle()
            view.loading
        })
    ConnectionDialogs(ui, vm.actions, existing = vm::connections, rows = state.rows, onOpenTerminal = onOpenTerminal, onOpenFiles = onOpenFiles)
    adding?.let { group ->
        val notificationsFirst = rememberNotificationsFirst()
        ConnectionSheet(device = group.name, editing = null, portLocked = false, existing = vm.connections(group.profile), ports = rememberLocalPortContext(vm.actions, group.profile),
            onSave = { connection, connectNow, done ->
                val save = { vm.actions.save(group.profile, connection, previous = null, connectNow = connectNow, onDone = done) }
                if (connectNow) notificationsFirst(save) else save()
            }, onDismiss = { adding = null })
    }
}

/** Shared production content; synthetic tests supply state and callbacks without activating profile runtimes. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun ConnectionsContent(
    state: ConnectionsUiState, sessions: List<SessionOn>, grants: Map<GrantTarget, AssistantMark>,
    ui: ConnectionUi, actions: RowActions, scopeRequest: ArrayList<String>?, onScopeConsumed: () -> Unit,
    onlyOn: Boolean, setOnlyOn: (Boolean) -> Unit, onPull: () -> Unit,
    onDisconnectAll: (() -> Unit) -> Unit, onDisconnectSelected: (Set<ru.adsrv.frpjump.tunnel.TunnelRef>) -> Unit,
    onForgetAssistant: (ConnectionRow) -> Unit, onAdd: (DeviceGroup) -> Unit,
    onSettings: () -> Unit,
    cloudContent: WbScopedRenderer? = null,
    savedCloudContent: WbCardRenderer? = null,
    onAskSelected: ((List<ConnectionRow>, List<WbSavedRow>) -> Boolean)? = null,
    onCloudAdd: (WbSavedRow) -> Unit = {},
    wbActive: Set<WbDeviceScope> = emptySet(),
    onCloudPull: suspend (WbDeviceScope) -> Unit = {},
    cloudRefreshing: @Composable (WbDeviceScope) -> Boolean = { false },
) {
    val colors = AppTheme.colors
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    // "Disconnect all": the tunnels show down at once, with Undo. Only one still being restored is told
    // to its server now: then it spins until every server was asked (the line below tells the rest).
    var disconnecting by remember { mutableStateOf(false) }

    val restoring = state.restoring?.takeIf { it > 0 }
    // Editing is transient; the applied query survives configuration changes and closing the editor.
    var searching by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var focusOnOpen by remember { mutableStateOf(false) }
    val closeSearch = {
        searching = false
        focusOnOpen = false
        focusManager.clearFocus()
    }
    BackHandler(enabled = searching) { closeSearch() }
    ru.adsrv.frpjump.ui.CloseSearchOnImeDismiss(searching, closeSearch)
    var scope by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable(stateSaver = listSaver(save = { it.toList() }, restore = { it.toSet() })) { mutableStateOf(setOf<String>()) }
    LaunchedEffect(scopeRequest) {
        if (scopeRequest != null) {
            scope = scopeRequest
            searching = false; query = ""; focusOnOpen = false; selected = emptySet()
            onScopeConsumed()
        }
    }
    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
    val cloudScope = wbScope(scope)
    val cloudCoroutine = androidx.compose.runtime.rememberCoroutineScope()
    var cloudJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle, cloudScope) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) cloudJob?.cancel()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); cloudJob?.cancel(); cloudJob = null }
    }
    fun included(group: DeviceGroup) = cloudScope == null && inDeviceScope(scope, group)
    val scoped = state.groups.filter(::included)
    val all = scoped.flatMap { it.rows }
    val selectedActive = selectedTunnelRefs(all, selected)
    val label: (ConnectionRow) -> String = { row -> if (row.saved) connectionLabel(context, row.connection) else context.getString(R.string.connection_unsaved, row.connection.port) }
    val actionScope = ru.adsrv.frpjump.connections.filterGroups(scoped, query, label)
    val actionRows = actionScope.flatMap { it.rows }
    val actionActive = selectedTunnelRefs(actionRows, actionRows.map { it.key }.toSet())
    val stopCount = actionActive.size + if (scope.isEmpty() && query.isBlank()) restoring ?: 0 else 0
    val wbScoped = state.wbSaved.filter { row ->
        if (cloudScope != null) row.profile == cloudScope.profile && row.item.organization == cloudScope.organization && row.item.controller == cloudScope.name && row.item.serial == cloudScope.serial
        else inSavedScope(scope, row)
    }
    fun wbIsActive(row: WbSavedRow) = row.item.kind == ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH &&
        WbDeviceScope(row.profile, row.item.organization, row.item.controller, row.item.serial) in wbActive
    val view = tunnelsView(scoped, onlyOn, query, anyOtherActive = wbScoped.any(::wbIsActive), label = label)
    val wbMatched = wbScoped.filter { wbSavedMatches(it, query, context) }
    val count = stopCount + wbMatched.count(::wbIsActive)
    val wbVisible = if (view.filtered) wbMatched.filter(::wbIsActive) else wbMatched
    val inAll = if (view.filtered && view.isEmpty && wbVisible.isEmpty() && query.isNotBlank())
        ((view.inAll ?: 0) + wbMatched.size).takeIf { it > 0 } else null

    // The row swiped open, one at a time; Back closes it first. A finger landing anywhere else, a scroll or a pull closes it too.
    val openRow = remember { OpenRow() }
    BackHandler(enabled = openRow.name != null) { openRow.close() }
    val renderWb: @Composable (WbSavedRow, String?) -> Unit = { row, deviceName ->
        val key = row.selectionKey()
        val selectionLabel = listOf(row.item.title.ifBlank { row.item.kind.name }, row.item.deviceTitle, profileLabel(row.profile, state.profileNames)).joinToString(" · ")
        SelectableTunnelRow(selectionLabel, selected.isNotEmpty(), key in selected,
            onToggle = { selected = if (key in selected) selected - key else selected + key }) {
            savedCloudContent?.invoke(row, WbCardUi(openRow, { selected = selected + key }, deviceName, wbIsActive(row)))
        }
    }
    LaunchedEffect(actionRows, wbVisible) {
        val eligible = actionRows.map { it.key }.toSet() + wbVisible.map { it.selectionKey() }
        selected = selected intersect eligible
    }

    val listState = rememberLazyListState()
    LaunchedEffect(listState, openRow) {
        snapshotFlow { listState.isScrollInProgress }.collect { if (it) openRow.close() }
    }
    LaunchedEffect(state.refreshing) { if (state.refreshing) openRow.close() }
    Column(Modifier.fillMaxSize().closesOpenRow(openRow)) {
        if (selected.isEmpty()) TunnelsHeader(
            searching = searching,
            query = query,
            onQuery = { query = it },
            onOpenSearch = {
                searching = true
                focusOnOpen = true
            },
            onCloseSearch = closeSearch,
            focusOnOpen = focusOnOpen,
            onFocused = { focusOnOpen = false },
            scopeOn = view.filtered,
            filterOn = onlyOn && count > 0,
            count = count,
            stopCount = stopCount,
            onFilter = setOnlyOn,
            stopBusy = disconnecting,
            onStopAll = {
                if (scope.isEmpty() && query.isBlank()) { disconnecting = true; onDisconnectAll { disconnecting = false } }
                else onDisconnectSelected(actionActive)
            },
            onSettings = onSettings,
            deviceFilter = {
                val scopedFilter = scope.isNotEmpty()
                Row(
                    modifier = Modifier.drawBehind {
                        if (scopedFilter) {
                            val inset = 5.dp.toPx()
                            val stroke = 1.dp.toPx()
                            val topLeft = Offset(inset, inset)
                            val surfaceSize = Size(size.width - 2 * inset, size.height - 2 * inset)
                            val radius = CornerRadius(TunnelsControlRadius.toPx())
                            drawRoundRect(colors.card, topLeft, surfaceSize, radius)
                            val start = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width / 2
                            val end = if (layoutDirection == LayoutDirection.Ltr) size.width / 2 else size.width
                            clipRect(left = start, right = end) { drawRoundRect(colors.accentContainer, topLeft, surfaceSize, radius) }
                            drawRoundRect(colors.outline, topLeft, surfaceSize, radius, style = Stroke(stroke))
                            drawLine(colors.outline, Offset(size.width / 2, inset), Offset(size.width / 2, size.height - inset), stroke)
                        }
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { selected = emptySet(); filterOpen = true }, modifier = Modifier.size(48.dp).testTag("tunnels_devices_filter")) {
                        Box(
                            Modifier.size(38.dp)
                                .then(if (scopedFilter) Modifier else Modifier.background(colors.card, RoundedCornerShape(TunnelsControlRadius)).border(1.dp, colors.outline, RoundedCornerShape(TunnelsControlRadius)))
                                .testTag("tunnels_devices_filter_surface"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(ru.adsrv.frpjump.ui.DeviceGlyph, contentDescription = stringResource(R.string.tunnels_device_filter, if (cloudScope != null) 1 else scope.size / 2), tint = if (scopedFilter) colors.onAccentContainer else colors.ink)
                            if (scopedFilter) Text("${if (cloudScope != null) 1 else scope.size / 2}", modifier = Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 3.dp), fontSize = 10.sp, color = colors.onAccentContainer)
                        }
                    }
                    if (scopedFilter) IconButton(onClick = { scope = arrayListOf(); selected = emptySet() }, modifier = Modifier.size(48.dp).testTag("tunnels_devices_reset").semantics { contentDescription = context.getString(R.string.tunnels_filter_reset) }) { Text("×", color = colors.muted) }
                }
            },
            modifier = Modifier.statusBarsPadding().then(Modifier.mainTabHeaderFrame()),
        )
        if (selected.isNotEmpty()) Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp).testTag("tunnels_selection"), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { selected = emptySet() }) { Text("×", modifier = Modifier.semantics { contentDescription = context.getString(R.string.close) }) }
            Text(stringResource(R.string.tunnels_selected_count, selected.size), modifier = Modifier.weight(1f))
            IconButton(onClick = { selected = (view.favorites.map { it.row } + view.groups.flatMap { it.rows }).map { it.key }.toSet() + wbVisible.map { it.selectionKey() } }, modifier = Modifier.testTag("tunnels_select_all")) {
                Icon(ru.adsrv.frpjump.ui.SelectAllGlyph, contentDescription = stringResource(R.string.tunnels_select_all))
            }
            if (onAskSelected != null) IconButton(enabled = actionRows.none { it.key in selected && !it.saved }, onClick = {
                val frp = actionRows.filter { it.key in selected }
                val wb = wbVisible.filter { it.selectionKey() in selected }
                if (frp.size + wb.size == selected.size && frp.all { it.saved } && onAskSelected(frp, wb)) selected = emptySet()
            }, modifier = Modifier.testTag("tunnels_ask_selected")) {
                Icon(AssistantGlyph, contentDescription = stringResource(R.string.terminal_ask_assistant), tint = colors.ink)
            }
            IconButton(onClick = { onDisconnectSelected(selectedActive); selected = emptySet() }, enabled = selectedActive.isNotEmpty(), modifier = Modifier.testTag("tunnels_stop_selected")) {
                Icon(ru.adsrv.frpjump.ui.PowerGlyph, contentDescription = stringResource(R.string.tunnels_stop_selected, selectedActive.size), tint = colors.error)
            }
        }
        PullToRefreshBox(
            isRefreshing = if (cloudScope == null) state.refreshing else cloudRefreshing(cloudScope),
            onRefresh = { if (cloudScope == null) onPull() else { cloudJob?.cancel(); cloudJob = cloudCoroutine.launch { onCloudPull(cloudScope) } } },
            modifier = Modifier.fillMaxSize().pointerInput(searching) {
                if (searching) awaitEachGesture { awaitFirstDown(requireUnconsumed = false); closeSearch() }
            },
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (cloudScope != null && cloudContent != null) {
                    inAll?.let { found -> item(key = "in-all") { TunnelsInAll(found) { setOnlyOn(false) } } }
                    item(key = "wb/${cloudScope.profile}/${cloudScope.organization}/${cloudScope.serial}") { cloudContent(cloudScope, query, selected.isNotEmpty(), if (view.filtered) wbVisible.map { it.selectionKey() }.toSet() else null, renderWb) }
                } else {
                item(key = "status") {
                    Column(Modifier.padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.wbSavedUnavailable) Text(stringResource(R.string.wb_saved_unavailable), color = colors.error)
                        state.tunnelStates.filterKeys { profile -> scope.isEmpty() || scope.chunked(2).any { it.firstOrNull() == profile } }.forEach { (profile, tunnels) ->
                            tunnels.mismatch?.let { Text("${state.profileNames[profile].orEmpty()}: " + stringResource(R.string.mismatch_banner, it.userText()), color = colors.error) }
                            tunnels.syncError?.let { Text("${state.profileNames[profile].orEmpty()}: " + it.userText(), color = colors.error) }
                        }
                        // Where "Disconnect all" was tapped: why tunnels may come back, until they are back.
                        if (state.disconnectAllFailed && !disconnecting && restoring != null) {
                            Text(stringResource(R.string.disconnect_all_failed), fontSize = 14.sp, color = colors.error)
                        }
                        restoring?.let { count ->
                            val waiting = when (state.restoreWaiting) {
                                Waiting.UNLOCK -> stringResource(R.string.restore_waiting_unlock)
                                Waiting.NETWORK -> stringResource(R.string.restore_waiting_network)
                                null -> null
                            }
                            val line = pluralStringResource(R.plurals.tunnels_restoring, count, count)
                            Text(waiting?.let { "$line $it" } ?: line, fontSize = 14.sp, color = colors.muted)
                        }
                    }
                }
                if (state.loaded && !state.wbSavedUnavailable && all.isEmpty() && state.wbSaved.isEmpty() && scope.isEmpty()) {
                    item(key = "empty") { Text(stringResource(R.string.connections_empty), fontSize = 14.sp, color = colors.muted, modifier = Modifier.padding(4.dp)) }
                }
                // A search that finds nothing says so, rather than leave an empty screen.
                if ((all.isNotEmpty() || wbScoped.isNotEmpty()) && view.isEmpty && wbVisible.isEmpty() && inAll == null) {
                    item(key = "no-match") {
                        Text(
                            stringResource(R.string.connections_no_match, query.trim()),
                            color = colors.muted,
                            modifier = Modifier
                                .padding(4.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
                // Nothing on among the shown, but the tunnels that are off match: one line that turns the filter off.
                inAll?.let { found -> item(key = "in-all") { TunnelsInAll(found) { setOnlyOn(false) } } }
                tunnelRows(view, state, sessions, grants, ui, actions, onForgetAssistant, openRow,
                    scope = scope, query = query, selected = selected,
                    onSelect = { selected = selected + it },
                    onToggle = { selected = if (it in selected) selected - it else selected + it },
                    wbFavorites = wbVisible.filter { it.item.favorite }, renderWb = renderWb,
                    onAdd = onAdd.takeIf { selected.isEmpty() })
                if (savedCloudContent != null) {
                    val groupedWb = if (scope.isEmpty()) wbVisible.filterNot { it.item.favorite } else wbVisible
                    groupedWb.groupBy { it.profile to it.scopeKey() }.forEach { (group, rows) ->
                        item(key = "wb-heading/${group.first}/${group.second}") {
                            val row = rows.first()
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) { WbSavedGroupHeader(row, state.profileNames, state.colors) }
                                if (selected.isEmpty()) GroupAdd(stringResource(R.string.tunnels_add_for, row.item.deviceTitle, profileLabel(row.profile, state.profileNames)),
                                    row.profile !in state.wbSavedUnavailableProfiles, "wb_saved_add/${row.profile}/${row.scopeKey()}") { onCloudAdd(row) }
                            }
                        }
                        items(rows.filterNot { it.item.favorite }, key = { it.selectionKey() }) { renderWb(it, null) }
                    }
                }
                }
            }
        }
    }
    if (filterOpen) DeviceFilterSheet(state.devices, state.profileNames, scope, wbDevices = state.wbSaved.distinctBy { it.profile to it.scopeKey() },
        onWbToggle = { row ->
            selected = emptySet()
            val pair = listOf(row.profile, row.scopeKey())
            val checked = cloudScope == null && scope.chunked(2).any { it == pair }
            scope = ArrayList(if (cloudScope != null) pair else if (checked) scope.chunked(2).filterNot { it == pair }.flatten() else scope + pair)
        },
        onToggle = { device ->
            selected = emptySet()
            val checked = scope.isNotEmpty() && inDeviceScope(scope, device)
            scope = ArrayList(if (cloudScope != null) listOf(device.profile, device.name) else if (checked) scope.chunked(2).filterNot { it == listOf(device.profile, device.name) }.flatten() else scope + listOf(device.profile, device.name))
        }, onClear = { scope = arrayListOf(); selected = emptySet() }, onDismiss = { filterOpen = false })

}

@Composable
private fun TunnelsInAll(found: Int, onShowAll: () -> Unit) {
    Text(stringResource(R.string.connections_in_all, found), color = AppTheme.colors.accent, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onShowAll)
            .padding(horizontal = 4.dp, vertical = 12.dp).testTag(TUNNELS_IN_ALL_TAG))
}

/** Device filter uses the same profile/device identity as the list and routing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceFilterSheet(devices: List<DeviceGroup>, profileNames: Map<String, String>, scope: List<String>, onToggle: (DeviceGroup) -> Unit, onClear: () -> Unit, onDismiss: () -> Unit,
    wbDevices: List<WbSavedRow> = emptyList(), onWbToggle: (WbSavedRow) -> Unit = {}) {
    var query by rememberSaveable { mutableStateOf("") }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = AppTheme.colors
    val wanted = query.trim()
    val matches = devices.filter { device ->
        ru.adsrv.frpjump.devices.searchMatches(device.name, wanted) ||
            ru.adsrv.frpjump.devices.searchMatches(device.device?.label, wanted) ||
            ru.adsrv.frpjump.devices.searchMatches(profileNames[device.profile], wanted)
    }.sortedWith(compareBy<DeviceGroup> { profileNames[it.profile].orEmpty() }.thenBy { it.profile }.thenBy { it.name.lowercase(java.util.Locale.ROOT) })
    val wbMatches = wbDevices.filter { row -> listOf(row.item.deviceTitle, row.item.serial, profileNames[row.profile].orEmpty()).any { ru.adsrv.frpjump.devices.searchMatches(it, wanted) } }
    val multiProfile = (devices.map { it.profile } + wbDevices.map { it.profile }).distinct().size > 1
    AppModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = colors.card) {
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(horizontal = 16.dp)) {
            SheetHeader(sheet, onDismiss = onDismiss) {
                Text(if (scope.isEmpty()) stringResource(R.string.tunnels_picker_all) else stringResource(R.string.tunnels_selected_count, if (wbScope(scope) != null) 1 else scope.size / 2), fontWeight = FontWeight.SemiBold)
            }
            OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.devices_search)) }, modifier = Modifier.fillMaxWidth().testTag("tunnels_filter_search"), singleLine = true)
            LazyColumn(Modifier.weight(1f, fill = false).testTag("tunnels_filter_list")) {
                matches.groupBy { it.profile }.forEach { (profile, entries) ->
                    if (multiProfile) item(key = "profile/$profile") {
                        Text(profileLabel(profile, profileNames), color = colors.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, bottom = 4.dp).semantics { heading() })
                    }
                    items(entries, key = { it.key }) { device ->
                        val checked = scope.isNotEmpty() && inDeviceScope(scope, device)
                        val description = listOfNotNull(device.name, device.device?.label?.takeIf { it.isNotBlank() }, profileLabel(profile, profileNames).takeIf { multiProfile }).joinToString(" · ")
                        Row(Modifier.fillMaxWidth().testTag("tunnels_filter_device_${device.key}").heightIn(min = 52.dp).toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle(device) }).clearAndSetSemantics {
                            contentDescription = description
                            role = Role.Checkbox
                            toggleableState = ToggleableState(checked)
                            onClick { onToggle(device); true }
                        }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                Text(device.name)
                                device.device?.label?.takeIf { it.isNotBlank() }?.let { Text(it, color = colors.muted, fontSize = 12.sp) }
                            }
                            Checkbox(checked, onCheckedChange = null)
                        }
                    }
                }
                wbMatches.forEach { row ->
                    item(key = "wb-filter/${row.profile}/${row.scopeKey()}") {
                        val checked = if (wbScope(scope) != null) wbScope(scope)?.let { it.profile == row.profile && it.organization == row.item.organization && it.name == row.item.controller && it.serial == row.item.serial } == true else scope.isNotEmpty() && inSavedScope(scope, row)
                        val description = listOf(row.item.deviceTitle, row.item.serial, profileLabel(row.profile, profileNames)).joinToString(" · ")
                        Row(Modifier.fillMaxWidth().testTag("tunnels_filter_wb_${row.profile}/${row.scopeKey()}").heightIn(min = 52.dp).toggleable(value = checked, role = Role.Checkbox, onValueChange = { onWbToggle(row) }).clearAndSetSemantics {
                            contentDescription = description; role = Role.Checkbox; toggleableState = ToggleableState(checked); onClick { onWbToggle(row); true }
                        }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) { Text(row.item.deviceTitle); Text(row.item.serial, color = colors.muted, fontSize = 12.sp) }
                            Checkbox(checked, onCheckedChange = null)
                        }
                    }
                }
                if (matches.isEmpty() && wbMatches.isEmpty()) item { Text(stringResource(R.string.devices_no_match, query.trim()), color = colors.muted, modifier = Modifier.padding(12.dp)) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (scope.isNotEmpty()) TextButton(onClick = onClear, modifier = Modifier.testTag("tunnels_filter_clear")) { Text(stringResource(R.string.tunnels_picker_clear)) }
                Button(onClick = onDismiss, modifier = Modifier.testTag("tunnels_filter_done")) { Text(stringResource(R.string.tunnels_picker_done)) }
            }
        }
    }
}

/** Profile names can collide, so retain their distinct identities in the UI. */
internal fun profileLabel(id: String, names: Map<String, String>): String {
    val name = names[id].orEmpty().ifBlank { id }
    return if (names.count { it.value == name } > 1) "$name · $id" else name
}

/** One accessible checked target replaces the card's actions while selecting. */
@Composable
internal fun SelectableTunnelRow(label: String, selecting: Boolean, checked: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    Box(if (selecting) Modifier.clearAndSetSemantics {
        contentDescription = label
        role = Role.Checkbox
        toggleableState = ToggleableState(checked)
        onClick { onToggle(); true }
    } else Modifier) {
        content()
        if (selecting) Surface(modifier = Modifier.matchParentSize().clickable(onClick = onToggle), color = AppTheme.colors.ground.copy(alpha = 0.30f)) {
            Box(contentAlignment = Alignment.TopEnd) { Checkbox(checked = checked, onCheckedChange = null) }
        }
    }
}

/**
 * The filter "only tunnels that are on" as last chosen (on the first time), and a setter that keeps the choice in the settings, in the app's
 * scope so that leaving the tab does not cancel the write; a write that fails says so.
 */
@Composable
private fun rememberOnlyOnFilter(): Pair<Boolean, (Boolean) -> Unit> {
    val app = LocalContext.current.applicationContext as FrpJumpApp
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    return settings.connectionsOnlyOn to { value: Boolean ->
        app.appScope.launch {
            val failure = withContext(Dispatchers.IO) { runCatching { app.settings.update { it.copy(connectionsOnlyOn = value) } }.exceptionOrNull() }
            if (failure != null) app.notices.show(Texts.get(R.string.settings_save_failed, failure.userMessage()), NoticeKind.WARN, long = true)
        }
        Unit
    }
}

const val TUNNELS_IN_ALL_TAG = "tunnels_in_all"

/**
 * A device over its connections: its tile as on Devices, smaller (the
 * icon, its state as a dot in the Devices list's colours; no dot and the
 * generic glyph while its profile's list is not read), then its whole name
 * and, muted under it, its label, both wrapped and never cut; [profileColor]
 * as a bar before it when the tab shows more than one profile.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupHeader(group: DeviceGroup, profileColor: String?, first: Boolean, profileName: String? = null) =
    SharedGroupHeader(group.name, group.device, profileColor, first, profileName)

@Composable
internal fun SharedGroupHeader(name: String, device: ru.adsrv.frpjump.devices.DeviceRow?, profileColor: String?, first: Boolean, profileName: String? = null,
    icon: ru.adsrv.frpjump.devices.DeviceIcon? = device?.icon, showDeviceLabel: Boolean = true) {
    val colors = AppTheme.colors
    val (dot, spoken) = when {
        device == null -> null to null
        !device.online -> colors.offline to stringResource(R.string.device_offline)
        // Online as of the last answer only.
        device.stale -> colors.online.copy(alpha = 0.4f) to wasOnline(device)
        else -> colors.online to stringResource(R.string.device_online)
    }
    val description = listOfNotNull(name, profileName, device?.label?.takeIf { showDeviceLabel }, spoken, icon?.let { stringResource(it.caption) }).joinToString(", ")
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = if (first) 4.dp else 16.dp)
            .clearAndSetSemantics {
                heading()
                contentDescription = description
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        profileColor?.let {
            Box(
                Modifier
                    .width(4.dp)
                    .height(18.dp)
                    .background(colors.profile(it), RoundedCornerShape(2.dp)),
            )
        }
        DeviceTile(icon, dot, size = 28.dp, ring = colors.ground)
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(0.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
            profileName?.let { Text("· $it", fontSize = 13.sp, color = colors.muted) }
            device?.label?.takeIf { showDeviceLabel && it.isNotBlank() }?.let { Text("· $it", fontSize = 13.sp, color = colors.muted) }
        }
    }
}

@Composable
private fun WbSavedGroupHeader(row: WbSavedRow, profileNames: Map<String, String>, colors: Map<String, String>) {
    SharedGroupHeader(row.item.deviceTitle, null, colors[row.profile]?.takeIf { profileNames.size > 1 }, false,
        profileName = profileLabel(row.profile, profileNames).takeIf { profileNames.size > 1 },
        icon = ru.adsrv.frpjump.devices.DeviceIcon.WIRENBOARD)
}

/**
 * The rows of the Tunnels list: the favourites, a group of their own on top (each card with its device, in a fixed order), then the devices with
 * their other connections. Each card is swipeable ([TunnelCard]).
 */
internal fun LazyListScope.tunnelRows(
    view: TunnelsView,
    state: ConnectionsUiState,
    sessions: List<SessionOn>,
    grants: Map<GrantTarget, AssistantMark>,
    ui: ConnectionUi,
    actions: RowActions,
    onForgetAssistant: (ConnectionRow) -> Unit,
    openRow: OpenRow,
    scope: List<String> = emptyList(),
    query: String = "",
    selected: Set<String> = emptySet(),
    onSelect: ((String) -> Unit)? = null,
    onToggle: (String) -> Unit = {},
    onAdd: ((DeviceGroup) -> Unit)? = null,
    wbFavorites: List<WbSavedRow> = emptyList(),
    renderWb: @Composable (WbSavedRow, String?) -> Unit = { _, _ -> },
) {
    val scoped = state.groups.filter { inDeviceScope(scope, it) }
    val groups = if (scope.isNotEmpty()) {
        val missingFavorites = view.favorites.map { it.group.copy(rows = emptyList()) }.distinctBy { it.profile to it.name }
        val selectedDevices = if (query.isBlank()) state.devices.filter { inDeviceScope(scope, it) } else emptyList()
        view.groups + (missingFavorites + selectedDevices).distinctBy { it.profile to it.name }
            .filter { device -> view.groups.none { it.profile == device.profile && it.name == device.name } }
    } else view.groups
    val profiles = state.profileNames.keys.toList()
    data class Favorite(val device: String, val profile: String, val frp: ru.adsrv.frpjump.connections.FavoriteRow? = null, val wb: WbSavedRow? = null)
    val favoriteRows = (view.favorites.map { Favorite(it.group.name, it.group.profile, frp = it) } +
        wbFavorites.map { Favorite(it.item.deviceTitle, it.profile, wb = it) }).sortedWith(
        compareBy<Favorite> { it.device.lowercase(java.util.Locale.ROOT) }.thenBy { profiles.indexOf(it.profile).let { index -> if (index < 0) Int.MAX_VALUE else index } })
    if (favoriteRows.isNotEmpty()) {
        item(key = "favorites") { SectionHeading(stringResource(R.string.connections_favorites), stringResource(R.string.connections_favorites_spoken), first = true) }
        items(favoriteRows, key = { it.frp?.row?.key ?: it.wb!!.selectionKey() }) { favorite ->
            val wb = favorite.wb
            if (wb != null) {
                val label = wb.item.deviceTitle + if (state.profileNames.size > 1) " · " + profileLabel(wb.profile, state.profileNames) else ""
                renderWb(wb, label)
            } else {
                val frp = checkNotNull(favorite.frp)
                val row = frp.row
                val context = LocalContext.current
                val selectionLabel = listOf(connectionLabel(context, row.connection), frp.group.name, profileLabel(frp.group.profile, state.profileNames)).joinToString(" · ")
                SelectableTunnelRow(selectionLabel, selected.isNotEmpty(), row.key in selected, onToggle = { onToggle(row.key) }) {
                    TunnelCard(row, frp.group.offline, frp.group.name + if (state.profileNames.size > 1) " · " + profileLabel(frp.group.profile, state.profileNames) else "", state, sessions, grants, ui, actions, onForgetAssistant, openRow,
                        onSelect = onSelect?.let { select -> { select(row.key) } })
                }
            }
        }
    }
    groups.forEachIndexed { index, group ->
        item(key = "device/${group.key}") {
            val addLabel = stringResource(R.string.tunnels_add_for, group.name, profileLabel(group.profile, state.profileNames))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { GroupHeader(group, state.colors[group.profile]?.takeIf { state.manyProfiles }, first = index == 0 && favoriteRows.isEmpty(), profileName = if (state.profileNames.size > 1) profileLabel(group.profile, state.profileNames) else null) }
                if (onAdd != null && scoped.any { it.profile == group.profile && it.name == group.name && it.rows.isNotEmpty() }) GroupAdd(addLabel, true, "tunnels_add_${group.key}") { onAdd(group) }
            }
        }
        if (onAdd != null && group.rows.isEmpty() && scoped.none { it.profile == group.profile && it.name == group.name && it.rows.isNotEmpty() }) item(key = "empty/${group.key}") {
            val addLabel = stringResource(R.string.tunnels_add_for, group.name, profileLabel(group.profile, state.profileNames))
            TunnelEmpty(addLabel, onAdd = { onAdd(group) })
        }
        items(group.rows, key = { it.key }) { row ->
            val context = LocalContext.current
            val selectionLabel = listOf(connectionLabel(context, row.connection), group.name, profileLabel(group.profile, state.profileNames)).joinToString(" · ")
            SelectableTunnelRow(selectionLabel, selected.isNotEmpty(), row.key in selected, onToggle = { onToggle(row.key) }) {
                TunnelCard(row, group.offline, null, state, sessions, grants, ui, actions, onForgetAssistant, openRow,
                    onSelect = onSelect?.let { select -> { select(row.key) } })
            }
        }
    }
}

@Composable
internal fun GroupAdd(description: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag(tag).semantics { contentDescription = description }) { Text("+") }
}

@Composable
internal fun TunnelEmpty(addLabel: String, enabled: Boolean = true, onAdd: () -> Unit) {
    Column(Modifier.padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.tunnels_device_empty), color = AppTheme.colors.muted, fontSize = 14.sp)
        OutlinedButton(onClick = onAdd, enabled = enabled, modifier = Modifier.testTag("tunnels_empty_add").semantics { contentDescription = addLabel },
            shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, AppTheme.colors.outline),
            colors = ButtonDefaults.outlinedButtonColors(containerColor = AppTheme.colors.card, contentColor = AppTheme.colors.accent)) {
            Text(stringResource(R.string.tunnels_add_button))
        }
    }
}

/** The heading of the favourites group: the same place and weight as a device's name. */
@Composable
internal fun SectionHeading(text: String, spoken: String, first: Boolean) {
    val muted = AppTheme.colors.muted
    Text(
        // The star keeps the muted colour it has on the cards; the words stay in ink.
        androidx.compose.ui.text.buildAnnotatedString {
            val star = text.indexOf('\u2605')
            if (star < 0) append(text) else {
                append(text.substring(0, star))
                withStyle(androidx.compose.ui.text.SpanStyle(color = muted)) { append('\u2605') }
                append(text.substring(star + 1))
            }
        },
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        color = AppTheme.colors.ink,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = if (first) 4.dp else 16.dp)
            .clearAndSetSemantics {
                heading()
                contentDescription = spoken
            },
    )
}

/** How far a card slides aside for a button. */
private val REVEAL_WIDTH = 92.dp

/**
 * One connection's card with its swipes ([SwipeReveal]): to the left it reveals "Ask the assistant" (absent while the assistant is off), to the right
 * the favourites star. Nothing runs by the swipe: the revealed button's tap does, then the card slides back. [deviceName] is set where the card has
 * no device header over it (the favourites).
 */
@Composable
private fun TunnelCard(
    row: ConnectionRow,
    offline: Boolean,
    deviceName: String?,
    state: ConnectionsUiState,
    sessions: List<SessionOn>,
    grants: Map<GrantTarget, AssistantMark>,
    ui: ConnectionUi,
    actions: RowActions,
    onForgetAssistant: (ConnectionRow) -> Unit,
    openRow: OpenRow,
    onSelect: (() -> Unit)? = null,
) {
    val ask = actions.ask?.takeIf { row.saved }
    TunnelSwipe(row.key, row.connection.favorite, row.saved, openRow,
        onFavorite = { actions.favorite(row) }, onAsk = ask?.let { { it(row) } },
        modifier = Modifier.testTag("tunnel_card_${row.connection.id}")) { revealed ->
        ConnectionCard(
            row = row,
            sshMethod = state.sshMethods[row.key],
            sessions = row.sessionsIn(sessions),
            menuOpen = ui.menu == row.key,
            onMenu = { ui.menu = if (it) row.key else null },
            actions = actions,
            offline = offline,
            deviceName = deviceName,
            assistant = if (row.saved) grants[GrantTarget(row.profile, row.connection.id)] else null,
            onForgetAssistant = { onForgetAssistant(row) },
            revealed = revealed,
            onCloseReveal = openRow::close,
            onSelect = onSelect,
        )
    }
}

/** Shared reveal owner and actions for saved FRP and WB cards. */
@Composable
internal fun TunnelSwipe(key: String, favorite: Boolean, saved: Boolean, openRow: OpenRow,
    onFavorite: () -> Unit, onAsk: (() -> Unit)?, modifier: Modifier = Modifier, content: @Composable (Boolean) -> Unit) {
    val colors = AppTheme.colors
    val revealed = openRow.name == key
    SwipeReveal(open = revealed, enabled = saved && onAsk != null, onOpenChange = { openRow.reported(key, it) },
        actionWidth = revealWidth(), modifier = Modifier.touchesRow(openRow, key).then(modifier),
        action = {
            RevealButton(stringResource(R.string.terminal_ask_assistant),
                glyph = { Icon(AssistantGlyph, contentDescription = null, tint = colors.onAccentContainer, modifier = Modifier.size(22.dp)) },
                modifier = Modifier.testTag("swipe_ask_assistant")) { openRow.close(); onAsk?.invoke() }
        }, startAction = {
            RevealButton(stringResource(if (favorite) R.string.favorite_remove else R.string.favorite_add),
                glyph = { Text(if (favorite) "☆" else "★", fontSize = 24.sp, color = colors.onAccentContainer) },
                modifier = Modifier.testTag("swipe_favorite")) { openRow.close(); onFavorite() }
        }, startActionWidth = revealWidth(), startEnabled = saved) { content(revealed) }
}

/** The button behind a card swiped aside; its description names the action (the glyph is drawn, not read). */
@Composable
internal fun RevealButton(label: String, glyph: @Composable () -> Unit, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = AppTheme.colors.accentContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .width(revealWidth() - 6.dp)
            .fillMaxHeight()
            .semantics { contentDescription = label },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
            glyph()
            Text(label, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                color = AppTheme.colors.onAccentContainer, modifier = Modifier.padding(top = 4.dp).clearAndSetSemantics { })
        }
    }
}

/** The swipe button's width: [REVEAL_WIDTH] at the normal font, wider with a larger one so its label wraps between words only. */
@Composable
internal fun revealWidth(): androidx.compose.ui.unit.Dp = REVEAL_WIDTH * LocalDensity.current.fontScale.coerceIn(1f, 1.8f)
