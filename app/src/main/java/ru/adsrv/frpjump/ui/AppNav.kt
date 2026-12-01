package ru.adsrv.frpjump.ui

import android.net.Uri
import android.content.SharedPreferences
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import ru.adsrv.frpjump.tunnel.SessionKind
import ru.adsrv.frpjump.ssh.WbTransport
import ru.adsrv.frpjump.ssh.SshState
import ru.adsrv.frpjump.sessions.sessionHidden
import ru.adsrv.frpjump.notices.NoticeKind
import ru.adsrv.frpjump.FrpJumpApp
import ru.adsrv.frpjump.agent.TunnelReference
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.locale.Texts
import ru.adsrv.frpjump.connections.ConnectionRow
import ru.adsrv.frpjump.ports.localPortKey
import ru.adsrv.frpjump.ssh.KeyInstallTarget
import ru.adsrv.frpjump.ssh.KeyInstaller
import ru.adsrv.frpjump.ssh.SshAuth
import ru.adsrv.frpjump.ssh.SshAuthMethod
import ru.adsrv.frpjump.store.StoredEnrollment
import ru.adsrv.frpjump.ui.connections.ConnectionsScreen
import ru.adsrv.frpjump.ui.connections.ConnectionsViewModel
import ru.adsrv.frpjump.ui.connections.SessionsScreen
import ru.adsrv.frpjump.ui.connections.ReferencedTunnelScreen
import ru.adsrv.frpjump.ui.devices.DevicesScreen
import ru.adsrv.frpjump.ui.devices.DevicesViewModel
import ru.adsrv.frpjump.ui.enroll.EnrollScreen
import ru.adsrv.frpjump.ui.files.FilesScreen
import ru.adsrv.frpjump.ui.files.FilesViewModel
import ru.adsrv.frpjump.ui.mqtt.MqttScreen
import ru.adsrv.frpjump.ui.mqtt.MqttViewModel
import ru.adsrv.frpjump.files.FilesTarget
import ru.adsrv.frpjump.tunnel.TunnelRef
import ru.adsrv.frpjump.ui.enroll.EnrollViewModel
import ru.adsrv.frpjump.ui.profiles.ProfileEditScreen
import ru.adsrv.frpjump.ui.profiles.ProfileEditViewModel
import ru.adsrv.frpjump.ui.profiles.ProfilesScreen
import ru.adsrv.frpjump.ui.profiles.ProfilesSheet
import ru.adsrv.frpjump.ui.profiles.ProfilesViewModel
import ru.adsrv.frpjump.ui.settings.SettingsScreen
import ru.adsrv.frpjump.ui.settings.SettingsViewModel
import ru.adsrv.frpjump.ui.ssh.KeyLoginFlow
import ru.adsrv.frpjump.ui.ssh.TerminalScreen
import ru.adsrv.frpjump.ui.web.WebScreen
import java.io.IOException
import ru.adsrv.frpjump.wbcloud.openTarget
import ru.adsrv.frpjump.wbcloud.WbOpenedTarget
import ru.adsrv.frpjump.wbcloud.openWeb
import ru.adsrv.frpjump.wbcloud.wbAdmittedChannel
import ru.adsrv.frpjump.wbcloud.WbSshLogin
import ru.adsrv.frpjump.wbcloud.WbTerminalAuth
import ru.adsrv.frpjump.wbcloud.WbTerminalSignInFailure
import ru.adsrv.frpjump.ui.ssh.SshLoginDialog
import ru.adsrv.frpjump.ui.ssh.WbLoginDialog
import ru.adsrv.frpjump.ssh.SshLogin
import ru.adsrv.frpjump.wbcloud.WbWebTarget
import ru.adsrv.frpjump.wbcloud.WbWebKind
import ru.adsrv.frpjump.wbcloud.WbFilesTransport
import ru.adsrv.frpjump.files.WbFilesTarget
import ru.adsrv.frpjump.wbcloud.WbTerminalTransport

internal object Routes {
    const val LOADING = "loading"
    const val ENROLL = "enroll"
    const val PROFILES = "profiles"
    const val ADD_PROFILE = "profiles/add"
    const val PROFILE = "profile/{id}"
    const val DEVICES = "devices"
    const val CONNECTIONS = "connections"
    const val SESSIONS = "sessions"
    const val SETTINGS = "settings"
    const val CHAT = "assistant/chat"
    const val PROVIDER = "assistant/provider"
    const val ASSISTANT_SETTINGS = "assistant/settings"
    const val STORAGE = "storage"
    const val REMOVED = "removed"
    const val WB_WEB = "wb-web"
    const val WB_TERMINAL = "wb-terminal"
    const val WEB = "web/{profile}/{name}/{port}/{target}/{https}"
    const val TERMINAL = "terminal/{id}?ref={ref}"
    const val ASSISTANT_TUNNEL = "assistant-tunnel/{profile}/{connection}/{device}/{port}/{kind}/{https}"
    fun assistantTunnel(ref: TunnelReference): String =
        "assistant-tunnel/" + listOf(ref.profileId, ref.connectionId, ref.device, ref.port.toString(), ref.kind, ref.https.toString())
            .joinToString("/") { Uri.encode(it) }
    const val FILES = "files/{id}"
    const val MQTT = "mqtt/{id}"
    fun mqtt(id: Int) = "mqtt/$id"
    fun files(id: Int) = "files/$id"
    fun terminal(id: Int) = "terminal/$id"
    fun terminalReference(id: Int, reference: String) = "terminal/$id?ref=${Uri.encode(reference)}"
    fun profile(id: String) = "profile/$id"
    fun web(profile: String, name: String, localPort: Int, target: Int, https: Boolean) =
        "web/$profile/${Uri.encode(name)}/$localPort/$target/$https"

