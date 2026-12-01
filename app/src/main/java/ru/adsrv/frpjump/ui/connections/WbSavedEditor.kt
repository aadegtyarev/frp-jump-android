package ru.adsrv.frpjump.ui.connections

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ru.adsrv.frpjump.wbcloud.*

internal enum class WbGrafanaStatus { CHECKING, READY, UNAVAILABLE, FAILED }

/** One scoped/global editor; all reads and mutations remain with the captured cloud owner. */
@Composable
internal fun WbSavedEditor(target: WbSavedTunnel, catalog: WbCatalog, owner: () -> Boolean,
    onSave: suspend (WbSavedTunnel) -> Unit, onDismiss: () -> Unit,
    canSave: (WbSavedKind, Int?) -> Boolean = { _, _ -> true }) {
    val coroutine = rememberCoroutineScope()
    val catalogView by catalog.view.collectAsStateWithLifecycle()
    val available = !catalogView.reauthentication && owner()
    var services by remember(target, catalog) { mutableStateOf<List<WbService>?>(null) }
    var loading by remember(target, catalog) { mutableStateOf(false) }
    var error by remember(target, catalog) { mutableStateOf(false) }
    var saving by remember(target, catalog) { mutableStateOf(false) }
    var uncertain by remember(target, catalog) { mutableStateOf(false) }
    var grafanaStatus by remember(target, catalog) { mutableStateOf(WbGrafanaStatus.CHECKING) }
    var grafanaJob by remember(target, catalog) { mutableStateOf<Job?>(null) }
    var job by remember(target, catalog) { mutableStateOf<Job?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var started by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(lifecycle, target, catalog) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) started = true
            if (event == Lifecycle.Event.ON_STOP) { started = false; job?.cancel(); grafanaJob?.cancel(); grafanaStatus = WbGrafanaStatus.CHECKING; services = null }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); job?.cancel(); grafanaJob?.cancel() }
    }
    fun load() {
        if (!owner() || loading || saving) return
        job?.cancel()
        job = coroutine.launch {
            loading = true
            try {
                val result = catalog.servicesForTarget(target, owner)
                check(result.all { validWbServicePort(it.port) && it.displayName.length <= 64 } && result.distinctBy { it.port }.size == result.size)
                if (owner()) { services = result; error = false; uncertain = false }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { error = true }
            finally { loading = false }
        }
    }
    LaunchedEffect(started, loading, services, error, available) {
        if (!available) job?.cancel()
        else if (started && services == null && !loading && !error) load()
    }
    fun checkGrafana() {
        if (!started || !owner() || grafanaJob?.isActive == true) return
        grafanaStatus = WbGrafanaStatus.CHECKING
        grafanaJob = coroutine.launch {
            try {
                val ready = catalog.grafanaReadyForTarget(target, owner)
                if (owner()) grafanaStatus = if (ready) WbGrafanaStatus.READY else WbGrafanaStatus.UNAVAILABLE
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { grafanaStatus = WbGrafanaStatus.FAILED }
        }
    }
    LaunchedEffect(started, target, catalog, available) {
        if (!available) grafanaJob?.cancel() else if (started) checkGrafana()
    }
    fun allowed(choice: WbSaveChoice): Boolean = when (choice) {
        WbSaveChoice.Ssh -> canSave(WbSavedKind.SSH, null)
        WbSaveChoice.HomeUi -> canSave(WbSavedKind.HOME_UI, null)
        WbSaveChoice.Grafana -> grafanaStatus == WbGrafanaStatus.READY && canSave(WbSavedKind.GRAFANA, null)
        is WbSaveChoice.Existing -> canSave(WbSavedKind.WEB_SERVICE, choice.service.port)
        is WbSaveChoice.NewWeb -> canSave(WbSavedKind.WEB_SERVICE, choice.port)
    }
    fun save(choice: WbSaveChoice) {
        if (!owner() || saving || uncertain || (choice is WbSaveChoice.Existing || choice is WbSaveChoice.NewWeb) && services == null || !allowed(choice)) return
        job?.cancel()
        job = coroutine.launch {
            saving = true; uncertain = true
            try {
                val service = when (choice) {
                    is WbSaveChoice.NewWeb -> catalog.addServiceForTarget(target, choice.port, choice.name) { owner() && allowed(choice) }.also { check(it.port == choice.port) }
                    is WbSaveChoice.Existing -> choice.service.takeIf { it in services.orEmpty() } ?: error("Service changed")
                    else -> null
                }
                val kind = when (choice) {
                    WbSaveChoice.Ssh -> WbSavedKind.SSH
                    WbSaveChoice.HomeUi -> WbSavedKind.HOME_UI
                    WbSaveChoice.Grafana -> WbSavedKind.GRAFANA
                    else -> WbSavedKind.WEB_SERVICE
                }
                check(owner())
                onSave(target.copy(kind = kind, serviceId = service?.id, port = service?.port, title = service?.displayName?.take(64).orEmpty()))
                if (owner()) { uncertain = false; onDismiss() }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            finally { saving = false }
        }
    }
    WbServiceSheet(target.deviceTitle, services.orEmpty(), saving, uncertain, available && (loading || services == null && !error), available,
        onDismiss = { if (!saving) onDismiss() }, onSave = ::save, onRefresh = ::load, loadError = error, canSave = ::allowed, grafanaStatus = grafanaStatus, onGrafanaRetry = ::checkGrafana, servicesAvailable = services != null)
}
