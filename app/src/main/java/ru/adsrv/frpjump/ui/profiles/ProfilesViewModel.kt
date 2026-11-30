package ru.adsrv.frpjump.ui.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.adsrv.frpjump.FrpJumpApp
import ru.adsrv.frpjump.profiles.ProfilesState
import ru.adsrv.frpjump.profiles.Profiles
import ru.adsrv.frpjump.profiles.SavedProfileActivationException
import ru.adsrv.frpjump.ui.userMessage
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.locale.Texts
import ru.adsrv.frpjump.profiles.defaultProfileName

/** A "Forget profile" in progress or failed, for the row it was started from. */
data class ForgetState(val id: String, val error: String? = null) {
    val busy: Boolean get() = error == null
}

/** The profiles for the switcher, the profile list and the profile group of Settings. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfilesViewModel(private val app: FrpJumpApp, private val profiles: Profiles = app.profiles) : ViewModel() {
    private val servers = MutableStateFlow<Map<String, KnownServer>>(emptyMap())

    private val removed = profiles.state.map { it.runtimes }.distinctUntilChanged().flatMapLatest { runtimes ->
        if (runtimes.isEmpty()) {
            flowOf(emptySet())
        } else {
            combine(runtimes.values.map { r -> r.session.removed.map { if (it) r.id else null } }) { ids ->
                ids.filterNotNull().toSet()
            }
        }
    }

    private val cloudExpired = profiles.state.map { it.runtimes }.distinctUntilChanged().flatMapLatest { runtimes ->
        val clouds = runtimes.values.mapNotNull { runtime -> runtime.cloud?.let { runtime.id to it } }
        if (clouds.isEmpty()) flowOf(emptySet()) else combine(clouds.map { (id, cloud) -> cloud.view.map { if (it.reauthentication) id else null } }) { values -> values.filterNotNull().toSet() }
    }
    val items: StateFlow<List<ProfileItem>> =
        combine(profiles.state, profiles.shownTunnelsByProfile, removed, servers, cloudExpired) { state, tunnels, gone, known, expired ->
            profileItems(state.index, tunnels, gone, currentServers(enrollmentsOf(state), known)).map { it.copy(reauthentication = it.id in expired) }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _forget = MutableStateFlow<ForgetState?>(null)
    val forget: StateFlow<ForgetState?> = _forget
    private val _completedForget = MutableStateFlow<String?>(null)
    val completedForget: StateFlow<String?> = _completedForget

    init {
        // Each profile's server and phone name: the Keystore, off the main thread. Read once
        // per enrollment of a profile, again only when it was read without one.
        viewModelScope.launch {
            profiles.state.collectLatest { state ->
                val enrollments = enrollmentsOf(state)
                val known = servers.value.filterKeys { it in enrollments }
                val load = serversToLoad(enrollments, known)
                val read = withContext(Dispatchers.IO) {
                    load.associateWith { id ->
                        val runtime = state.runtimes[id]
                        val server = if (runtime?.cloud != null) runCatching { runtime.cloud.identity() }.getOrNull()?.let { ProfileServer("WB Cloud", it.email) }
                        else runCatching { profiles.savedCredentials(id)?.load() }.getOrNull()?.let {
                            ProfileServer(defaultProfileName(it.controlUrl), it.deviceName)
                        }
                        KnownServer(enrollments.getValue(id), server)
                    }
                }
                servers.value = known + read
            }
        }
    }

    private fun enrollmentsOf(state: ProfilesState): Map<String, Int> =
        state.index.profiles.associate { it.id to (state.enrollments[it.id] ?: 0) }

    /** Shows [id]; [then] once it is the current profile. */
    fun switchTo(id: String, then: () -> Unit) {
        viewModelScope.launch {
            try {
                profiles.setCurrent(id)
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val name = profiles.state.value.index.find(id)?.name.orEmpty()
                val message = if (e is SavedProfileActivationException) {
                    Texts.get(R.string.connection_saved_inactive, name, (e.cause ?: e).javaClass.simpleName)
                } else e.userMessage()
                app.session.postNotice(message, forProfile = profiles.state.value.index.current)
            }
        }
    }

    /**
     * See [forgetProfile]; [onForgotten] after it is done. One at a time:
     * false (nothing started) while another one runs. A failure is kept for
     * the row it was started from, or with [failureAsNotice] posted for the
     * device list, which outlives the sheet it was started from.
     */
    fun forget(id: String, failureAsNotice: Boolean = false, onForgotten: () -> Unit): Boolean {
        if (_forget.value?.busy == true) return false
        _completedForget.value = null
        _forget.value = ForgetState(id)
        val work = app.appScope.async { forgetProfile(app, id) }
        viewModelScope.launch {
            val failure = work.await()
            if (failure == null) _completedForget.value = id
            if (failure != null && failureAsNotice) {
                app.session.postNotice(failure, forProfile = app.profiles.state.value.index.current)
                _forget.value = null
            } else {
                _forget.value = failure?.let { ForgetState(id, it) }
            }
            if (failure == null) onForgotten()
        }
        return true
    }
}