    fun of(tab: Tab) = when (tab) {
        Tab.DEVICES -> DEVICES
        Tab.CONNECTIONS -> CONNECTIONS
        Tab.SESSIONS -> SESSIONS
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
fun AppNav() {
    val app = LocalContext.current.applicationContext as FrpJumpApp
    val nav = rememberNavController()
    var wbWebTarget by remember { mutableStateOf<ru.adsrv.frpjump.wbcloud.WbWebTarget?>(null) }
    var wbTerminalTarget by remember { mutableStateOf<ru.adsrv.frpjump.wbcloud.WbTerminalTarget?>(null) }
    var wbForceDialog by remember { mutableStateOf(false) }
    var wbFilesUser by remember { mutableStateOf<String?>(null) }
    var wbOpeningFiles by remember { mutableStateOf(false) }
    var wbReplaceId by remember { mutableStateOf<Int?>(null) }
    var wbOrigin by remember { mutableStateOf<WbTransport?>(null) }
    var wbFromTerminal by remember { mutableStateOf(false) }
    var wbRefused by remember { mutableStateOf(emptySet<Pair<ru.adsrv.frpjump.wbcloud.WbTerminalTarget, String>>()) }
    val tabs = remember { MainTabMemory(app.getSharedPreferences("main_tab", Context.MODE_PRIVATE)) }
    RememberMainTab(nav, tabs)
    val removed by app.currentProfileRemoved.collectAsStateWithLifecycle(false)
    // The server rejected the current profile's token: its polling has stopped; say so wherever we are.
    LaunchedEffect(removed) {
        if (removed && nav.currentDestination?.route != Routes.REMOVED) {
            // The chat screen no longer owns the attempt, so leaving it does not stop it: the removal does. (The owner reacts to the same
            // removal by itself, for when no screen is here; this is the explicit stop in the screen path.)
            app.stopAssistantAttempt()
            nav.replaceAll(Routes.REMOVED)
        }
    }
    val currentEntry by nav.currentBackStackEntryAsState()
    val cloudTerminalOpen = currentEntry?.destination?.route == Routes.WB_TERMINAL
    // The assistant notification's tap (set in-process by its trampoline): the chat, once. The app lock has shown first, as for any launch.
    val openChat by app.openAssistantRequest.collectAsStateWithLifecycle()
    LaunchedEffect(openChat, cloudTerminalOpen) {
        if (!openChat || cloudTerminalOpen) return@LaunchedEffect
        val route = tabs.awaitDestination(nav)
        if (route == Routes.WB_TERMINAL) return@LaunchedEffect
        app.openAssistantRequest.value = false
        if (!notificationRouteAllowed(route) || !app.settings.assistantAvailability.enabled) return@LaunchedEffect
        nav.openAssistant()
    }
    // "The assistant needs your input": its notification's Open (set in-process by its trampoline) opens that session as a tab, once.
    val showSession by app.showSessionRequest.collectAsStateWithLifecycle()
    LaunchedEffect(showSession, cloudTerminalOpen) {
        if (cloudTerminalOpen) return@LaunchedEffect
        val id = showSession ?: return@LaunchedEffect
        val route = tabs.awaitDestination(nav)
        if (route == Routes.WB_TERMINAL) return@LaunchedEffect
        app.showSessionRequest.value = null
        if (!notificationRouteAllowed(route)) return@LaunchedEffect
        app.assistantSessions.show(id)?.let { nav.navigate(Routes.terminal(it.id)) }
    }
    NavHost(navController = nav, startDestination = Routes.LOADING) {
        composable(Routes.LOADING) {
            // Profiles load (and v1 data is upgraded) off the main thread; then go where they say.
            LaunchedEffect(Unit) { tabs.start(nav, routeFor(app)) }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        composable(Routes.REMOVED) {
            val profilesVm = viewModel { ProfilesViewModel(app) }
            val profiles by profilesVm.items.collectAsStateWithLifecycle()
            var sheet by rememberSaveable { mutableStateOf(false) }
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            val scope = rememberCoroutineScope()
            // E.g. another profile forgotten from the list over this screen: said here, not later elsewhere.
            val pendingNotice by app.session.notice.collectAsStateWithLifecycle()
            var notice by rememberSaveable { mutableStateOf<String?>(null) }
            LaunchedEffect(pendingNotice) {
                if (pendingNotice != null) app.session.takeAnyNotice()?.let { notice = it }
            }
            MessageScreen(
                title = stringResource(R.string.app_name),
                notice = notice,
                text = stringResource(R.string.removed_text, profiles.firstOrNull { it.current }?.name.orEmpty()),
                action = stringResource(R.string.enroll_again),
                busy = busy,
                error = error,
                secondary = stringResource(R.string.other_profiles).takeIf { profiles.size > 1 },
                onSecondary = { sheet = true },
                onAction = {
                    busy = true
                    error = null
                    // The wipe runs in the app scope: it finishes even if this screen goes away.
                    val wipe = app.appScope.async {
                        runCatching { app.profiles.current?.let { app.forgetProfile(it.id, keepData = true) } }
                    }
                    scope.launch {
                        wipe.await()
                            .onSuccess { nav.replaceAll(Routes.ENROLL) }
                            .onFailure {
                                busy = false
                                error = Texts.get(R.string.enroll_again_failed, it.userMessage())
                            }
                    }
                },
            )
            if (sheet) ProfileListSheet(profilesVm, nav, app, onDismiss = { sheet = false })
        }
        composable(Routes.STORAGE) {
            val scope = rememberCoroutineScope()
            val vm = viewModel { ProfilesViewModel(app) }
            val items by vm.items.collectAsStateWithLifecycle()
            val state by app.profiles.state.collectAsStateWithLifecycle()
            val pendingSaved = state.index.currentProfile?.takeIf { it.activationPending && it.id !in state.runtimes }
            var busy by remember { mutableStateOf(false) }
            var startingSaved by remember { mutableStateOf<ru.adsrv.frpjump.profiles.Profile?>(null) }
            // Keep the saved-connection explanation while success is committed and navigation catches up.
            val saved = pendingSaved ?: startingSaved.takeIf { busy }
            var error by remember { mutableStateOf<String?>(null) }
            var sheet by rememberSaveable { mutableStateOf(false) }
            var notice by rememberSaveable { mutableStateOf<String?>(null) }
            val pendingNotice by app.session.notice.collectAsStateWithLifecycle()
            LaunchedEffect(pendingNotice) {
                if (pendingNotice != null) app.session.takeAnyNotice()?.let { notice = it }
            }
            MessageScreen(
                title = stringResource(if (saved != null) R.string.connection_saved_title else R.string.app_name),
                text = if (saved != null) stringResource(R.string.connection_saved_waiting, saved.name) else stringResource(R.string.storage_unreadable),
                action = stringResource(if (saved != null) R.string.connection_retry_start else R.string.retry),
                notice = notice, busy = busy, error = error,
                secondary = stringResource(R.string.other_profiles).takeIf { items.size > 1 },
                onSecondary = { sheet = true },
                onAction = retryAction@{
                    if (busy) return@retryAction
                    startingSaved = pendingSaved
                    busy = true
                    error = null
                    val id = saved?.id
                    val enrollment = id?.let { state.enrollments[it] ?: 0 }
                    val work = app.appScope.async {
                        runCatching {
                            if (id != null) check(app.profiles.retrySaved(id, checkNotNull(enrollment))) {
                                Texts.get(R.string.connection_no_longer_saved)
                            }
                            routeFor(app)
                        }
                    }
                    scope.launch {
                        work.await().onSuccess { route ->
                            busy = false
                            if (route != Routes.STORAGE) nav.replaceAll(route)
                        }.onFailure {
                            busy = false
                            error = if (it is ru.adsrv.frpjump.profiles.SavedProfileActivationException) {
                                Texts.get(R.string.connection_saved_inactive, saved?.name.orEmpty(), (it.cause ?: it).javaClass.simpleName)
                            } else it.userMessage()
                        }
                    }
                },
            )
            if (sheet) ProfileListSheet(vm, nav, app, onDismiss = { sheet = false })
        }
        composable(Routes.ENROLL) {
            val profilesVm = viewModel { ProfilesViewModel(app) }
            val profiles by profilesVm.items.collectAsStateWithLifecycle()
            val profileState by app.profiles.state.collectAsStateWithLifecycle()
            var sheet by rememberSaveable { mutableStateOf(false) }
            EnrollScreen(
                vm = viewModel { EnrollViewModel(app, takesNotices = true) },
                onEnrolled = { nav.replaceAll(Routes.DEVICES) },
                onBack = null,
                onOtherProfiles = { sheet = true }.takeIf { profiles.size > 1 },
                chooseProvider = profileState.index.profiles.isEmpty(),
            )
            if (sheet) ProfileListSheet(profilesVm, nav, app, onDismiss = { sheet = false })
        }
        composable(Routes.ADD_PROFILE) {
            EnrollScreen(
                // Over the device list, which shows the notices.
                vm = viewModel { EnrollViewModel(app, takesNotices = false) },
                onEnrolled = { nav.replaceAll(Routes.DEVICES) },
                onBack = { nav.popBackStack() },
                chooseProvider = true,
            )
        }
        composable(Routes.PROFILES) { entry ->
            val vm = viewModel { ProfilesViewModel(app) }
            val scope = rememberCoroutineScope()
            val pendingNotice by app.session.notice.collectAsStateWithLifecycle()
            val profilesState by app.profiles.state.collectAsStateWithLifecycle()
            val currentEntry by nav.currentBackStackEntryAsState()
            LaunchedEffect(pendingNotice, profilesState.index.current, currentEntry) {
                if (currentEntry === entry && pendingNotice != null) {
                    profilesState.index.current?.let { app.session.takeNotice(it) }?.let { app.notice(it, NoticeKind.WARN) }
                }
            }
            ProfilesScreen(vm, onBack = { nav.popBackStack() }, onAdd = { nav.navigate(Routes.ADD_PROFILE) },
                onEdit = { nav.navigate(Routes.profile(it)) }, onSwitched = {
                    scope.launch {
                        val route = routeFor(app)
                        if (nav.currentBackStackEntry === entry && route != Routes.DEVICES) nav.replaceAll(route)
                    }
                })
        }
        composable(Routes.PROFILE) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            val profilesVm = viewModel { ProfilesViewModel(app) }
            val items by profilesVm.items.collectAsStateWithLifecycle()
            val forget by profilesVm.forget.collectAsStateWithLifecycle()
            val completed by profilesVm.completedForget.collectAsStateWithLifecycle()
            val currentEntry by nav.currentBackStackEntryAsState()
            LaunchedEffect(completed, currentEntry) {
                if (completed == id && currentEntry === entry) {
                    val route = routeFor(app)
                    if (nav.currentBackStackEntry === entry) {
                        if (route == Routes.DEVICES && nav.previousBackStackEntry?.destination?.route == Routes.PROFILES) nav.popBackStack()
                        else nav.replaceAll(route)
                    }
                }
            }
            ProfileEditScreen(vm = viewModel { ProfileEditViewModel(app, id) },
                onBack = { if (nav.currentBackStackEntry === entry) nav.popBackStack() },
                item = items.firstOrNull { it.id == id },
                forget = if (completed == id) ru.adsrv.frpjump.ui.profiles.ForgetState(id) else forget?.takeIf { it.id == id },
                onForget = { profilesVm.forget(id) {} })
        }
        composable(Routes.DEVICES) {
            val profilesVm = viewModel { ProfilesViewModel(app) }
            val profiles by profilesVm.items.collectAsStateWithLifecycle()
            var sheet by rememberSaveable { mutableStateOf(false) }
            TabFrame(Tab.DEVICES, nav) {
                DevicesScreen(
                    vm = viewModel { DevicesViewModel(app) },
                    profiles = profiles,
                    onProfiles = { sheet = true },
                    onOpen = { profile, name ->
                        nav.openDeviceTunnels(profile, name)
                    },
                    onSettings = { nav.openSettings() },
                    onCloudOpen = { profile, organization, row ->
                        val serial = row.serialNumber
                        if (serial != null && nav.currentDestination?.route == Routes.DEVICES && app.profiles.runtime(profile)?.cloud?.view?.value?.let { it.selected?.id == organization && it.controllers.orEmpty().any { found -> found.name == row.name && found.serialNumber == serial } } == true) {
                            nav.goToTab(Tab.CONNECTIONS)
                            nav.requestTunnelScope(arrayListOf("wb", profile, organization, row.name, serial))
                        }
                    },
                    onAskAssistant = if (assistantEnabledNow(app)) ({ item -> nav.askAttachment(app, item) }) else null,
                )
            }
            if (sheet) ProfileListSheet(profilesVm, nav, app, onDismiss = { sheet = false })
        }
        composable(Routes.CONNECTIONS) { entry ->
            val scopeRequest by entry.savedStateHandle.getStateFlow<ArrayList<String>?>(TUNNEL_SCOPE, null).collectAsStateWithLifecycle()
            val profileState by app.profiles.state.collectAsStateWithLifecycle()
            val hiddenWb by app.pendingUndo.hidden.collectAsStateWithLifecycle()
            val routeActive = remember(entry) { java.util.concurrent.atomic.AtomicBoolean(false) }
            DisposableEffect(entry) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, _ ->
                    routeActive.set(entry.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
                }
                entry.lifecycle.addObserver(observer)
                routeActive.set(entry.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
                onDispose { routeActive.set(false); entry.lifecycle.removeObserver(observer) }
            }
            fun removeSaved(profile: String, item: ru.adsrv.frpjump.wbcloud.WbSavedTunnel) {
                val runtime = app.profiles.runtime(profile) ?: return
                val store = runtime.wbSavedTunnels ?: return
                val key = ru.adsrv.frpjump.ui.connections.wbSavedUndoKey(profile, item)
                if (!routeActive.get() || store.items.value.none { it.identityKey == item.identityKey } || key in app.pendingUndo.hidden.value) return
                app.pendingUndo.enqueue(key, commit = {
                    try {
                        withContext(Dispatchers.IO) {
                            app.profiles.withCurrentRuntime(profile, runtime) {
                                store.removeExact(item)
                            }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { app.notices.show(Texts.get(R.string.delete_failed, e.userMessage()), NoticeKind.WARN, long = true) }
                })
            }
            fun ownsWb(row: ru.adsrv.frpjump.ui.connections.WbSavedRow): Boolean {
                val runtime = profileState.runtimes[row.profile] ?: return false
                val store = runtime.wbSavedTunnels ?: return false
                return routeActive.get() && app.profiles.runtime(row.profile) === runtime &&
                    store.items.value.any { it.identityKey == row.item.identityKey } &&
                    ru.adsrv.frpjump.ui.connections.wbSavedUndoKey(row.profile, row.item) !in app.pendingUndo.hidden.value
            }
            val connectionsVm = viewModel { ConnectionsViewModel(app) }
            var wbAdding by remember { mutableStateOf<Pair<ru.adsrv.frpjump.ui.connections.WbSavedRow, Boolean>?>(null) }
            var wbPicker by remember { mutableStateOf<Triple<ru.adsrv.frpjump.wbcloud.WbTerminalTarget, () -> Boolean, () -> Boolean>?>(null) }
            val wbTabs by app.ssh.ownerTabs.collectAsStateWithLifecycle()
            val wbActive = wbTabs.filterIsInstance<WbTransport>().mapNotNull { tab ->
                val state by tab.state.collectAsStateWithLifecycle()
                val catalog = profileState.runtimes[tab.profile]?.cloud
                val access by (remember(tab, catalog) { catalog?.terminalAccess(tab.target) ?: kotlinx.coroutines.flow.flowOf(false) }).collectAsStateWithLifecycle(initialValue = false)
                tab.target.takeIf { state == SshState.Open && access && tab.allowsOwnerContext() &&
                    ru.adsrv.frpjump.undo.PendingUndo.sessionKey(SessionKind.TERMINAL, tab.id) !in hiddenWb }
                    ?.let { ru.adsrv.frpjump.ui.connections.WbDeviceScope(it.profile, it.organization, it.controller, it.serial) }
            }.toSet()
            fun wbChoices(target: ru.adsrv.frpjump.wbcloud.WbTerminalTarget): List<WbTransport> {
                val snapshot = app.profiles.runtime(target.profile)?.cloud?.view?.value ?: return emptyList()
                val fresh = ru.adsrv.frpjump.ui.connections.wbFreshAvailable(
                    ru.adsrv.frpjump.ui.connections.WbDeviceScope(target.profile, target.organization, target.controller, target.serial),
                    ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH, snapshot)
                return ru.adsrv.frpjump.ui.connections.wbTerminalChoices(app.ssh.ownerTabs.value, target, app.pendingUndo.hidden.value, fresh)
            }
            fun newWbTerminal(target: ru.adsrv.frpjump.wbcloud.WbTerminalTarget) {
                wbTerminalTarget = target; wbOrigin = null; wbOpeningFiles = false; wbReplaceId = null; wbFromTerminal = false; wbForceDialog = false; nav.navigate(Routes.WB_TERMINAL)
            }
            TabFrame(Tab.CONNECTIONS, nav) {
                val savedCard: ru.adsrv.frpjump.ui.connections.WbCardRenderer = { row, cardUi ->
                        val runtime = profileState.runtimes[row.profile]
                        val catalog = runtime?.cloud
                        val store = runtime?.wbSavedTunnels
                        fun localOwner() = ownsWb(row)
                        fun owner() = localOwner() && catalog != null && !catalog.view.value.reauthentication
                        val target = ru.adsrv.frpjump.wbcloud.WbTerminalTarget(row.profile, row.item.organization, row.item.controller, row.item.serial, row.item.deviceTitle)
                        fun liveOwner() = owner() && catalog?.hasTerminalAccess(target) == true
                        fun freshAllowed() = catalog != null && ru.adsrv.frpjump.ui.connections.wbFreshAvailable(
                            ru.adsrv.frpjump.ui.connections.WbDeviceScope(row.profile, row.item.organization, row.item.controller, row.item.serial), row.item.kind, catalog.view.value)
                        ru.adsrv.frpjump.ui.connections.WbSavedCard(row, catalog, ::owner,
                            onWeb = { target -> if (owner() && nav.currentDestination?.route == Routes.CONNECTIONS) { wbWebTarget = target; nav.navigate(Routes.WB_WEB) } },
                            onTerminal = { target -> if (owner() && nav.currentDestination?.route == Routes.CONNECTIONS) {
                                when (val destination = ru.adsrv.frpjump.ui.connections.terminalDestination(wbChoices(target).map { it.id })) {
                                    ru.adsrv.frpjump.ui.connections.TerminalDestination.New -> if (freshAllowed()) newWbTerminal(target)
                                    is ru.adsrv.frpjump.ui.connections.TerminalDestination.Existing -> if (liveOwner()) nav.navigate(Routes.terminal(destination.id))
                                    ru.adsrv.frpjump.ui.connections.TerminalDestination.Choose -> if (liveOwner()) wbPicker = Triple(target, ::liveOwner, ::freshAllowed)
                                }
                            } },
                            onFiles = { target -> if (owner() && nav.currentDestination?.route == Routes.CONNECTIONS) {
                                wbTerminalTarget = target; wbOrigin = null; wbOpeningFiles = true; wbFilesUser = null; wbReplaceId = null; wbFromTerminal = false; wbForceDialog = false; nav.navigate(Routes.WB_TERMINAL)
                            } },
                            onChangeLogin = { target -> if (owner() && freshAllowed() && nav.currentDestination?.route == Routes.CONNECTIONS) {
                                wbTerminalTarget = target; wbOrigin = null; wbOpeningFiles = false; wbReplaceId = null
                                wbFromTerminal = false; wbForceDialog = true; nav.navigate(Routes.WB_TERMINAL)
                            } },
                            localOwner = ::localOwner, liveTerminal = { wbChoices(target).isNotEmpty() }, ui = cardUi,
                            terminal = wbChoices(target).filter { it.allowsOwnerContext() }.let { choices ->
                                choices.firstOrNull { it.state.value == SshState.Open } ?: choices.firstOrNull { it.state.value == SshState.Connecting }
                            },
                            onFavorite = {
                                if (localOwner() && runtime != null && store != null) app.appScope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            app.profiles.withCurrentRuntime(row.profile, runtime) {
                                                if (ru.adsrv.frpjump.ui.connections.wbSavedUndoKey(row.profile, row.item) !in app.pendingUndo.hidden.value) store.toggleFavorite(row.item)
                                            }
                                        }
                                    } catch (e: CancellationException) { throw e }
                                    catch (e: Exception) { app.notices.show(Texts.get(R.string.settings_save_failed, e.userMessage()), NoticeKind.WARN) }
                                }
                            },
                            onAsk = if (assistantEnabledNow(app)) ({
                                if (localOwner()) nav.askAttachment(app, ru.adsrv.frpjump.ui.connections.wbTunnelContext(row,
                                    ru.adsrv.frpjump.ui.connections.profileLabel(row.profile, profileState.index.profiles.associate { it.id to it.name }),
                                    app))
                            }) else null,
                            onRemove = { item -> removeSaved(row.profile, item) })
                }
                ConnectionsScreen(
                    vm = connectionsVm,
                    wbActive = wbActive,
                    scopeRequest = scopeRequest,
                    onScopeConsumed = { entry.savedStateHandle[TUNNEL_SCOPE] = null },
                    onSettings = { nav.openSettings() },
                    onOpenWeb = { nav.navigate(webRoute(it)) },
                    onOpenTerminal = { nav.navigate(Routes.terminal(it)) },
                    onOpenFiles = { nav.navigate(Routes.files(it)) },
                    onOpenMqtt = { nav.navigate(Routes.mqtt(it)) },
                    onAskAssistant = if (assistantEnabledNow(app)) ({ item -> nav.askAttachment(app, item) }) else null,
                    onAskSelected = if (assistantEnabledNow(app)) ({ frp, wb ->
                        val validFrp = frp.all(connectionsVm.actions::ownsSaved)
                        val validWb = wb.all(::ownsWb)
                        if (!routeActive.get() || !validFrp || !validWb) false else {
                            val names = profileState.index.profiles.associate { it.id to it.name }
                            val contexts = frp.map { ru.adsrv.frpjump.ui.connections.connectionContext(app, it, ru.adsrv.frpjump.ui.connections.profileLabel(it.profile, names)) } +
                                wb.map { row -> ru.adsrv.frpjump.ui.connections.wbTunnelContext(row, ru.adsrv.frpjump.ui.connections.profileLabel(row.profile, names),
                                    app) }
                            nav.askAttachments(app, contexts)
                        }
                    }) else null,
                    savedCloudContent = savedCard,
                    onCloudAdd = { row -> wbAdding = row to true },
                    cloudContent = { selectedCloud, query, selecting, visibleKeys, renderWb ->
                        val runtime = profileState.runtimes[selectedCloud.profile]
                        val catalog = runtime?.cloud
                        val fallback = remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<ru.adsrv.frpjump.wbcloud.WbSavedTunnel>()) }
                        val savedItems by (runtime?.wbSavedTunnels?.items ?: fallback).collectAsStateWithLifecycle()
                        ru.adsrv.frpjump.ui.connections.WbTunnelsPanel(selectedCloud, catalog,
                            selectedCloud.profile.takeIf { catalog != null && app.profiles.runtime(it)?.cloud === catalog }, query,
                            isOwner = { routeActive.get() && runtime != null && app.profiles.runtime(selectedCloud.profile) === runtime },
                            savedItems = savedItems.filterNot { ru.adsrv.frpjump.ui.connections.wbSavedUndoKey(selectedCloud.profile, it) in hiddenWb },
                            storeAvailable = runtime?.wbSavedTunnels?.available == true,
                            onAdd = { selected, device ->
                                val item = ru.adsrv.frpjump.wbcloud.WbSavedTunnel(selected.organization, selected.name, selected.serial,
                                    (device.label?.takeIf { it.isNotBlank() } ?: selected.serial).take(128),
                                    ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH,
                                    organizationTitle = catalog?.view?.value?.selected?.name?.take(128).orEmpty())
                                wbAdding = ru.adsrv.frpjump.ui.connections.WbSavedRow(selected.profile, item) to false
                            },
                            savedContent = { row ->
                                val names = profileState.index.profiles.associate { it.id to it.name }
                                val context = if (names.size > 1) "${row.item.deviceTitle} · ${ru.adsrv.frpjump.ui.connections.profileLabel(row.profile, names)}" else row.item.deviceTitle
                                renderWb(row, context.takeIf { row.item.favorite })
                            }, showAdd = !selecting, visibleKeys = visibleKeys)
                    },
                )
                wbPicker?.let { (target, owner, freshAllowed) ->
                    val choices = wbChoices(target)
                    val pickerCatalog = app.profiles.runtime(target.profile)?.cloud
                    val pickerFallback = remember { kotlinx.coroutines.flow.MutableStateFlow(ru.adsrv.frpjump.wbcloud.WbCatalogView()) }
                    val pickerView by (pickerCatalog?.view ?: pickerFallback).collectAsStateWithLifecycle()
                    val canStart = remember(pickerView, target) { freshAllowed() }
                    ru.adsrv.frpjump.ui.connections.TerminalChoicesSheet(target.title, choices,
                        onDismiss = { wbPicker = null },
                        onChoose = { selected ->
                            wbPicker = null
                            if (owner() && wbChoices(target).any { it.id == selected.id }) nav.navigate(Routes.terminal(selected.id))
                            else app.notice(app.getString(R.string.terminal_session_gone), NoticeKind.WARN)
                        },
                        onNew = { wbPicker = null; if (owner() && freshAllowed()) newWbTerminal(target) }, newEnabled = canStart)
                }
                wbAdding?.let { (anchor, savedOrigin) ->
                    val runtime = profileState.runtimes[anchor.profile]
                    val catalog = runtime?.cloud
                    val store = runtime?.wbSavedTunnels
                    if (runtime != null && catalog != null && store != null) {
                        fun owner(): Boolean {
                            if (!routeActive.get() || app.profiles.runtime(anchor.profile) !== runtime || !store.available || catalog.view.value.reauthentication) return false
                            if (savedOrigin) return store.items.value.any { it.identityKey == anchor.item.identityKey && ru.adsrv.frpjump.ui.connections.wbSavedUndoKey(anchor.profile, it) !in app.pendingUndo.hidden.value }
                            val target = ru.adsrv.frpjump.ui.connections.WbDeviceScope(anchor.profile, anchor.item.organization, anchor.item.controller, anchor.item.serial)
                            return ru.adsrv.frpjump.ui.connections.wbScopedRow(target, catalog.view.value)?.let { !it.stale && !it.disabled } == true
                        }
                        ru.adsrv.frpjump.ui.connections.WbSavedEditor(anchor.item, catalog, ::owner,
                            onSave = { item ->
                                check(item.organization == anchor.item.organization && item.controller == anchor.item.controller && item.serial == anchor.item.serial)
                                val job = kotlinx.coroutines.currentCoroutineContext()
                                var saved = false
                                withContext(Dispatchers.IO) {
                                    app.profiles.withCurrentRuntime(anchor.profile, runtime) {
                                        job.ensureActive(); check(owner() && ru.adsrv.frpjump.ui.connections.wbSavedUndoKey(anchor.profile, item) !in app.pendingUndo.hidden.value); store.save(item); saved = true
                                    }
                                }
                                check(saved)
                            }, onDismiss = { wbAdding = null },
                            canSave = { kind, port ->
                                val candidate = anchor.item.copy(kind = kind, port = port, serviceId = if (kind == ru.adsrv.frpjump.wbcloud.WbSavedKind.WEB_SERVICE) "pending" else null)
                                val scope = ru.adsrv.frpjump.ui.connections.WbDeviceScope(anchor.profile, anchor.item.organization, anchor.item.controller, anchor.item.serial)
                                val known = ru.adsrv.frpjump.ui.connections.wbScopedRow(scope, catalog.view.value)
                                (kind == ru.adsrv.frpjump.wbcloud.WbSavedKind.GRAFANA || known == null || known.online && !known.stale && !known.disabled) &&
                                    ru.adsrv.frpjump.ui.connections.wbSavedUndoKey(anchor.profile, candidate) !in app.pendingUndo.hidden.value
                            })
                    }
                }
            }
        }
        composable(Routes.SESSIONS) {
            val profilesState by app.profiles.state.collectAsStateWithLifecycle()
            TabFrame(Tab.SESSIONS, nav) {
                SessionsScreen(
                    onSettings = { nav.openSettings() },
                    terminals = app.ssh,
                    mqtt = app.mqtt,
                    hidden = app.pendingUndo.hidden,
                    close = app.closeSessions,
                    profileColors = profilesState.index.profiles.associate { it.id to it.color },
                    onOpenTerminal = { nav.navigate(Routes.terminal(it)) },
                    onOpenMqtt = { nav.navigate(Routes.mqtt(it)) },
                    assistant = app.assistantSessions,
                    profileNames = profilesState.index.profiles.associate { it.id to it.name },
                    onOpenDeviceTunnels = { profile, device -> nav.openDeviceTunnels(profile, device) },
                    onAskAssistant = if (assistantEnabledNow(app)) ({ items -> nav.askAttachments(app, items) }) else null,
                    canAskTerminal = { tab -> tab !is WbTransport || app.terminalReferenceAllowed(tab, tab.assistantReference) },
                )
            }
        }
        composable(Routes.TERMINAL) { entry ->
            val profilesState by app.profiles.state.collectAsStateWithLifecycle()
            val assistant = assistantEnabledNow(app)
            TerminalScreen(
                sessions = app.ssh,
                allSessions = app.sessions,
                snippetStore = app.snippets,
                pendingUndo = app.pendingUndo,
                closeSessions = app.closeSessions,
                profileColors = profilesState.index.profiles.associate { it.id to it.color },
                initialId = entry.arguments?.getString("id")?.toIntOrNull() ?: 0,
                initialReference = entry.arguments?.getString("ref"),
                referenceAllowed = { tab, ref -> app.terminalReferenceAllowed(tab, ref) },
                onBack = { nav.popBackStack() },
                onAskAssistant = if (assistant) ({ session, quote ->
                    if (session !is WbTransport || app.terminalReferenceAllowed(session, session.assistantReference)) {
                    val name = ru.adsrv.frpjump.ui.connections.profileLabel(session.profile, profilesState.index.profiles.associate { it.id to it.name })
                    val selectedContext = listOf(ru.adsrv.frpjump.ui.connections.terminalContext(session, name, app.getString(R.string.terminal))) +
                        listOfNotNull(quote?.let { ru.adsrv.frpjump.assistant.chat.ChatAttachment("terminal_selection", app.getString(R.string.chat_selected_text), quote = it) })
                    nav.askAttachments(app, selectedContext)
                    }
                }) else null,
                onOpenFiles = { s ->
                    // The file session kept on this tunnel for this login, else a new one.
                    val id = app.files.kept(TunnelRef(s.profile, s.device, s.port), s.user)
                        ?: app.fileTargets.put(FilesTarget(s.profile, s.device, s.port, s.user, s.auth))
                    nav.navigate(Routes.files(id))
                },
                rememberLogin = { s, login ->
                    // Only the dialog's next start: a write that fails changes nothing else.
                    app.appScope.launch(Dispatchers.IO) { runCatching { app.profiles.runtime(s.profile)?.sshLogins?.remember(s.device, s.port, login) } }
                },
                onOpenWbFiles = { tab ->
                    wbTerminalTarget = tab.target
                    wbOrigin = tab
                    wbOpeningFiles = true
                    wbFilesUser = tab.user
                    wbForceDialog = tab.authMethod == null
                    wbReplaceId = null
                    wbFromTerminal = true
                    nav.navigate(Routes.WB_TERMINAL)
                },
                onWbLogin = { tab, replace, explicit ->
                    wbTerminalTarget = tab.target
                    wbOpeningFiles = false
                    wbOrigin = tab
                    wbForceDialog = explicit || tab.authMethod == null
                    wbReplaceId = tab.id.takeIf { replace }
                    wbFromTerminal = true
                    nav.navigate(Routes.WB_TERMINAL)
                },
                keyLogin = remember { KeyLoginFlow(KeyInstaller(app.sshEnv, app.ssh), app.appScope) },
                keyLoginTarget = { s ->
                    // Offered while this login is by password: the session's own, and the one remembered for its port.
                    app.profiles.runtime(s.profile)
                        ?.takeIf { s.auth is SshAuth.Password && it.sshLogins.get(s.device, s.port).method == SshAuthMethod.PASSWORD }
                        ?.let { r ->
                            KeyInstallTarget(
                                s.profile, r.hostKeys, s.device, s.port, s.user, r.sshLogins,
                                localPort = {
                                    // The tunnel's port now, not the one the session was opened on.
                                    val key = localPortKey(s.device, s.port)
                                    r.tunnels.state.value.tunnels.firstOrNull { it.key == key }?.localPort
                                        ?: throw IOException(Texts.get(R.string.files_tunnel_down))
                                },
                                // Its Reconnect then uses the key too.
                                onInstalled = s::useKey,
                            )
                        }
                },
            )
        }
        composable(Routes.FILES) { entry ->
            val id = entry.arguments?.getString("id")?.toIntOrNull() ?: 0
            FilesScreen(
                vm = viewModel { FilesViewModel(app, id) }.session,
                onBack = { nav.popBackStack() },
                onWbChangeLogin = { target ->
                    wbTerminalTarget = ru.adsrv.frpjump.wbcloud.WbTerminalTarget(
                        target.profile, target.organization, target.controller, target.serial, target.title,
                    )
                    wbOrigin = null
                    wbOpeningFiles = true
                    wbFilesUser = target.user
                    wbForceDialog = true
                    wbReplaceId = null
                    wbFromTerminal = false
                    nav.navigate(Routes.WB_TERMINAL) { popUpTo(Routes.FILES) { inclusive = true } }
                },
            )
        }
        composable(Routes.MQTT) { entry ->
            val id = entry.arguments?.getString("id")?.toIntOrNull() ?: 0
            MqttScreen(vm = viewModel { MqttViewModel(app, id) }, onBack = { nav.popBackStack() })
        }
        composable(Routes.WB_TERMINAL) { entry ->
            val target = wbTerminalTarget
            val runtime = target?.let { app.profiles.runtime(it.profile) }
            val catalog = runtime?.cloud
            if (target == null || runtime == null || catalog == null) LaunchedEffect(target) { nav.popBackStack() }
            else {
                DisposableEffect(target) { onDispose { if (wbTerminalTarget === target) wbTerminalTarget = null } }
                val saved = remember(target, runtime) { WbSshLogin(target.profile, target.organization, target.controller, target.serial, runtime.sshLogins, app.sshPasswords) }
                val scope = rememberCoroutineScope()
                var initial by remember(target) { mutableStateOf<SshLogin?>(null) }
                var available by remember(target) { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
                var busy by remember(target) { mutableStateOf(false) }
                var savedKeys by remember(target) { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
                var vaultChoices by remember(target) { mutableStateOf(emptyList<ru.adsrv.frpjump.ssh.SshKeyChoice>()) }
                var keyApproved by remember(entry) { mutableStateOf<Triple<String, ru.adsrv.frpjump.ssh.SshKeyChoice, Boolean>?>(null) }
                val activity = LocalContext.current.findActivity() as? androidx.fragment.app.FragmentActivity
                var attempted by rememberSaveable(target.profile, target.organization, target.controller, target.serial) { mutableStateOf(false) }
                var active by remember(entry) { mutableStateOf(entry.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) }
                val autoAlive = remember(entry) { java.util.concurrent.atomic.AtomicBoolean(false) }
                DisposableEffect(entry) {
                    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) active = true
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { autoAlive.set(false); active = false }
                    }
                    entry.lifecycle.addObserver(observer)
                    onDispose { autoAlive.set(false); entry.lifecycle.removeObserver(observer) }
                }
                fun eligible() = app.profiles.runtime(target.profile) === runtime && catalog.hasTerminalAccess(target)
                fun vaultAuth(choice: ru.adsrv.frpjump.ssh.SshKeyChoice, user: String, bound: Boolean): WbTerminalAuth.VaultKey {
                    val isBound = java.util.concurrent.atomic.AtomicBoolean(bound)
                    return WbTerminalAuth.VaultKey(choice, remembered = { isBound.set(true) }) {
                        if (!eligible() || app.lock.locked.value || (isBound.get() && saved.key(user) != choice)) null else app.sshEnv.keys.identity(choice)?.let {
                            WbTerminalAuth.PrivateKey(it.privateKey.toByteArray(Charsets.UTF_8), it.passphrase)
                        }
                    }
                }
                suspend fun grant(admit: () -> Boolean = ::eligible): WbWebTarget {
                    if (!admit() || !catalog.confirmTerminalController(target, admit) || !admit()) throw IOException("WB SSH unavailable")
                    return catalog.openWeb(target.profile, target.serial, target.title, WbWebKind.SSH_TERMINAL, admit)
                        .also { if (!admit()) throw IOException("WB SSH unavailable") }
                }
                fun guardedAuth(auth: WbTerminalAuth, admit: () -> Boolean): WbTerminalAuth =
                    if (auth is WbTerminalAuth.VaultKey) WbTerminalAuth.VaultKey(auth.choice) { if (admit()) auth.resolve() else null } else auth
                suspend fun terminalChannel(user: String, auth: WbTerminalAuth, admit: () -> Boolean): ru.adsrv.frpjump.wbcloud.WbTerminalSession =
                    wbAdmittedChannel(admit) { WbTerminalTransport().open(grant(admit), user, guardedAuth(auth, admit)) }
                suspend fun filesChannel(user: String, auth: WbTerminalAuth, admit: () -> Boolean): ru.adsrv.frpjump.files.WbFilesConnection {
                    val admitting = java.util.concurrent.atomic.AtomicBoolean(true)
                    val guarded = guardedAuth(auth) { eligible() && (!admitting.get() || admit()) }
                    return wbAdmittedChannel(admit) { WbFilesTransport().open(grant(admit), user, guarded) }.also { admitting.set(false) }
                }
                val routeOrigin = wbOrigin
                fun originCurrent(replaceId: Int?): Boolean = routeOrigin == null && replaceId == null || app.ssh.ownerTabs.value.any {
                    it is WbTransport && it === routeOrigin && it.target == target &&
                        (replaceId == null || it.id == replaceId && it.state.value is SshState.Ended) &&
                        ru.adsrv.frpjump.undo.PendingUndo.sessionKey(SessionKind.TERMINAL, it.id) !in app.pendingUndo.hidden.value
                }
                suspend fun handoffTerminal(user: String, auth: WbTerminalAuth, replaceId: Int?, admit: () -> Boolean,
                    verifyCredential: suspend () -> Boolean = { true }, onAdmitted: () -> Unit = {}) {
                    var opened: ru.adsrv.frpjump.wbcloud.WbTerminalSession? = null
                    var tab: WbTransport? = null
                    var handedOff = false
                    try {
                        opened = terminalChannel(user, auth, admit)
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        check(verifyCredential() && admit() && active && nav.currentBackStackEntry === entry)
                        tab = app.ssh.openWb(target, user, replaceId = replaceId, access = catalog.terminalAccess(target), ownerAccess = ::eligible,
                            authMethod = if (auth is WbTerminalAuth.Password) SshAuthMethod.PASSWORD else SshAuthMethod.KEY,
                            keyChoice = (auth as? WbTerminalAuth.VaultKey)?.choice, first = opened, opener = { throw IOException("WB terminal unavailable") }, onAdmitted = { onAdmitted() })
                        opened = null
                        check(eligible() && tab.state.value !is SshState.Ended && nav.currentBackStackEntry === entry)
                        nav.navigate(Routes.terminal(tab.id)) { popUpTo(if (wbFromTerminal) Routes.TERMINAL else Routes.WB_TERMINAL) { inclusive = true } }
                        handedOff = true
                    } finally {
                        opened?.close()
                        if (!handedOff) tab?.let { app.ssh.close(it.id) }
                    }
                }
                LaunchedEffect(target, active) {
                    if (!active || initial != null) return@LaunchedEffect
                    val preferredUser = if (wbOpeningFiles) wbFilesUser else wbOrigin?.user
                    val login = withContext(Dispatchers.IO) {
                        saved.login().let { it.copy(user = preferredUser ?: it.user, method = routeOrigin?.authMethod ?: it.method) }
                    }
                    val automatic = if (!attempted && !wbForceDialog) withContext(Dispatchers.IO) {
                        val user = preferredUser ?: login.user
                        if (login.method == SshAuthMethod.KEY) saved.key(user)?.takeIf { key ->
                            (routeOrigin == null || routeOrigin.keyChoice == key) && app.sshEnv.keys.matches(key)
                        }?.let { user to vaultAuth(it, user, true) }
                        else saved.automaticLogin(preferredUser)?.let { it.first to WbTerminalAuth.Password(it.second) }
                    } else null
                    attempted = true
                    if (automatic != null && (automatic.second !is WbTerminalAuth.Password || (target.copy(title = "") to automatic.first) !in wbRefused) && eligible()) {
                        val (user, auth) = automatic
                        autoAlive.set(true)
                        fun autoEligible() = autoAlive.get() && eligible() && originCurrent(wbReplaceId)
                        suspend fun credentialCurrent() = withContext(Dispatchers.IO) {
                            when (auth) {
                                is WbTerminalAuth.Password -> saved.automaticLogin(preferredUser)?.let { it.first == user && it.second == auth.value } == true
                                is WbTerminalAuth.VaultKey -> saved.key(user) == auth.choice && app.sshEnv.keys.matches(auth.choice)
                                else -> false
                            }
                        }
                        try {
                            if (wbOpeningFiles) {
                                var opened: ru.adsrv.frpjump.files.WbFilesConnection? = null
                                try {
                                    opened = filesChannel(user, auth, ::autoEligible)
                                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                    check(credentialCurrent() && autoEligible() && active && nav.currentBackStackEntry === entry)
                                    val ready = checkNotNull(opened)
                                    val id = app.fileTargets.putWb(WbFilesTarget(target.profile, target.organization, target.serial, target.title, user,
                                        catalog.terminalAccess(target), controller = target.controller, first = ready, admit = ::eligible) {
                                        filesChannel(user, auth, ::eligible)
                                    })
                                    opened = null
                                    try {
                                        nav.navigate(Routes.files(id)) { popUpTo(Routes.WB_TERMINAL) { inclusive = true } }
                                        val fileEntry = checkNotNull(nav.currentBackStackEntry)
                                        val observer = object : androidx.lifecycle.LifecycleEventObserver {
                                            override fun onStateChanged(source: androidx.lifecycle.LifecycleOwner, event: androidx.lifecycle.Lifecycle.Event) {
                                                if (event == androidx.lifecycle.Lifecycle.Event.ON_DESTROY) {
                                                    source.lifecycle.removeObserver(this)
                                                    app.fileTargets.remove(id)
                                                }
                                            }
                                        }
                                        fileEntry.lifecycle.addObserver(observer)
                                    } catch (e: Throwable) { app.fileTargets.remove(id); throw e }
                                } finally { opened?.close() }
                            } else {
                                handoffTerminal(user, auth, wbReplaceId, ::autoEligible, ::credentialCurrent)
                            }
                            return@LaunchedEffect
                        } catch (e: CancellationException) {
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            if (!active || nav.currentBackStackEntry !== entry) throw e
                            app.notice(app.getString(R.string.wb_terminal_failed), NoticeKind.WARN)
                        } catch (e: Exception) {
                            if (e is WbTerminalSignInFailure && auth is WbTerminalAuth.Password) wbRefused += target.copy(title = "") to user
                            if (active && nav.currentBackStackEntry === entry) app.notice(app.getString(if (e is WbTerminalSignInFailure) R.string.wb_terminal_sign_in_failed else R.string.wb_terminal_failed), NoticeKind.WARN)
                        } finally { autoAlive.set(false) }
                    }
                    initial = login
                }
                if (initial == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            androidx.compose.material3.Text(stringResource(R.string.terminal_state_connecting))
                            androidx.compose.material3.TextButton(onClick = { nav.popBackStack() }) { androidx.compose.material3.Text(stringResource(R.string.cancel)) }
                        }
                    }
                }
                initial?.let { startingLogin ->
                    fun begin(enteredUser: String, enteredAuth: WbTerminalAuth, rememberPassword: Boolean) {
                        busy = true
                        val openingFiles = wbOpeningFiles
                        val replaceId = wbReplaceId
                        scope.launch {
                            val user = enteredUser.trim()
                            val bindingStamp = saved.bindingStamp()
                            val typed = (enteredAuth as? WbTerminalAuth.Password)?.value
                            val choice = if (typed == "") withContext(Dispatchers.IO) { saved.passwordChoice(user) } else null
                            val auth = if (typed == "") choice?.let { WbTerminalAuth.Password(it.value) } else enteredAuth
                            val canUseOrigin = originCurrent(replaceId)
                            if (auth == null || !canUseOrigin || app.profiles.runtime(target.profile) !== runtime) {
                                if (auth == null) wbRefused += target.copy(title = "") to user
                                busy = false
                                app.notice(app.getString(R.string.wb_terminal_sign_in_failed), NoticeKind.WARN)
                            } else {
                                fun admitted() {
                                    app.appScope.launch(Dispatchers.IO) {
                                        runCatching {
                                            var clearRefusal = false
                                            app.profiles.withCurrentRuntime(target.profile, runtime) {
                                                if (catalog.hasTerminalAccess(target)) {
                                                    if (typed == "" && choice != null) {
                                                        saved.admittedSaved(user, choice)
                                                        clearRefusal = saved.password(user) == choice.value
                                                    } else if (typed != null) {
                                                        saved.admitted(user, typed, rememberPassword)
                                                        clearRefusal = rememberPassword
                                                    } else if (auth is WbTerminalAuth.VaultKey && rememberPassword && app.sshEnv.keys.matches(auth.choice)) {
                                                        if (saved.admittedKey(user, auth.choice, bindingStamp)) auth.remembered()
                                                    }
                                                }
                                            }
                                            if (clearRefusal) withContext(Dispatchers.Main) { wbRefused -= target.copy(title = "") to user }
                                        }.onFailure {
                                            if (it is CancellationException) throw it
                                            app.notice(app.getString(R.string.wb_save_failed), NoticeKind.WARN)
                                        }
                                    }
                                }
                                val access = catalog.terminalAccess(target)
                                if (openingFiles) {
                                    var rememberOnce = true
                                    val id = app.fileTargets.putWb(WbFilesTarget(
                                        target.profile, target.organization, target.serial, target.title, user, access,
                                        controller = target.controller,
                                    ) {
                                        val files = try {
                                            filesChannel(user, auth) { eligible() && (!rememberOnce || originCurrent(null)) }
                                        } catch (failure: WbTerminalSignInFailure) {
                                            if (typed == "") wbRefused += target.copy(title = "") to user
                                            throw failure
                                        }
                                        if (rememberOnce) { rememberOnce = false; admitted() }
                                        files
                                    })
                                    nav.navigate(Routes.files(id)) { popUpTo(Routes.WB_TERMINAL) { inclusive = true } }
                                } else if (replaceId != null) {
                                    fun stillCurrent() = active && nav.currentBackStackEntry === entry && eligible() && originCurrent(replaceId)
                                    try {
                                        handoffTerminal(user, auth, replaceId, ::stillCurrent, onAdmitted = ::admitted)
                                    } catch (e: CancellationException) { throw e }
                                    catch (e: Exception) {
                                        if (e is WbTerminalSignInFailure && typed == "") wbRefused += target.copy(title = "") to user
                                        if (active && nav.currentBackStackEntry === entry) app.notice(app.getString(if (e is WbTerminalSignInFailure) R.string.wb_terminal_sign_in_failed else R.string.wb_terminal_failed), NoticeKind.WARN)
                                    } finally { busy = false }
                                } else {
                                    val tab = app.ssh.openWb(target, user, access = access, ownerAccess = ::eligible, authMethod = if (auth is WbTerminalAuth.Password) SshAuthMethod.PASSWORD else SshAuthMethod.KEY,
                                        keyChoice = (auth as? WbTerminalAuth.VaultKey)?.choice, opener = {
                                        terminalChannel(user, auth) { eligible() && originCurrent(null) }
                                    }, onFailure = { _, failure ->
                                        if (failure is WbTerminalSignInFailure && typed == "") wbRefused += target.copy(title = "") to user
                                        app.notice(app.getString(if (failure is WbTerminalSignInFailure) R.string.wb_terminal_sign_in_failed else R.string.wb_terminal_failed), NoticeKind.WARN)
                                    }, onAdmitted = { admitted() })
                                    nav.navigate(Routes.terminal(tab.id)) {
                                        popUpTo(if (wbFromTerminal) Routes.TERMINAL else Routes.WB_TERMINAL) { inclusive = true }
                                    }
                                }
                            }
                        }
                    }
                    LaunchedEffect(active, keyApproved) {
                        val approved = keyApproved
                        if (active && approved != null && nav.currentBackStackEntry === entry && eligible() && originCurrent(wbReplaceId) && app.sshEnv.keys.matches(approved.second)) {
                            keyApproved = null
                            begin(approved.first, vaultAuth(approved.second, approved.first, false), approved.third)
                        }
                    }
                    SshLoginDialog(
                        target = target.title, initial = startingLogin,
                        hasRememberedPassword = { user -> (target.copy(title = "") to user.trim()) !in wbRefused && available[user] == true },
                        onConnect = { _, _, _, _ -> },
                        onDismiss = { nav.popBackStack() },
                        confirmLabel = stringResource(R.string.wb_sign_in),
                        wb = WbLoginDialog(
                            busy = busy,
                            onUserChanged = { user -> scope.launch {
                                val (exists, hasKey) = withContext(Dispatchers.IO) { saved.hasPassword(user) to (saved.key(user) != null) }
                                available = available + (user to exists)
                                savedKeys = savedKeys + (user to hasKey)
                            } },
                            hasPasswordToForget = { user -> available[user] == true },
                            hasKeyToForget = { user -> savedKeys[user] == true },
                            onForgetKey = { user -> scope.launch {
                                val failure = withContext(Dispatchers.IO) { runCatching { saved.forgetKey(user) }.exceptionOrNull() }
                                if (failure != null) app.notice(app.getString(R.string.wb_forget_failed), NoticeKind.WARN)
                                else savedKeys = savedKeys + (user to false)
                            } },
                            onForgetPassword = { user -> scope.launch {
                                val failure = withContext(Dispatchers.IO) { runCatching { saved.forgetPassword(user) }.exceptionOrNull() }
                                if (failure != null) app.notice(app.getString(R.string.wb_forget_failed), NoticeKind.WARN)
                                else available = available + (user to false)
                            } },
                            onConnect = ::begin,
                            keys = vaultChoices,
                            onKeyMode = { scope.launch { vaultChoices = withContext(Dispatchers.IO) { app.sshEnv.keys.choices(app.sshEnv.keyComment()) } } },
                            onKey = { user, choice, rememberKey ->
                                if (activity == null || !ru.adsrv.frpjump.lock.AppLock.hasScreenLock(activity)) {
                                    app.notice(app.getString(R.string.wb_key_screen_lock_required), NoticeKind.WARN)
                                } else {
                                    val keyName = app.getString(if (choice.slot == ru.adsrv.frpjump.ssh.SshKeySlot.PHONE) R.string.phone_key else R.string.imported_key) + " · " + ru.adsrv.frpjump.ui.settings.keySummary(choice.publicLine).orEmpty()
                                    app.lock.authenticate(activity, app.getString(R.string.wb_key_identity_title), app.getString(R.string.wb_key_identity_subtitle, keyName, target.title)) { result ->
                                        if (result == ru.adsrv.frpjump.lock.AuthResult.Success && entry.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) && nav.currentBackStackEntry === entry && eligible() && originCurrent(wbReplaceId) && app.sshEnv.keys.matches(choice))
                                            keyApproved = Triple(user, choice, rememberKey)
                                    }
                                }
                            },
                        ),
                    )
                }
            }
        }
        composable(Routes.WB_WEB) { entry ->
            val target = wbWebTarget
            if (target == null) LaunchedEffect(Unit) { nav.popBackStack() }
            else {
                val coroutine = rememberCoroutineScope()
                val profileState by app.profiles.state.collectAsStateWithLifecycle()
                val openedRuntime = remember(entry) { app.profiles.runtime(target.profile) }
                val catalogView = openedRuntime?.cloud?.view
                val fallbackView = remember { kotlinx.coroutines.flow.MutableStateFlow(ru.adsrv.frpjump.wbcloud.WbCatalogView()) }
                val cloudView by (catalogView ?: fallbackView).collectAsStateWithLifecycle()
                val item = target.savedItem
                val accessLost = target.kind == WbWebKind.GRAFANA && (openedRuntime == null ||
                    profileState.runtimes[target.profile] !== openedRuntime || cloudView.reauthentication ||
                    item == null || cloudView.organizations.orEmpty().none { it.id == item.organization })
                val currentEntry by nav.currentBackStackEntryAsState()
                LaunchedEffect(accessLost, currentEntry) {
                    if (accessLost && currentEntry === entry) nav.popBackStack()
                }
                val latestTarget by androidx.compose.runtime.rememberUpdatedState(target)
                var retryJob by remember(entry) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
                val active = remember(entry) { java.util.concurrent.atomic.AtomicBoolean(entry.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) }
                DisposableEffect(entry) {
                    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) active.set(true)
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { active.set(false); retryJob?.cancel() }
                    }
                    entry.lifecycle.addObserver(observer)
                    onDispose { active.set(false); retryJob?.cancel(); entry.lifecycle.removeObserver(observer); if (wbWebTarget === latestTarget) wbWebTarget = null }
                }
                val retry: () -> Unit = retry@{
                    val item = target.savedItem ?: return@retry
                    val runtime = app.profiles.runtime(target.profile) ?: return@retry
                    val catalog = runtime.cloud ?: return@retry
                    val store = runtime.wbSavedTunnels ?: return@retry
                    if (retryJob?.isActive == true) return@retry
                    fun owner(): Boolean = active.get() && wbWebTarget === target &&
                        app.profiles.runtime(target.profile) === runtime && !catalog.view.value.reauthentication &&
                        store.items.value.any { it.identityKey == item.identityKey } && ru.adsrv.frpjump.ui.connections.wbSavedUndoKey(target.profile, item) !in app.pendingUndo.hidden.value
                    if (!owner()) return@retry
                    retryJob = coroutine.launch {
                        try {
                            val result = catalog.openTarget(target.profile, item, ::owner)
                            if (owner() && result is WbOpenedTarget.Web) wbWebTarget = result.target
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { if (owner()) app.notice(app.getString(R.string.wb_web_failed), NoticeKind.WARN) }
                    }
                }
                if (!accessLost) key(target) {
                    WebScreen(target.profile, target.serial, 0, 443, true, onBack = { nav.popBackStack() }, cloud = target, retryCloud = retry,
                        clearCloudOnDispose = { wbWebTarget == null || wbWebTarget === target })
                }
            }
        }
        composable(Routes.WEB) { entry ->
            WebScreen(
                profile = entry.arguments?.getString("profile").orEmpty(),
                device = entry.arguments?.getString("name").orEmpty(),
                localPort = entry.arguments?.getString("port")?.toIntOrNull() ?: 0,
                targetPort = entry.arguments?.getString("target")?.toIntOrNull() ?: 0,
                https = entry.arguments?.getString("https") == "true",
                onBack = { nav.popBackStack() },
            )
        }
        assistantRoutes(nav, app)
        composable(Routes.SETTINGS) {
            TakeUpdateAnnouncement()
            SettingsScreen(
                vm = viewModel { SettingsViewModel(app) },
                onBack = { nav.popBackStack() },
                onAssistant = { nav.navigate(Routes.ASSISTANT_SETTINGS) { launchSingleTop = true } },
                onProfiles = { nav.navigate(Routes.PROFILES) },
            )
        }
    }
}

