package ru.adsrv.frpjump.wbcloud

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.adsrv.frpjump.devices.DeviceList
import ru.adsrv.frpjump.devices.DeviceRow
import ru.adsrv.frpjump.devices.DeviceSource
import ru.adsrv.frpjump.devices.DisplayChange
import ru.adsrv.frpjump.errors.DomainError
import java.io.IOException
import java.time.Instant

data class WbCatalogView(
    val organizations: List<WbOrganization>? = null,
    val selected: WbOrganization? = null,
    val controllers: List<DeviceRow>? = null,
    val nextPage: Int? = null,
    val loading: Boolean = false,
    val reauthentication: Boolean = false,
    val error: DomainError? = null,
    val refreshVersion: Long = 0,
    val counts: Map<String, Int> = emptyMap(),
)

/** One cloud catalog, shared by Devices and profile information. */
class WbCatalog(private val session: WbSession, private val api: WbCloudApi) : DeviceSource {
    private val _state = MutableStateFlow(DeviceList())
    override val state: StateFlow<DeviceList> = _state
    private val _view = MutableStateFlow(WbCatalogView())
    val view: StateFlow<WbCatalogView> = _view
    private val lock = Mutex()
    private val selectionVersion = AtomicLong()
    private val loaded = linkedMapOf<String, List<DeviceRow>>()
    private val terminalDeniedOrganizations = MutableStateFlow<Set<String>>(emptySet())
    private val marks = mutableSetOf<Any>()
    override val wanted: Boolean get() = synchronized(marks) { marks.isNotEmpty() }
    override fun want(screen: Any, on: Boolean) { synchronized(marks) { if (on) marks.add(screen) else marks.remove(screen) } }
    override suspend fun restore() = Unit
    override suspend fun checkFeatures() = true
    override suspend fun setDisplay(name: String, change: DisplayChange) { error("Cloud controllers are read-only") }
    override suspend fun forget() = prepareForget(false)
    suspend fun prepareForget(keepIdentity: Boolean) { lock.withLock {
        session.prepareForget(keepIdentity)
        loaded.clear(); _state.value = DeviceList(); _view.value = WbCatalogView(reauthentication = keepIdentity)
    } }

    fun identity() = session.identity()

    internal suspend fun confirmTerminalController(target: WbTerminalTarget, admit: () -> Boolean = { true }): Boolean =
        confirmController(target.organization, target.controller, target.serial, admit)

    internal suspend fun confirmController(organization: String, controller: String, serial: String, admit: () -> Boolean = { true }): Boolean = lock.withLock {
        if (!admit() || !terminalOrganizationAllowed(organization, view.value, terminalDeniedOrganizations.value)) return@withLock false
        try {
            var page = 1
            do {
                val result = session.request {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (!admit() || !terminalOrganizationAllowed(organization, view.value, terminalDeniedOrganizations.value))
                        return@request null
                    api.controllers(it, organization, page, serial)
                } ?: return@withLock false
                val exact = result.results.firstOrNull { it.id == controller && it.serialNumber == serial }
                if (exact != null) return@withLock exact.isAgentOk
                page++
            } while (result.next != null)
            false
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            fail(failure, organization)
            false
        }
    }

    internal fun hasTerminalAccess(target: WbTerminalTarget): Boolean =
        terminalOrganizationAllowed(target.organization, view.value, terminalDeniedOrganizations.value)

    internal fun terminalAccess(target: WbTerminalTarget): Flow<Boolean> =
        combine(view, terminalDeniedOrganizations) { snapshot, denied ->
            terminalOrganizationAllowed(target.organization, snapshot, denied)
        }.distinctUntilChanged()

    private fun terminalOrganizationAllowed(id: String, snapshot: WbCatalogView, denied: Set<String>): Boolean =
        !snapshot.reauthentication && id !in denied && snapshot.organizations.orEmpty().any { it.id == id }

    /** Revalidate a saved target without changing the organization selected on Devices. */
    internal suspend fun confirmSaved(item: WbSavedTunnel, owner: () -> Boolean): Boolean = confirmSavedChecked(item, owner, false)

