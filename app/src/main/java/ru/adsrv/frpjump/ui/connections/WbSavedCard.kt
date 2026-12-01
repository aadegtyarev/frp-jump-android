package ru.adsrv.frpjump.ui.connections

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.ui.devices.OpenRow
import ru.adsrv.frpjump.wbcloud.*

data class WbCardUi(val openRow: OpenRow, val onSelect: (() -> Unit)?, val deviceName: String? = null, val active: Boolean = false)

/** No network work occurs until Open or Files is explicitly selected. */
@Composable
internal fun WbSavedCard(row: WbSavedRow, catalog: WbCatalog?, owner: () -> Boolean,
    onWeb: (WbWebTarget) -> Unit, onTerminal: (WbTerminalTarget) -> Unit, onFiles: (WbTerminalTarget) -> Unit,
    onChangeLogin: (WbTerminalTarget) -> Unit = {},
    localOwner: () -> Boolean = owner, liveTerminal: () -> Boolean = { false }, ui: WbCardUi,
    terminal: ru.adsrv.frpjump.ssh.WbTransport? = null,
    onFavorite: () -> Unit, onAsk: (() -> Unit)?, onRemove: suspend (WbSavedTunnel) -> Unit) {
    val fallback = remember { kotlinx.coroutines.flow.MutableStateFlow(WbCatalogView()) }
    val view by (catalog?.view ?: fallback).collectAsStateWithLifecycle()
    val coroutine = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var job by remember(row.profile, row.item.identityKey, catalog) { mutableStateOf<Job?>(null) }
    var busy by remember(row.profile, row.item.identityKey, catalog) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, row.profile, row.item.identityKey, catalog) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) job?.cancel() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); job?.cancel() }
    }
    val scope = WbDeviceScope(row.profile, row.item.organization, row.item.controller, row.item.serial)
    fun freshAllowed(snapshot: WbCatalogView): Boolean = wbFreshAvailable(scope, row.item.kind, snapshot)
    fun admitted(): Boolean = catalog != null && owner() && freshAllowed(catalog.view.value)
    val target = WbTerminalTarget(row.profile, row.item.organization, row.item.controller, row.item.serial, row.item.deviceTitle)
    fun liveAllowed(): Boolean = row.item.kind == WbSavedKind.SSH && catalog != null && owner() &&
        catalog.hasTerminalAccess(target) && liveTerminal()
    val failed = stringResource(R.string.wb_web_failed)
    val retry = stringResource(R.string.wb_retry)
    fun open(files: Boolean) {
        if (catalog == null || busy) return
        if (!files && liveAllowed()) { onTerminal(target); return }
        if (!admitted()) return
        job = coroutine.launch {
            try {
                do {
                    busy = true
                    val target = try { catalog.openTarget(row.profile, row.item, ::admitted) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                    busy = false
                    if (!admitted()) break
                    when (target) {
                        is WbOpenedTarget.Web -> { onWeb(target.target); break }
                        is WbOpenedTarget.Terminal -> { if (files) onFiles(target.target) else onTerminal(target.target); break }
                        null -> Unit
                    }
                } while (snackbar.showSnackbar(failed, retry, withDismissAction = true, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
            } finally { busy = false }
        }
    }
    Column {
        TunnelSwipe(row.selectionKey(), row.item.favorite, true, ui.openRow,
            onFavorite = onFavorite, onAsk = onAsk) { revealed ->
            WbTargetCard(row.item.kind, row.item.title, row.item.port, !busy && catalog != null && (freshAllowed(view) || liveAllowed()), "wb_saved_${row.item.key}", "wb_saved_open_${row.item.key}",
                onOpen = { open(false) }, onFiles = if (row.item.kind == WbSavedKind.SSH) ({ open(true) }) else null,
                filesEnabled = !busy && catalog != null && freshAllowed(view), favorite = row.item.favorite,
                deviceName = ui.deviceName, revealed = revealed, onCloseReveal = ui.openRow::close, onSelect = ui.onSelect,
                onFavorite = onFavorite, onAsk = onAsk, terminal = terminal, active = ui.active,
                onChangeLogin = if (row.item.kind == WbSavedKind.SSH && !busy && catalog != null && freshAllowed(view)) ({ if (admitted()) onChangeLogin(target) }) else null,
                onRemove = { coroutine.launch { try { if (localOwner()) onRemove(row.item) } catch (e: CancellationException) { throw e } catch (_: Exception) { snackbar.showSnackbar(failed) } } })
        }
        if (busy) { CircularProgressIndicator(); TextButton(onClick = { job?.cancel() }) { Text(stringResource(R.string.cancel)) } }
        SnackbarHost(snackbar)
    }
}

internal fun wbFreshAvailable(scope: WbDeviceScope, kind: WbSavedKind, snapshot: WbCatalogView): Boolean {
    if (snapshot.reauthentication) return false
    val known = wbScopedRow(scope, snapshot) ?: return true
    return kind == WbSavedKind.GRAFANA || known.online && !known.stale && !known.disabled
}