/** The chat and its provider screen: reached from Settings, the bottom navigation and the terminal menu alike. */
internal fun NavGraphBuilder.assistantRoutes(nav: NavHostController, app: FrpJumpApp) {
    composable(Routes.CHAT) { entry ->
        val vm = viewModel { ru.adsrv.frpjump.ui.settings.AssistantChatViewModel(app) }
        // Back from a saved state (the bottom bar keeps the popped entry's model): take the conversation again. When the entry is destroyed
        // for good, or saved and popped, the screen lets go; a configuration change keeps its hold (the same model comes straight back).
        val activity = LocalContext.current.findActivity()
        // Shown means this route is RESUMED (top of the stack, the activity resumed); the lock is added by the app.
        androidx.compose.runtime.DisposableEffect(entry) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, _ -> app.assistantChatResumed.value = entry.lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED }
            entry.lifecycle.addObserver(observer)
            onDispose { entry.lifecycle.removeObserver(observer); app.assistantChatResumed.value = false }
        }
        remember(entry) {
            vm.screenBack()
            androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_DESTROY && activity?.isChangingConfigurations != true) vm.screenGone()
            }.also(entry.lifecycle::addObserver)
        }
        ru.adsrv.frpjump.ui.settings.AssistantChatScreen(vm, onBack = { nav.popBackStack() }, onSetup = {
            // Off: the assistant's own settings screen (the master switch is there), over Settings.
            if (!app.settings.assistantAvailability.enabled) {
                if (!nav.popBackStack(Routes.ASSISTANT_SETTINGS, inclusive = false)) {
                    nav.popBackStack()
                    nav.openSettings()
                    nav.navigate(Routes.ASSISTANT_SETTINGS) { launchSingleTop = true }
                }
            }
            else nav.navigate(Routes.PROVIDER)
        }, onOpenTerminal = { nav.navigate(Routes.terminal(it)) }, onTerminalReference = { ref ->
            val session = app.ssh.ownerTabs.value.firstOrNull { it.assistantReference == ref }
                ?: app.ssh.allNow().firstOrNull { it.assistantReference == ref && it.state.value == SshState.Open &&
                    !app.lock.locked.value && !sessionHidden(app.pendingUndo.hidden.value, SessionKind.TERMINAL, it.id, TunnelRef(it.profile, it.device, it.port)) }
                    ?.let { app.ssh.show(it.id) }
            if (session != null && app.terminalReferenceAllowed(session, ref)) {
                nav.navigate(Routes.terminalReference(session.id, ref))
            } else {
                app.notice(app.getString(R.string.terminal_not_open), NoticeKind.WARN)
            }
        }, onTunnelReference = { nav.navigate(Routes.assistantTunnel(it)) })
    }
    composable(Routes.ASSISTANT_TUNNEL) { entry ->
        val args = requireNotNull(entry.arguments)
        val target = TunnelReference(
            args.getString("profile").orEmpty(),
            args.getString("connection").orEmpty(),
            args.getString("device").orEmpty(),
            args.getString("port")?.toIntOrNull() ?: 0,
            args.getString("kind").orEmpty(),
            args.getString("https").toBoolean(),
        )
        val open: (String) -> Unit = { route ->
            nav.navigate(route) { popUpTo(entry.destination.id) { inclusive = true } }
        }
        ReferencedTunnelScreen(
            vm = viewModel { ConnectionsViewModel(app) },
            target = target,
            onBack = { nav.popBackStack() },
            onUnavailable = {
                nav.popBackStack()
                app.notice(app.getString(R.string.chat_tunnel_unavailable), NoticeKind.WARN)
            },
            onOpenWeb = { open(webRoute(it)) },
            onOpenTerminal = { open(Routes.terminal(it)) },
            onOpenFiles = { open(Routes.files(it)) },
            onOpenMqtt = { open(Routes.mqtt(it)) },
        )
    }
    composable(Routes.PROVIDER) { entry ->
        // Shares Settings' model while Settings is on the back stack; the chat can be opened from anywhere else, then it has its own.
        val owner = remember(entry) { runCatching { nav.getBackStackEntry(Routes.SETTINGS) }.getOrDefault(entry) }
        val vm = viewModel<SettingsViewModel>(owner) { SettingsViewModel(app) }
        // Recovery re-reads metadata, never unseals the credential or starts provider traffic.
        LaunchedEffect(Unit) { vm.reloadAssistantProvider().join() }
        val provider by vm.assistantProvider.collectAsStateWithLifecycle()
        val appSettings by vm.settings.collectAsStateWithLifecycle()
        ru.adsrv.frpjump.ui.settings.AssistantProviderScreen(provider, appSettings.assistantLimits, vm::setAssistantLimits,
            onSave = { draft, done -> vm.saveAssistantProvider(draft, done); Unit },
            onModels = vm::assistantModels, onReload = { vm.reloadAssistantProvider() },
            onBack = { nav.popBackStack() })
    }
    composable(Routes.ASSISTANT_SETTINGS) { entry ->
        // Shares Settings' model while Settings is on the back stack (as the provider screen does); else its own.
        val owner = remember(entry) { runCatching { nav.getBackStackEntry(Routes.SETTINGS) }.getOrDefault(entry) }
        val vm = viewModel<SettingsViewModel>(owner) { SettingsViewModel(app) }
        ru.adsrv.frpjump.ui.settings.AssistantSettingsScreen(vm, onBack = { nav.popBackStack() }, onChat = { nav.openAssistant() })
    }
}

