package ru.adsrv.frpjump.ui.devices

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import ru.adsrv.frpjump.ui.mainTabHeaderFrame
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.ui.draw.rotate
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.devices.DeviceRow
import ru.adsrv.frpjump.devices.visibleDevices
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ui.userText
import ru.adsrv.frpjump.ui.SearchBar
import ru.adsrv.frpjump.ui.profiles.ProfileItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SharedDevicesScreen(vm: DevicesViewModel, profiles: List<ProfileItem>, onProfiles: () -> Unit,
    onOpen: (String, String) -> Unit, onSettings: () -> Unit, onAsk: ((ru.adsrv.frpjump.assistant.chat.ChatAttachment) -> Unit)?,
    onCloudOpen: (String, String, DeviceRow) -> Unit) {
    val parts by vm.catalogProfiles.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(notice) { if (notice != null) vm.takeNotice()?.let { snackbar.showSnackbar(it, withDismissAction = true) } }
    SharedDevicesContent(parts, vm, profiles, onProfiles, onOpen, onSettings, onAsk, onCloudOpen, snackbar)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SharedDevicesContent(parts: List<CatalogProfile>, actions: CatalogActions, profiles: List<ProfileItem>, onProfiles: () -> Unit,
    onOpen: (String, String) -> Unit, onSettings: () -> Unit, onAsk: ((ru.adsrv.frpjump.assistant.chat.ChatAttachment) -> Unit)?,
    onCloudOpen: (String, String, DeviceRow) -> Unit, snackbar: SnackbarHostState = remember { SnackbarHostState() }) {
    val lifecycle = LocalLifecycleOwner.current
    val coroutine = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var focusOnOpen by remember { mutableStateOf(false) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val closeSearch = { searching = false; focusOnOpen = false; focusManager.clearFocus() }
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    var groups by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var refreshing by remember { mutableStateOf(false) }
    var online by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var initialized by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(profiles) {
        if (!initialized && profiles.isNotEmpty()) {
            profiles.firstOrNull { it.current && !it.cloud }?.let { expanded = arrayListOf("frp/${it.id}") }
            initialized = true
        }
    }
    var editing by remember { mutableStateOf<Triple<String, DeviceRow, Boolean>?>(null) }
    var signIn by remember { mutableStateOf<String?>(null) }
    val openRow = remember { OpenRow() }
    val paging = remember { mutableStateMapOf<String, kotlinx.coroutines.Job>() }
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { paging.values.forEach { it.cancel() }; paging.clear() }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer); paging.values.forEach { it.cancel() }; paging.clear() }
    }
    fun requestPage(key: String, profile: String, organization: ru.adsrv.frpjump.wbcloud.WbOrganization,
        cloud: ru.adsrv.frpjump.wbcloud.WbCatalog, retry: Boolean = false) {
        val view = cloud.view.value
        if (paging[key]?.isActive == true || actions.liveCatalog(profile) !== cloud || view.loading) return
        if (retry) {
            if (view.error == null || (view.selected != null && view.selected.id != organization.id)) return
        } else if (view.selected?.id != organization.id || view.error != null || view.nextPage == null) return
        val next = coroutine.launch { if (retry && view.nextPage == null) cloud.select(organization) else cloud.more() }
        paging[key] = next
        next.invokeOnCompletion { coroutine.launch { if (paging[key] === next) paging.remove(key) } }
    }
    LaunchedEffect(groups) {
        if (groups.isNotEmpty()) paging.keys.filterNot { it in groups }.toList().forEach { paging.remove(it)?.cancel() }
    }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            actions.shown(true)
            try { awaitCancellation() } finally { actions.shown(false) }
        }
    }
    parts.forEach { part ->
        val cloud = part.cloud
        if (cloud != null) {
            LaunchedEffect(part.id, cloud, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { actions.startCatalog(part.id, cloud); awaitCancellation() } }
            val target = part.cloudView?.organizations.orEmpty().firstOrNull { val key = "wb/${part.id}/${it.id}"; key in expanded && (groups.isEmpty() || key in groups) }
            val selected = part.cloudView?.selected
            val page = part.cloudView?.nextPage
            val key = selected?.let { "wb/${part.id}/${it.id}" }
            val job = key?.let { paging[it] }
            LaunchedEffect(cloud, selected?.id, page, part.cloudView?.error, part.cloudView?.loading, job, query, online, groups, lifecycle) {
                if (selected != null && key in expanded && (groups.isEmpty() || key in groups) && page != null && (query.isNotBlank() || online)) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        requestPage(key!!, part.id, selected, cloud)
                        awaitCancellation()
                    }
                }
            }
            LaunchedEffect(part.id, cloud, target?.id, lifecycle) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    if (target != null && actions.liveCatalog(part.id) === cloud && cloud.view.value.selected?.id != target.id) cloud.select(target)
                    awaitCancellation()
                }
            }
        }
    }
    val signingCatalog = signIn?.let(actions::liveCatalog)
    if (signingCatalog != null) {
        ru.adsrv.frpjump.ui.enroll.WbSignIn(onBack = { signIn = null }, onDone = { signIn = null }, reauthenticate = signingCatalog)
        return
    }
    val openCloud = parts.firstNotNullOfOrNull { part ->
        part.cloudView?.organizations.orEmpty().firstOrNull { val key = "wb/${part.id}/${it.id}"; key in expanded && (groups.isEmpty() || key in groups) }?.let { Triple(part, it, "wb/${part.id}/${it.id}") }
    }
    BackHandler(openCloud != null && !searching && openRow.name == null) {
        openCloud?.let { (part, _, key) ->
            expanded = ArrayList(expanded - key)
            paging.remove(key)?.cancel()
            part.cloud?.takeIf { actions.liveCatalog(part.id) === it }?.leaveOrganization()
        }
    }
    BackHandler(searching) { closeSearch() }
    ru.adsrv.frpjump.ui.CloseSearchOnImeDismiss(searching, closeSearch)
    BackHandler(openRow.name != null) { openRow.close() }
    val count = parts.sumOf { part ->
        if (part.cloud == null) {
            if (groups.isEmpty() || "frp/${part.id}" in groups) part.devices?.devices.orEmpty().count { it.online } else 0
        } else {
            val selected = part.cloudView?.selected?.id
            if (selected != null && (groups.isEmpty() || "wb/${part.id}/$selected" in groups)) part.cloudView.controllers.orEmpty().count { it.online } else 0
        }
    }
    Scaffold(modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        snackbarHost = { SnackbarHost(snackbar) }, topBar = {
            if (searching) SearchBar(query, { query = it }, closeSearch, focusOnOpen, { focusOnOpen = false }, stringResource(R.string.devices_search), stringResource(R.string.devices_search_hint), retainQuery = true)
            else SharedDevicesHeader(query, count, online, { online = it }, { searching = true; focusOnOpen = true }, { filterOpen = true }, groups.size, onSettings)
        }) { padding ->
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { coroutine.launch { refreshing = true; try { actions.pullCatalog() } finally { refreshing = false } } }, modifier = Modifier.fillMaxSize().padding(padding)) {
        LazyColumn(Modifier.fillMaxSize().testTag("devices_catalog").closesOpenRow(openRow).pointerInput(searching) {
            if (searching) awaitEachGesture { awaitFirstDown(requireUnconsumed = false); closeSearch() }
        }, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { ru.adsrv.frpjump.ui.NotificationsOffLine() }
            item { RemovedElsewhereLine(ru.adsrv.frpjump.ui.profiles.removedElsewhere(profiles), onProfiles) }
            profiles.forEach { profile ->
                val part = parts.firstOrNull { it.id == profile.id }
                val cloud = part?.cloud
                if (!profile.cloud) {
                    val key = "frp/${profile.id}"
                    if (groups.isNotEmpty() && key !in groups) return@forEach
                    val open = key in expanded || query.isNotBlank()
                    val devices = part?.devices?.devices
                    val shown = devices?.let { visibleDevices(it, if (profile.name.contains(query, ignoreCase = true)) "" else query, online, part.favorites) }.orEmpty()
                    item(key = key) { CatalogHeading(profile.name, "FRP", profile.color, shown.size.toString(), open) { expanded = ArrayList(if (open) expanded - key else expanded + key) } }
                    if (open) {
                        val list = part?.devices
                        if (list?.stale == true && list.error != null && list.updatedAt != null) item {
                            OfflineBanner(list.updatedAt, list.unreachable, list.error, onRetry = { actions.pullProfile(profile.id) })
                        }
                        if (part?.devices == null) item { Text(stringResource(R.string.profile_not_enrolled), color = AppTheme.colors.muted) }
                        else if (devices == null && part.devices.error == null) item { CircularProgressIndicator(Modifier.padding(12.dp).testTag("devices_loading")) }
                        if (part?.devices?.error != null && !part.devices.stale) item { Text(part.devices.error.userText(), color = AppTheme.colors.error) }
                        if (devices != null && shown.isEmpty()) item {
                            CatalogEmpty(query, online && visibleDevices(devices, query, false, part?.favorites.orEmpty()).isNotEmpty(), { online = false })
                        }
                        items(shown, key = { "$key/${it.name}" }) { device ->
                            CatalogDevice(device, device.name in part!!.favorites, part.devices?.display == true, openRow, rowKey = "$key/${device.name}",
                                onOpen = { if (actions.ownsDevice(profile.id, device.name)) onOpen(profile.id, device.name) }, onFavorite = { actions.toggleFavorite(profile.id, device.name) { error -> if (error != null) coroutine.launch { snackbar.showSnackbar(error) } } },
                                onEdit = { editing = Triple(profile.id, device, it) }, onAsk = onAsk?.let { ask -> { if (actions.ownsDevice(profile.id, device.name)) {
                                    val name = ru.adsrv.frpjump.ui.connections.profileLabel(profile.id, profiles.associate { it.id to it.name })
                                    ask(ru.adsrv.frpjump.assistant.chat.ChatAttachment("device", "${device.name}${device.label?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()} · $name".take(256), profileId = profile.id, device = device.name))
                                } } })
                        }
                    }
                } else if (cloud == null) {
                    item(key = "missing/${profile.id}") { Text(profile.name, color = AppTheme.colors.muted, modifier = Modifier.padding(12.dp)) }
                } else {
                    val view = part.cloudView ?: ru.adsrv.frpjump.wbcloud.WbCatalogView()
                    if (view.organizations == null && view.loading) item(key = "loading/${profile.id}") { CircularProgressIndicator(Modifier.padding(12.dp)) }
                    view.organizations.orEmpty().forEach orgLoop@ { org ->
                        val key = "wb/${profile.id}/${org.id}"
                        if (groups.isNotEmpty() && key !in groups) return@orgLoop
                        val open = key in expanded
                        val selected = view.selected?.id == org.id
                        val duplicate = parts.count { other -> other.cloudView?.organizations.orEmpty().any { it.name == org.name } } > 1
                        val source = if (duplicate) "WB Cloud · ${profile.name}" else "WB Cloud"
                        item(key = key) { CatalogHeading(org.name, source, profile.color, view.counts[org.id]?.toString().orEmpty(), open) {
                            paging.keys.filter { it.startsWith("wb/${profile.id}/") }.toList().forEach { paging.remove(it)?.cancel() }
                            expanded = ArrayList(expanded.filterNot { it.startsWith("wb/${profile.id}/") } + if (open) emptyList() else listOf(key))
                            if (open && actions.liveCatalog(profile.id) === cloud) cloud.leaveOrganization()
                        } }
                        if (open && !selected) item {
                            if (view.error != null) {
                                Text(view.error.userText(), color = AppTheme.colors.error)
                                TextButton(onClick = { requestPage(key, profile.id, org, cloud, retry = true) }) { Text(stringResource(R.string.wb_retry)) }
                            } else CircularProgressIndicator(Modifier.padding(12.dp))
                        }
                        if (open && selected) {
                            val rows = visibleDevices(view.controllers.orEmpty(), if (org.name.contains(query, ignoreCase = true)) "" else query, online, part.favorites)
                            items(rows, key = { "$key/${it.name}/${it.serialNumber}" }) { device ->
                                fun currentDevice() = currentCloudDevice(actions, profile.id, org.id, cloud, device)
                                CatalogDevice(device, device.name in part.favorites, false, openRow, rowKey = "$key/${device.name}",
                                    onOpen = { currentDevice()?.let { onCloudOpen(profile.id, org.id, it) } },
                                    onFavorite = { currentDevice()?.let { actions.toggleFavorite(profile.id, it.name) { error -> if (error != null) coroutine.launch { snackbar.showSnackbar(error) } } } },
                                    onEdit = {}, onAsk = onAsk?.let { ask -> { currentDevice()?.let { selected ->
                                        val organization = cloud.view.value.selected?.name.orEmpty()
                                        val name = selected.label?.takeIf { it.isNotBlank() } ?: selected.serialNumber.orEmpty()
                                        val profileName = ru.adsrv.frpjump.ui.connections.profileLabel(profile.id, profiles.associate { it.id to it.name })
                                        val label = listOf(name, selected.serialNumber.orEmpty(), organization, profileName).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                                        ask(ru.adsrv.frpjump.assistant.chat.ChatAttachment("wb_device", label.take(256),
                                            profileId = profile.id, device = name, organizationId = org.id, controllerId = selected.name,
                                            serial = selected.serialNumber.orEmpty(), organization = organization))
                                    } } })
                            }
                            if (view.error != null) item {
                                Text(view.error.userText(), color = AppTheme.colors.error)
                                TextButton(onClick = { requestPage(key, profile.id, org, cloud, retry = true) }) { Text(stringResource(R.string.wb_retry)) }
                            }
                            if (view.nextPage == null && !view.loading && view.error == null && rows.isEmpty()) item {
                                CatalogEmpty(query, online && visibleDevices(view.controllers.orEmpty(), query, false, part.favorites).isNotEmpty(), { online = false })
                            }
                            if (view.nextPage != null && view.error == null) item(key = "$key/more") {
                                val job = paging[key]
                                LaunchedEffect(cloud, org.id, view.nextPage, view.loading, job) { requestPage(key, profile.id, org, cloud) }
                                CircularProgressIndicator(Modifier.padding(12.dp))
                            } else if (view.loading) item { CircularProgressIndicator(Modifier.padding(12.dp)) }
                        }
                    }
                    if (view.error != null && view.selected == null && !view.reauthentication) item {
                        TextButton(onClick = { coroutine.launch { if (actions.liveCatalog(profile.id) === cloud) cloud.refresh() } }) { Text(stringResource(R.string.wb_retry)) }
                    }
                    if (view.reauthentication) item { TextButton(onClick = { signIn = profile.id }) { Text(stringResource(R.string.wb_reauthenticate)) } }
                }
            }
        }
        }
    }
    if (filterOpen) {
        val sheet = rememberModalBottomSheetState()
        ru.adsrv.frpjump.ui.AppModalBottomSheet(onDismissRequest = { filterOpen = false }, sheetState = sheet, containerColor = AppTheme.colors.card) {
            ru.adsrv.frpjump.ui.SheetHeader(sheet, onDismiss = { filterOpen = false }) { Text(stringResource(R.string.devices_group_filter), color = AppTheme.colors.ink) }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                profiles.forEach { profile ->
                    val part = parts.firstOrNull { it.id == profile.id }
                    val choices = if (!profile.cloud) listOf("frp/${profile.id}" to profile.name)
                        else part?.cloudView?.organizations.orEmpty().map { org ->
                            val duplicate = parts.count { other -> other.cloudView?.organizations.orEmpty().any { it.name == org.name } } > 1
                            "wb/${profile.id}/${org.id}" to if (duplicate) "${org.name} · ${profile.name}" else org.name
                        }
                    items(choices, key = { it.first }) { (key, name) ->
                        Row(Modifier.fillMaxWidth().testTag("devices_group_choice_$key").toggleable(value = key in groups, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = { checked -> groups = ArrayList(if (checked) groups + key else groups - key) }).heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(name, color = AppTheme.colors.ink, modifier = Modifier.weight(1f)); Checkbox(checked = key in groups, onCheckedChange = null)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { groups = arrayListOf() }) { Text(stringResource(R.string.tunnels_filter_reset)) }
                TextButton(onClick = { filterOpen = false }, modifier = Modifier.testTag("devices_group_done")) { Text(stringResource(R.string.tunnels_picker_done)) }
            }
        }
    }
    editing?.let { (profile, device, label) ->
        DeviceDisplaySheet(device = device, focusLabel = label, onSave = { change, done -> actions.saveDisplay(profile, device.name, change, done) }, onDismiss = { editing = null })
    }
}

