package ru.adsrv.frpjump.ui.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import ru.adsrv.frpjump.devices.DisplayChange
import ru.adsrv.frpjump.devices.DisplayFailure
import ru.adsrv.frpjump.devices.displayFailure
import ru.adsrv.frpjump.ui.userMessage
import ru.adsrv.frpjump.FrpJumpApp
import ru.adsrv.frpjump.devices.DeviceSource
import ru.adsrv.frpjump.devices.DeviceList
import ru.adsrv.frpjump.session.Notice

data class CatalogProfile(
    val id: String,
    val devices: DeviceList?,
    val favorites: Set<String>,
    val cloud: ru.adsrv.frpjump.wbcloud.WbCatalog?,
    val cloudView: ru.adsrv.frpjump.wbcloud.WbCatalogView?,
)

internal interface CatalogActions {
    fun liveCatalog(id: String): ru.adsrv.frpjump.wbcloud.WbCatalog?
    suspend fun startCatalog(id: String, cloud: ru.adsrv.frpjump.wbcloud.WbCatalog)
    suspend fun pullCatalog()
    fun shown(visible: Boolean)
    fun ownsDevice(profile: String, device: String): Boolean
    fun pullProfile(profile: String)
    fun saveDisplay(profile: String, device: String, change: DisplayChange, done: (DisplayFailure?) -> Unit)
    fun toggleFavorite(profile: String, device: String, done: (String?) -> Unit)
}

/** Shared Devices catalog; runtime owners retain inventory and favorites. */
class DevicesViewModel(private val app: FrpJumpApp) : ViewModel(), CatalogActions {
    @OptIn(ExperimentalCoroutinesApi::class)
    val catalogProfiles: StateFlow<List<CatalogProfile>> = app.profiles.state.flatMapLatest { state ->
        val profiles = state.index.profiles.map { profile ->
            val runtime = state.runtimes[profile.id]
            if (runtime == null) flowOf(CatalogProfile(profile.id, null, emptySet(), null, null))
            else combine(runtime.devices.state, runtime.deviceFavorites.favorites,
                runtime.cloud?.view ?: flowOf(null)) { devices, favorites, cloudView ->
                CatalogProfile(profile.id, devices, favorites, runtime.cloud, cloudView)
            }
        }
        if (profiles.isEmpty()) flowOf(emptyList()) else combine(profiles) { it.toList() }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    override fun liveCatalog(id: String) = app.profiles.runtime(id)?.cloud

    override suspend fun startCatalog(id: String, cloud: ru.adsrv.frpjump.wbcloud.WbCatalog) {
        if (liveCatalog(id) === cloud && cloud.view.value.organizations == null) cloud.refreshOrganizations()
    }

    override fun ownsDevice(profile: String, device: String): Boolean =
        app.profiles.runtime(profile)?.devices?.state?.value?.devices?.any { it.name == device } == true

    override fun pullProfile(profile: String) {
        val source = app.profiles.runtime(profile)?.devices ?: return
        viewModelScope.launch { if (app.profiles.runtime(profile)?.devices === source) source.pull() }
    }

    override suspend fun pullCatalog() = kotlinx.coroutines.coroutineScope {
        app.profiles.state.value.runtimes.values.forEach { runtime ->
            launch { runtime.devices.pull() }
        }
    }

    /** The list is on screen. */
    private var shown = false

    /** A message left by the screen before (e.g. after "Forget profile"); shown once. */
    val notice: StateFlow<Notice?> = app.session.notice

    /** The pending notice if it is meant for this list, the current profile's; once. */
    fun takeNotice(): String? = app.profiles.state.value.index.current?.let(app.session::takeNotice)

    private var activeSources = emptySet<DeviceSource>()
    init {
        viewModelScope.launch {
            app.profiles.state.collect { state ->
                reconcileSources(if (shown) state.runtimes.values.filter { it.cloud == null }.map { it.devices }.toSet() else emptySet())
            }
        }
    }

    private fun reconcileSources(next: Set<DeviceSource>) {
        (activeSources - next).forEach { it.want(this, false) }
        (next - activeSources).forEach { devices ->
            devices.want(this, true)
            viewModelScope.launch { devices.refresh() }
        }
        activeSources = next
    }

    /** Poll FRP inventories while the shared list is visible; cloud controllers remain lazy. */
    override fun shown(visible: Boolean) {
        shown = visible
        reconcileSources(if (visible) app.profiles.state.value.runtimes.values.filter { it.cloud == null }.map { it.devices }.toSet() else emptySet())
    }

    /** Gone with its screen: the list is no longer wanted for it. */
    /** Saves display data through the selected profile's existing device directory. */
    override fun saveDisplay(profile: String, device: String, change: DisplayChange, done: (DisplayFailure?) -> Unit) {
        val runtime = app.profiles.runtime(profile) ?: return done(DisplayFailure.Other(ru.adsrv.frpjump.locale.Texts.get(ru.adsrv.frpjump.R.string.profile_gone)))
        viewModelScope.launch {
            val failure = try {
                withContext(Dispatchers.IO) { runtime.devices.setDisplay(device, change) }
                null
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                displayFailure(e, change) { it.userMessage() }
            }
            done(failure)
        }
    }

    override fun toggleFavorite(profile: String, device: String, done: (String?) -> Unit) {
        val runtime = app.profiles.runtime(profile) ?: return done(ru.adsrv.frpjump.locale.Texts.get(ru.adsrv.frpjump.R.string.profile_gone))
        viewModelScope.launch {
            val failure = try { withContext(Dispatchers.IO) { runtime.deviceFavorites.toggle(device) }; null }
            catch (e: Exception) { if (e is CancellationException) throw e; e.userMessage() }
            done(failure)
        }
    }

    override fun onCleared() {
        reconcileSources(emptySet())
    }

}