/**
 * Opens the chat over the current screen, so Back returns to it. There is only ever one chat entry (one conversation on one history file
 * and one run slot): when the chat is already on the back stack, the screens above it are popped to reach it and its conversation goes on
 * untouched. (A Send does not depend on this: it outlives the screen, see [ru.adsrv.frpjump.assistant.AssistantChatOwner].)
 */
internal fun NavHostController.openAssistant() {
    val open = runCatching { getBackStackEntry(Routes.CHAT) }.isSuccess
    if (open) popBackStack(Routes.CHAT, inclusive = false) else navigate(Routes.CHAT) { launchSingleTop = true }
}

internal fun NavHostController.askAttachments(app: FrpJumpApp, items: List<ru.adsrv.frpjump.assistant.chat.ChatAttachment>): Boolean {
    if (!app.assistantChatOwner.attachAll(items)) {
        app.notice(app.getString(if (app.settings.assistantAvailability.enabled) R.string.chat_attachment_limit else R.string.chat_disabled), NoticeKind.WARN)
        return false
    }
    openAssistant()
    return true
}

internal fun NavHostController.askAttachment(app: FrpJumpApp, item: ru.adsrv.frpjump.assistant.chat.ChatAttachment): Boolean =
    askAttachments(app, listOf(item))

/** Whether Settings > LLM assistant is on, followed live. */
@Composable
internal fun assistantEnabledNow(app: FrpJumpApp): Boolean {
    val enabled = remember { app.settings.settings.map { it.assistantEnabled }.distinctUntilChanged() }
    return enabled.collectAsStateWithLifecycle(remember { app.settings.settings.value.assistantEnabled }).value
}