@Composable
internal fun SharedDevicesHeader(query: String, onlineCount: Int, online: Boolean, onOnline: (Boolean) -> Unit,
    onSearch: () -> Unit, onGroups: () -> Unit, groupCount: Int, onSettings: () -> Unit) {
    val colors = AppTheme.colors
    val groupsLabel = stringResource(R.string.devices_group_filter)
    val onlineLabel = stringResource(R.string.devices_online_filter, onlineCount)
    val searchLabel = stringResource(R.string.devices_search)
    Row(Modifier.statusBarsPadding().mainTabHeaderFrame(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = onSearch).testTag("devices_search_open").semantics { contentDescription = if (query.isBlank()) searchLabel else "$searchLabel: $query" }, contentAlignment = Alignment.CenterStart) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp).heightIn(min = 38.dp).testTag("devices_search_surface").background(colors.card, RoundedCornerShape(10.dp)).border(1.dp, colors.outline, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(ru.adsrv.frpjump.ui.SearchGlyph, null, tint = colors.ink)
                Text(query.ifBlank { stringResource(R.string.devices_search) }, color = colors.ink, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
            }
        }
        Box(Modifier.size(48.dp).testTag("devices_group_filter").clickable(onClick = onGroups).semantics { contentDescription = groupsLabel }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(38.dp).background(if (groupCount > 0) colors.accentContainer else colors.card, RoundedCornerShape(10.dp)).border(1.dp, colors.outline, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                if (groupCount > 0) Text("$groupCount", color = colors.onAccentContainer) else Icon(ru.adsrv.frpjump.ui.DeviceGlyph, null, tint = colors.ink)
            }
        }
        Box(Modifier.heightIn(min = 48.dp).testTag("devices_online_filter").toggleable(value = online, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onOnline).semantics { contentDescription = onlineLabel }, contentAlignment = Alignment.Center) {
            Row(Modifier.padding(horizontal = 5.dp).heightIn(min = 38.dp).background(if (online) colors.accentContainer else colors.card, RoundedCornerShape(10.dp)).border(1.dp, colors.outline, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("●", color = colors.online, fontSize = 12.sp); Text(" $onlineCount", color = if (online) colors.onAccentContainer else colors.ink, fontSize = 14.sp)
            }
        }
        ru.adsrv.frpjump.ui.SettingsGear(framed = true, onClick = onSettings)
    }
}