    private suspend fun confirmSavedChecked(item: WbSavedTunnel, owner: () -> Boolean, throwOnFailure: Boolean): Boolean {
        return try {
        if (!item.valid() || !owner()) return false
        if (view.value.organizations == null && !lock.withLock { if (view.value.organizations != null) true else loadOrganizations(owner) }) {
            if (throwOnFailure && owner() && view.value.error != null) throw IOException("WB organization lookup failed")
            return false
        }
        if (!terminalOrganizationAllowed(item.organization, view.value, emptySet())) return false
        val confirmed = session.request { access ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!owner()) return@request false
            val controller = api.controller(access, item.serial)
            if (controller.id != item.controller || controller.serialNumber != item.serial ||
                controller.organization.id != item.organization || (!controller.isAgentOk && item.kind != WbSavedKind.GRAFANA)) return@request false
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!owner()) return@request false
            if (item.kind == WbSavedKind.WEB_SERVICE && api.services(access, item.serial).none { it.id == item.serviceId && it.port == item.port }) return@request false
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            owner()
        }
        if (confirmed && item.kind != WbSavedKind.GRAFANA) terminalDeniedOrganizations.update { it - item.organization }
        confirmed
    } catch (e: WbReauthenticationRequired) { lock.withLock { fail(e) }; if (throwOnFailure) throw e else false }
      catch (e: CancellationException) { throw e }
      catch (e: Exception) { if (throwOnFailure) throw e else false }
    }

    /** Readiness is an optional organization capability and may be checked while offline. */
    internal suspend fun grafanaReadyForTarget(target: WbSavedTunnel, owner: () -> Boolean): Boolean {
        val exact = target.copy(kind = WbSavedKind.GRAFANA, serviceId = null, port = null)
        if (!confirmSavedChecked(exact, owner, throwOnFailure = true)) return false
        return try {
            session.request { access ->
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                check(owner())
                api.grafanaReady(access, target.organization)
            }
        } catch (e: WbReauthenticationRequired) { lock.withLock { fail(e) }; throw e }
    }

    /** Called after exact identity confirmation; a fresh handoff is minted for each explicit Open/retry. */
    internal suspend fun openGrafana(profile: String, target: WbSavedTunnel, owner: () -> Boolean): WbWebTarget = try {
        session.request { access ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            check(owner() && api.grafanaReady(access, target.organization))
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            check(owner())
            val nonce = api.grafanaNonce(access, target.organization)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            check(owner() && nonce.isNotBlank() && nonce.length <= 4096)
            val url = okhttp3.HttpUrl.Builder().scheme("https").host("metrics.wirenboard.cloud")
                .addPathSegment("grafana-auth").addPathSegment("")
                .addQueryParameter("nonce", nonce).addQueryParameter("controller_sn", target.serial).build().toString()
            WbWebTarget(profile, target.serial, target.deviceTitle, url, WbWebKind.GRAFANA, target)
        }
    } catch (e: WbReauthenticationRequired) { lock.withLock { fail(e) }; throw e }

    /** Service management for an exact saved/scoped controller without changing catalog selection. */
    internal suspend fun servicesForTarget(target: WbSavedTunnel, owner: () -> Boolean): List<WbService> {
        val controller = target.copy(kind = WbSavedKind.SSH, serviceId = null, port = null)
        check(confirmSaved(controller, owner))
        return try {
            session.request { access ->
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                check(owner())
                api.services(access, target.serial)
            }
        } catch (e: WbReauthenticationRequired) { lock.withLock { fail(e) }; throw e }
          catch (e: WbHttpException) { if (e.status == 403) lock.withLock { fail(e, target.organization) }; throw e }
    }

    internal suspend fun addServiceForTarget(target: WbSavedTunnel, port: Int, name: String, owner: () -> Boolean): WbService {
        require(validWbServicePort(port) && name.length <= 64)
        val controller = target.copy(kind = WbSavedKind.SSH, serviceId = null, port = null)
        check(confirmSaved(controller, owner))
        return try {
            session.request { access ->
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                check(owner())
                api.addService(access, target.serial, port, name)
            }
        } catch (e: WbReauthenticationRequired) { lock.withLock { fail(e) }; throw e }
          catch (e: WbHttpException) { if (e.status == 403) lock.withLock { fail(e, target.organization) }; throw e }
    }

    internal suspend fun webUrl(serial: String, kind: WbWebKind = WbWebKind.HOME_UI, admit: () -> Boolean = { true }): String? = try {
        session.request {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            check(admit())
            api.webUrl(it, serial, kind)
        }
    } catch (e: WbReauthenticationRequired) {
        lock.withLock { fail(e) }
        throw e
    }

    suspend fun signIn(email: String, password: String, code: String?) {
        session.signIn(email, password, code)
        refresh(true)
    }

    fun leaveOrganization() {
        selectionVersion.incrementAndGet()
        _view.update { it.copy(selected = null, controllers = null, nextPage = null, loading = false, error = null) }
    }
    suspend fun select(organization: WbOrganization?) = lock.withLock {
        val version = selectionVersion.incrementAndGet()
        _view.update { if (selectionVersion.get() == version) it.copy(selected = organization, controllers = null, nextPage = null, error = null, loading = organization != null) else it }
        if (organization != null && selectionVersion.get() == version) loadPage(organization, 1)
    }
    suspend fun more() = lock.withLock {
        val view = _view.value
        val organization = view.selected ?: return@withLock
        val page = view.nextPage ?: return@withLock
        loadPage(organization, page)
    }
    override suspend fun refresh(wait: Boolean): Boolean = lock.withLock {
        val selected = _view.value.selected
        if (selected == null) loadOrganizations() else loadPage(selected, 1)
    }
    /** Load only organization headers for the shared catalog. */
    suspend fun refreshOrganizations(): Boolean = lock.withLock { loadOrganizations() }

    /** Reload the selected organization through the page containing the requested controller. */
    suspend fun refreshController(organization: String, name: String, serial: String, stillCurrent: () -> Boolean) = lock.withLock {
        val selected = _view.value.selected?.takeIf { it.id == organization } ?: return@withLock
        if (!stillCurrent()) return@withLock
        loadPage(selected, 1)
        while (stillCurrent()) {
            val current = _view.value
            if (current.selected?.id != organization || current.reauthentication || current.error != null ||
                current.controllers.orEmpty().any { it.name == name && it.serialNumber == serial }) return@withLock
            val page = current.nextPage ?: return@withLock
            loadPage(selected, page)
            if (_view.value.nextPage == page) return@withLock
        }
    }

    override suspend fun pull(): Boolean = refresh(true)

    /** An explicit full-profile request loads every organization without changing the selected screen. */
    override suspend fun pullAll(): Boolean = lock.withLock {
        var requestedOrganization: String? = null
        try {
            val organizations = session.request(api::organizations)
            applyOrganizations(organizations)
            val rows = mutableListOf<DeviceRow>()
            val complete = linkedMapOf<String, List<DeviceRow>>()
            val counts = mutableMapOf<String, Int>()
            for (organization in organizations) {
                requestedOrganization = organization.id
                var page = 1
                val group = mutableListOf<DeviceRow>()
                do {
                    val response = session.request { api.controllers(it, organization.id, page) }
                    if (page == 1) {
                        counts[organization.id] = response.count
                    }
                    group += response.results.map(::row)
                    page++
                } while (response.next != null)
                complete[organization.id] = group
                rows += group
            }
            loaded.clear(); loaded.putAll(complete)
            terminalDeniedOrganizations.value = emptySet()
            _state.value = DeviceList(devices = rows.distinctBy { it.name }, updatedAt = Instant.now())
            _view.update { it.copy(organizations = organizations, counts = counts, reauthentication = false) }
            true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            fail(e, requestedOrganization)
            false
        }
    }

    private suspend fun loadOrganizations(admit: () -> Boolean = { true }): Boolean {
        if (!admit()) return false
        _view.update { it.copy(loading = true, error = null) }
        return try {
            val organizations = session.request { access ->
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (!admit()) throw CancellationException("Target no longer available")
                api.organizations(access)
            }
            applyOrganizations(organizations)
            _view.update { it.copy(loading = false, reauthentication = false) }
            true
        } catch (e: Exception) { if (e is CancellationException) throw e; fail(e); false } finally {
            _view.update { it.copy(loading = false) }
        }
    }

    private suspend fun loadPage(organization: WbOrganization, page: Int): Boolean {
        val version = selectionVersion.get()
        _view.update { if (selectionVersion.get() == version) it.copy(loading = true, error = null) else it }
        return try {
            val result = session.request { api.controllers(it, organization.id, page) }
            if (selectionVersion.get() != version) return false
            val rows = result.results.map(::row)
            val controllers = if (page == 1) rows else (_view.value.controllers.orEmpty() + rows).distinctBy { it.name }
            loaded[organization.id] = controllers
            terminalDeniedOrganizations.update { it - organization.id }
            _state.value = DeviceList(devices = loaded.values.flatten().distinctBy { it.name }, updatedAt = Instant.now(), partial = true)
            _view.update { view ->
                if (selectionVersion.get() != version || view.selected?.id != organization.id) view
                else view.copy(controllers = controllers, nextPage = if (result.next != null) page + 1 else null,
                    loading = false, reauthentication = false, refreshVersion = view.refreshVersion + if (page == 1) 1 else 0,
                    counts = view.counts + (organization.id to result.count))
            }
            true
        } catch (e: Exception) { if (e is CancellationException) throw e; if (selectionVersion.get() == version) fail(e, organization.id); false } finally {
            if (selectionVersion.get() == version) _view.update { if (selectionVersion.get() == version) it.copy(loading = false) else it }
        }
    }

    private fun applyOrganizations(organizations: List<WbOrganization>) {
        val ids = organizations.mapTo(HashSet()) { it.id }
        val removed = loaded.keys.removeAll { it !in ids }
        if (removed && _state.value.devices != null) {
            _state.value = _state.value.copy(devices = loaded.values.flatten().distinctBy { it.name }, partial = true)
        }
        _view.update { view ->
            val counts = view.counts.filterKeys { it in ids }
            if (view.selected != null && view.selected.id !in ids) {
                view.copy(organizations = organizations, selected = null, controllers = null, nextPage = null, counts = counts)
            } else view.copy(organizations = organizations, counts = counts)
        }
    }

    private fun fail(e: Exception, organizationId: String? = null) {
        val error = when (e) {
            is WbReauthenticationRequired -> null
            is WbHttpException -> DomainError.ServerError("WB Cloud: HTTP ${e.status}")
            is IOException -> DomainError.Unreachable("wirenboard.cloud", null)
            else -> DomainError.UnexpectedAnswer
        }
        val denied = e is WbReauthenticationRequired
        val forbidden = e is WbHttpException && e.status == 403
        val deniedOrganizations = forbidden && organizationId == null
        if (denied || deniedOrganizations) loaded.clear()
        else if (forbidden && organizationId != null) {
            loaded.remove(organizationId)
            terminalDeniedOrganizations.update { it + organizationId }
        }
        if (forbidden && !deniedOrganizations && organizationId != null && _state.value.devices != null) {
            _state.value = _state.value.copy(devices = loaded.values.flatten().distinctBy { it.name }, partial = true)
        }
        _view.update { current ->
            if (denied) WbCatalogView(reauthentication = true)
            else {
                val authorized = when {
                    deniedOrganizations -> current.copy(organizations = null, selected = null, controllers = null, nextPage = null, counts = emptyMap())
                    forbidden && current.selected?.id == organizationId -> current.copy(selected = null, controllers = null, nextPage = null)
                    else -> current
                }
                authorized.copy(loading = false, error = error, controllers = authorized.controllers?.map { it.copy(stale = true) })
            }
        }
        _state.value = _state.value.copy(devices = if (denied || deniedOrganizations) null else _state.value.devices,
            error = error ?: DomainError.ServerError("WB Cloud sign-in required"), stale = !denied && !deniedOrganizations && _state.value.devices != null, unreachable = e is IOException)
    }
    private fun row(controller: WbController) = DeviceRow(name = controller.id, label = controller.description, serialNumber = controller.serialNumber, icon = ru.adsrv.frpjump.devices.DeviceIcon.WIRENBOARD, online = controller.isAgentOk, lastSeen = null, disabled = false)
}