/** A tab's screen above the bottom navigation; the screen keeps its own status bar padding. */
@Composable
internal fun TabFrame(selected: Tab, nav: NavHostController, content: @Composable () -> Unit) {
    val snackbars = remember { SnackbarHostState() }
    UpdateAnnouncement(snackbars) { nav.openSettings() }
    val app = LocalContext.current.applicationContext as FrpJumpApp
    val assistant = assistantEnabledNow(app)
    val activity by app.assistantActivity.collectAsStateWithLifecycle()
    Scaffold(
        bottomBar = { BottomNav(selected, onAssistant = if (assistant) ({ nav.openAssistant() }) else null, assistantActivity = activity) { if (it != selected || it == Tab.CONNECTIONS) nav.goToTab(it) } },
        snackbarHost = { SnackbarHost(snackbars) },
        containerColor = AppTheme.colors.ground,
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
        ) { content() }
    }
}

/**
 * A newer release, once per version: a snackbar whose "Show" leads to
 * Settings, where the version row offers it. On Settings itself the row
 * says it already ([TakeUpdateAnnouncement]).
 */
@Composable
private fun UpdateAnnouncement(snackbars: SnackbarHostState, onShow: () -> Unit) {
    val updater = (LocalContext.current.applicationContext as FrpJumpApp).updater
    val update by updater.state.collectAsStateWithLifecycle()
    // Taken from the updater at once (told once, whether or not the owner looks), then shown.
    var shown by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(update.announce) {
        val version = update.announce ?: return@LaunchedEffect
        updater.announced()
        shown = version
    }
    val text = shown?.let { stringResource(R.string.update_snackbar, it) }
    val action = stringResource(R.string.update_snackbar_show)
    LaunchedEffect(text) {
        if (text == null) return@LaunchedEffect
        if (snackbars.showSnackbar(text, actionLabel = action, withDismissAction = true) == SnackbarResult.ActionPerformed) onShow()
        shown = null
    }
}