@Composable
private fun CatalogHeading(name: String, source: String, profileColor: String, count: String, open: Boolean, toggle: () -> Unit) {
    val stateLabel = stringResource(if (open) R.string.chat_work_expanded else R.string.chat_work_collapsed)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = toggle).semantics { heading(); stateDescription = stateLabel }.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(24.dp).background(AppTheme.colors.profile(profileColor), RoundedCornerShape(2.dp)))
        Row(Modifier.weight(1f).padding(start = 8.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = AppTheme.colors.ink, fontSize = 16.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text(source, color = AppTheme.colors.muted, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
        }
        Text(count, color = AppTheme.colors.muted)
        Icon(Icons.Filled.KeyboardArrowDown, null, tint = AppTheme.colors.muted, modifier = Modifier.size(20.dp).rotate(if (open) 180f else 0f))
    }
}

/** A controller action only targets the same runtime, selected organization and device incarnation. */
internal fun currentCloudDevice(actions: CatalogActions, profile: String, organization: String,
    cloud: ru.adsrv.frpjump.wbcloud.WbCatalog, device: DeviceRow): DeviceRow? {
    val serial = device.serialNumber ?: return null
    if (actions.liveCatalog(profile) !== cloud) return null
    val latest = cloud.view.value
    if (latest.reauthentication || latest.selected?.id != organization) return null
    return latest.controllers.orEmpty().firstOrNull { it.name == device.name && it.serialNumber == serial }
}