/** Settings is the shown screen: an announcement arriving now is taken and not shown later, the version row says it already. */
@Composable
private fun TakeUpdateAnnouncement() {
    val updater = (LocalContext.current.applicationContext as FrpJumpApp).updater
    val update by updater.state.collectAsStateWithLifecycle()
    LaunchedEffect(update.announce) { if (update.announce != null) updater.announced() }
}

internal const val TUNNEL_SCOPE = "tunnel_scope"
private fun NavHostController.requestTunnelScope(scope: ArrayList<String>) {
    getBackStackEntry(Routes.CONNECTIONS).savedStateHandle[TUNNEL_SCOPE] = scope
}

/** Opens the shared Tunnels tab for exactly the device in the rendered profile. */
internal fun NavHostController.openDeviceTunnels(profile: String, device: String) {
    goToTab(Tab.CONNECTIONS)
    requestTunnelScope(arrayListOf(profile, device))
}

/** Switches tabs: one entry per tab on top of Devices, each keeping its state; Back leads to Devices. */
internal fun NavHostController.goToTab(tab: Tab) {
    navigate(Routes.of(tab)) {
        popUpTo(Routes.DEVICES) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
    if (tab == Tab.CONNECTIONS) requestTunnelScope(arrayListOf())
}

internal fun notificationRouteAllowed(route: String?) = route != null && route !in setOf(Routes.ENROLL, Routes.REMOVED, Routes.STORAGE)

/** Remembers only actual main destinations, including a return through Back. */
internal class MainTabMemory(private val preferences: SharedPreferences) {
    private var starting = false
    private val ready = MutableStateFlow(false)

    fun destination(route: String?) {
        if (starting || route == null || route == Routes.LOADING) return
        if (Tab.entries.any { Routes.of(it) == route }) preferences.edit().putString("tab", route).apply()
        ready.value = true
    }

    suspend fun awaitDestination(nav: NavHostController): String? {
        ready.first { it }
        return nav.currentDestination?.route
    }

    fun start(nav: NavHostController, profileRoute: String) {
        val saved = preferences.all["tab"] as? String
        val tab = Tab.entries.firstOrNull { Routes.of(it) == saved } ?: Tab.DEVICES
        starting = true
        try {
            nav.replaceAll(profileRoute)
            if (profileRoute == Routes.DEVICES && tab != Tab.DEVICES) {
                nav.goToTab(tab)
            }
        } finally {
            starting = false
        }
        destination(nav.currentDestination?.route)
    }

}

@Composable
internal fun RememberMainTab(nav: NavHostController, tabs: MainTabMemory) {
    DisposableEffect(nav, tabs) {
        val listener = androidx.navigation.NavController.OnDestinationChangedListener { _, destination, _ ->
            tabs.destination(destination.route)
        }
        nav.addOnDestinationChangedListener(listener)
        onDispose { nav.removeOnDestinationChangedListener(listener) }
    }
}

/** The web view of [row]'s tunnel. */
private fun webRoute(row: ConnectionRow): String {
    val c = row.connection
    return Routes.web(row.profile, c.device, row.tunnel?.localPort ?: 0, c.port, c.https)
}

/**
 * The profile list over the current screen. After a switch or a forget
 * the app goes where the new current profile says, unless it is there
 * already: the device list follows the current profile by itself.
 */
@Composable
private fun ProfileListSheet(vm: ProfilesViewModel, nav: NavHostController, app: FrpJumpApp, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val reroute: () -> Unit = {
        scope.launch {
            val route = routeFor(app)
            if (nav.currentDestination?.route != route) nav.replaceAll(route)
        }
    }
    ProfilesSheet(
        vm = vm,
        onDismiss = onDismiss,
        onSwitched = reroute,
        onAdd = { nav.navigate(Routes.ADD_PROFILE) },
        onEdit = { nav.navigate(Routes.profile(it)) },
        onForgotten = reroute,
    )
}

/**
 * Where the app opens: the current profile's devices, enrollment without
 * one, the "removed" screen when its server deleted it. Waits for the
 * profiles to load.
 */
private suspend fun routeFor(app: FrpJumpApp): String = profileRoute(app.profiles)

/** Shared with lifecycle tests: a durable but unstarted connection is not a request to enroll again. */
internal suspend fun profileRoute(profiles: ru.adsrv.frpjump.profiles.Profiles): String = withContext(Dispatchers.IO) {
    if (!profiles.load()) return@withContext Routes.STORAGE
    val saved = profiles.state.value.index.currentProfile
    if (saved?.provider == "wb_cloud") return@withContext if (profiles.runtime(saved.id) != null) Routes.DEVICES else Routes.STORAGE
    if (saved?.activationPending == true && profiles.runtime(saved.id) == null) {
        return@withContext if (profiles.savedCredentials(saved.id)?.state() is StoredEnrollment.NotEnrolled) Routes.ENROLL else Routes.STORAGE
    }
    if (profiles.current?.session?.removed?.value == true) return@withContext Routes.REMOVED
    when (profiles.current?.store?.state() ?: StoredEnrollment.NotEnrolled) {
        is StoredEnrollment.Enrolled -> Routes.DEVICES
        StoredEnrollment.NotEnrolled -> Routes.ENROLL
        is StoredEnrollment.Unavailable -> Routes.STORAGE
    }
}

/** Go to [route] with nothing to go back to. */
private fun NavHostController.replaceAll(route: String) = navigate(route) {
    popUpTo(graph.id) { inclusive = true }
}