@Composable
internal fun CatalogDevice(device: DeviceRow, favorite: Boolean, display: Boolean, openRow: OpenRow, rowKey: String = device.name, onOpen: (() -> Unit)?,
    onFavorite: () -> Unit, onEdit: (Boolean) -> Unit, onAsk: (() -> Unit)?) {
    val open = openRow.name == rowKey
    val favoriteLabel = stringResource(if (favorite) R.string.favorite_remove else R.string.favorite_add)
    SwipeReveal(open = open, enabled = onAsk != null, onOpenChange = { openRow.reported(rowKey, it) },
        actionWidth = ru.adsrv.frpjump.ui.connections.revealWidth(), action = {
            if (onAsk != null) ru.adsrv.frpjump.ui.connections.RevealButton(stringResource(R.string.terminal_ask_assistant), glyph = {
                Icon(ru.adsrv.frpjump.ui.AssistantGlyph, null, tint = AppTheme.colors.onAccentContainer, modifier = Modifier.size(22.dp))
            }, modifier = Modifier.testTag("device_ask_action")) { openRow.close(); onAsk() }
        }, startAction = {
            Surface(onClick = { openRow.close(); onFavorite() }, color = AppTheme.colors.accentContainer, shape = RoundedCornerShape(16.dp), modifier = Modifier.width(70.dp).fillMaxHeight().testTag("device_favorite_action").semantics { contentDescription = favoriteLabel }) {
                Box(contentAlignment = Alignment.Center) { Text(if (favorite) "★" else "☆", color = AppTheme.colors.onAccentContainer, fontSize = 24.sp) }
            }
        }, modifier = Modifier.touchesRow(openRow, rowKey)) {
        DeviceItem(device, favorite, onClick = onOpen?.let { action -> { if (open) openRow.close() else action() } }, onFavorite = onFavorite, onEdit = if (display) onEdit else null, onAsk = onAsk)
    }
}

@Composable
private fun CatalogEmpty(query: String, canShowAll: Boolean, showAll: () -> Unit) {
    Column {
        Text(stringResource(if (canShowAll) R.string.devices_no_online else if (query.isNotBlank()) R.string.devices_no_match else R.string.devices_empty, *if (query.isNotBlank() && !canShowAll) arrayOf(query.trim()) else emptyArray()), color = AppTheme.colors.muted)
        if (canShowAll) OutlinedButton(onClick = showAll, modifier = Modifier.testTag("devices_show_all"), shape = RoundedCornerShape(12.dp), border = androidx.compose.foundation.BorderStroke(1.dp, AppTheme.colors.outline), colors = ButtonDefaults.outlinedButtonColors(containerColor = AppTheme.colors.card, contentColor = AppTheme.colors.accent)) { Text(stringResource(R.string.devices_show_all)) }
    }
}
