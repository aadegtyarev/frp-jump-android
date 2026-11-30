package ru.adsrv.frpjump.ui.connections

import kotlinx.coroutines.CancellationException
import ru.adsrv.frpjump.assistant.AssistantToolId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.adsrv.frpjump.FrpJumpApp
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.agent.TunnelReference
import ru.adsrv.frpjump.connections.connectionRows
import ru.adsrv.frpjump.locale.Texts
import ru.adsrv.frpjump.connections.Connection
import ru.adsrv.frpjump.connections.ConnectionSaveResult
import ru.adsrv.frpjump.connections.saveConnectionWithReservations
import ru.adsrv.frpjump.connections.ConnectionRow
import ru.adsrv.frpjump.connections.asMqtt
import ru.adsrv.frpjump.connections.HeldPort
import ru.adsrv.frpjump.connections.LocalPortContext
import ru.adsrv.frpjump.connections.disconnectsAfterDelete
import ru.adsrv.frpjump.connections.lastOnItsTunnel
import ru.adsrv.frpjump.connections.PinRefused
import ru.adsrv.frpjump.connections.localPortProblemWords
import ru.adsrv.frpjump.connections.pinProblemOnSave
import ru.adsrv.frpjump.connections.pinToRelease
import ru.adsrv.frpjump.connections.portPins
import ru.adsrv.frpjump.files.FilesTarget
import ru.adsrv.frpjump.notices.NoticeKind
import ru.adsrv.frpjump.ports.PortKind
import ru.adsrv.frpjump.profiles.ProfileRuntime
import ru.adsrv.frpjump.ports.localPortKey
import ru.adsrv.frpjump.ports.profilePortKey
import ru.adsrv.frpjump.ports.profilePortPrefix
import ru.adsrv.frpjump.ports.releasePin
import ru.adsrv.frpjump.ports.reservePins
import ru.adsrv.frpjump.ssh.KeyInstallTarget
import ru.adsrv.frpjump.ssh.KeyInstaller
import ru.adsrv.frpjump.ssh.LoginRefusal
import ru.adsrv.frpjump.ssh.SshAuthMethod
import ru.adsrv.frpjump.ssh.SshLogin
import ru.adsrv.frpjump.ssh.toAuth
import ru.adsrv.frpjump.ssh.offersSavedPassword
import ru.adsrv.frpjump.tunnel.SessionOn
import ru.adsrv.frpjump.tunnel.TunnelRef
import ru.adsrv.frpjump.ui.ssh.KeyLoginFlow
import ru.adsrv.frpjump.undo.PendingUndo
import ru.adsrv.frpjump.undo.TunnelDisconnects
import ru.adsrv.frpjump.restore.restoringProfiles
import ru.adsrv.frpjump.ops.OpResult
import ru.adsrv.frpjump.ops.tunnel.TunnelUp
import ru.adsrv.frpjump.ops.tunnel.TunnelUpHost
import ru.adsrv.frpjump.ops.tunnel.TunnelUpInput
import ru.adsrv.frpjump.ops.tunnel.TunnelUpTunnels
import ru.adsrv.frpjump.ops.DirectRefusal
import ru.adsrv.frpjump.ops.direct.DirectChoiceInput
import ru.adsrv.frpjump.ops.direct.DirectKeep
import ru.adsrv.frpjump.ops.direct.DirectRetry
import ru.adsrv.frpjump.ops.tunnel.TunnelConnect
import ru.adsrv.frpjump.ops.tunnel.TunnelConnectHost
import ru.adsrv.frpjump.ops.tunnel.TunnelConnectInput
import ru.adsrv.frpjump.ops.tunnel.TunnelConnectTunnels
import ru.adsrv.frpjump.ops.tunnel.TunnelDown
import ru.adsrv.frpjump.ops.tunnel.TunnelDownHost
import ru.adsrv.frpjump.ops.tunnel.TunnelDownTarget
import ru.adsrv.frpjump.ui.tunnelActionNotice
import ru.adsrv.frpjump.ui.userText
import ru.adsrv.frpjump.ui.userMessage
import ru.adsrv.frpjump.ui.tunnelNotice
import java.io.IOException

/**
 * What the device card and the Connections tab do with a connection, for
 * any profile: connect, disconnect, save, delete, log in over SSH. Storage
 * runs on the IO dispatcher; [scope] is the screen's view model's.
 */
class ConnectionActions(private val app: FrpJumpApp, private val scope: CoroutineScope) {
    private fun runtime(profile: String) = app.profiles.runtime(profile)?.takeIf { it.cloud == null }

    /**
     * The connections the assistant may act on without a question now (the card's assistant mark and its sheet): per connection, the tools of its "For session"
     * grant, if any, and the persistent "For this connection" permission, if any, with its date and tools.
     */
    val assistantGrants: kotlinx.coroutines.flow.StateFlow<Map<ru.adsrv.frpjump.settings.GrantTarget, AssistantMark>> by lazy {
        kotlinx.coroutines.flow.combine(app.sessionGrants.observeTools(), app.connectionGrants.observeRecords()) { session, remembered -> assistantMarks(session, remembered) }
            .stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, assistantMarks(app.sessionGrants.observeTools().value, app.connectionGrants.currentRecords()))
    }

    /**
     * "Forget": every permission of [row]'s connection at once, the session one and the remembered one. Narrows authority, so it asks nothing. Both stop being
     * USED synchronously on the tap, in memory (the assistant cannot run a call under them even while the record is still being deleted); the remembered record
     * is deleted in the app's scope. If that write fails the permission stays revoked, the delete is retried, and the owner is told.
     */
    fun forgetAssistant(row: ConnectionRow) {
        app.sessionGrants.forgetConnection(row.profile, row.connection.id)
        app.connectionGrants.revoke(row.profile, row.connection.id)
        app.appScope.launch(Dispatchers.IO) {
            try { app.connectionGrants.forget(row.profile, row.connection.id) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { app.notices.show(Texts.get(R.string.connection_assistant_forget_failed), NoticeKind.WARN, long = true) }
        }
    }

    /** "Use key login": in the app's scope, so it finishes when the screen goes. */
    val keyLogin = KeyLoginFlow(KeyInstaller(app.sshEnv, app.ssh), app.appScope)

    /** Starts "Use key login" for [row]'s user, device and port. Main thread. */
    fun startKeyLogin(row: ConnectionRow) {
        val runtime = runtime(row.profile) ?: return
        val c = row.connection
        val target = KeyInstallTarget(row.profile, runtime.hostKeys, c.device, c.port, sshLogin(row).user, runtime.sshLogins, localPort = {
            // The key-login flow reports a missing tunnel by its IOException message.
            val result = tunnelUp(TunnelUpInput(row.profile, c.device, c.port, c.kind))
            (result as? OpResult.Done)?.value ?: throw IOException(result.tunnelNotice())
        })
        keyLogin.start(target)
    }

    /** Brings a tunnel up for the screens: the operation, over this app's tunnels. */
    private val tunnelUp = TunnelUp(waitMs = { app.settings.settings.value.assistantLimits.tunnelWaitSeconds * 1000L }, host = object : TunnelUpHost {
        override fun tunnels(profile: String) = runtime(profile)?.tunnels?.let { manager ->
            object : TunnelUpTunnels {
                override val state get() = manager.state
                override fun connectAsync(device: String, port: Int, kind: PortKind) { manager.connectAsync(device, port, kind) }
                override suspend fun awaitDevice(device: String, port: Int, fresh: Boolean) = manager.awaitDevice(device, port, fresh)
            }
        }
        override fun revive(tunnel: TunnelRef) = app.disconnects.revive(tunnel)
        override suspend fun awaitDisconnected(tunnel: TunnelRef) = app.disconnects.awaitDisconnected(tunnel)
    })

    private val tunnelConnect = TunnelConnect(object : TunnelConnectHost {
        override fun tunnels(profile: String) = runtime(profile)?.tunnels?.let { manager ->
            object : TunnelConnectTunnels {
                override fun connectAsync(device: String, port: Int, kind: PortKind) { manager.connectAsync(device, port, kind) }
            }
        }
        override fun revive(tunnel: TunnelRef) = app.disconnects.revive(tunnel)
        override fun disconnecting(tunnel: TunnelRef) = app.disconnects.disconnecting(tunnel)
        override suspend fun awaitDisconnected(tunnel: TunnelRef) = app.disconnects.awaitDisconnected(tunnel)
    })

    private val tunnelDown = TunnelDown(app.disconnects, object : TunnelDownHost {
        override fun profiles() = app.profiles.state.value.runtimes.keys
        override fun up(profile: String) = runtime(profile)?.tunnels?.state?.value?.tunnels.orEmpty().map { TunnelRef(profile, it.device, it.port) }
        override fun restoring() = restoringProfiles(app.restoreRecord.profiles.value, app.profiles.state.value.runtimes.keys, app.profiles.tunnelsByProfileNow())
        override fun tellAsync(profile: String) { runtime(profile)?.let { r -> app.appScope.launch { r.tunnels.disconnectAll() } } }
        override suspend fun tellAll() { app.profiles.disconnectAll() }
    })

    private val directRetry = DirectRetry(app.directChoices)
    private val directKeep = DirectKeep(app.directChoices)

    /** The local port of [row]'s tunnel, brought up when it is down; null when it does not come up (a notice says why). */
    private suspend fun tunnelPortOrNotice(row: ConnectionRow): Int? {
        val c = row.connection
        val result = try {
            tunnelUp(TunnelUpInput(row.profile, c.device, c.port, c.kind))
        } catch (e: IOException) {
            app.notices.show(e.message ?: Texts.get(R.string.files_tunnel_down), NoticeKind.WARN)
            return null
        }
        (result as? OpResult.Done)?.let { return it.value }
        app.notices.show(result.tunnelNotice() ?: Texts.get(R.string.files_tunnel_down), NoticeKind.WARN)
        return null
    }

    /** The sessions of every tunnel, for the SSH rows' counts of terminals. */
    val sessions: Flow<List<SessionOn>> = app.sessions.through

    /** Connect ([TunnelConnect]): a tunnel whose disconnect waits for Undo is still up, and only stays so. Main thread. */
    fun connect(row: ConnectionRow) {
        val c = row.connection
        asked { tunnelConnect(TunnelConnectInput(row.profile, c.device, c.port, c.kind)) }
    }

    /**
     * Starts [block] in the app's scope without a suspension before its synchronous part, so what an operation does at once (a tunnel
     * going dark, a connect asked) is done when this returns, as it was before the operations. Main thread.
     */
    private fun asked(block: suspend () -> Unit) {
        app.appScope.launch(start = CoroutineStart.UNDISPATCHED) { block() }
    }

    /** Says why an operation of the screens refused, as a notice; says nothing on a clean result. */
    private fun OpResult<Unit>.say() { tunnelActionNotice()?.let { app.notices.show(it, NoticeKind.WARN) } }

    /**
     * A tap on a card that is down: connects as [connect] does and returns
     * the row with its tunnel up, for its main action; null when it does not
     * come up (a notice says why). In the caller's scope, so leaving the
     * screen cancels it and nothing opens. Main thread.
     */
    suspend fun connectedRow(row: ConnectionRow): ConnectionRow? {
        tunnelPortOrNotice(row) ?: return null
        val tunnel = runtime(row.profile)?.tunnels?.state?.value?.tunnels?.firstOrNull { it.key == row.tunnelKey } ?: return null
        return row.copy(tunnel = tunnel, pending = null, error = null)
    }

    /** A tunnel whose disconnect waits for Undo, used again from its row: it stays up ([TunnelDisconnects.revive]). Main thread. */
    private fun revive(profile: String, device: String, port: Int): Boolean = app.disconnects.revive(TunnelRef(profile, device, port))

    /** Disconnect, with Undo ([TunnelDown]): [row]'s tunnel shows down at once. Main thread. */
    fun disconnect(row: ConnectionRow) = asked {
        tunnelDown(TunnelDownTarget.One(TunnelRef(row.profile, row.connection.device, row.connection.port)))
    }

    /** "Retry direct" for [row]'s device: all its tunnels through the server try again, kept no more on this network. */
    fun retryDirect(row: ConnectionRow) {
        app.appScope.launch { directRetry(DirectChoiceInput(row.profile, row.connection.device)) }
    }

    /** "Keep through the server" for [row]'s device on this network; says why when there is no network to tie it to. */
    fun keepThroughServer(row: ConnectionRow) {
        app.appScope.launch {
            val result = directKeep(DirectChoiceInput(row.profile, row.connection.device))
            if (result is OpResult.Refused) app.notices.show((result.reason as DirectRefusal).userText(), NoticeKind.WARN, long = true)
        }
    }

    /**
     * "Disconnect all" ([TunnelDown], [TunnelDownTarget.All]): [onDone] when it was asked: at once when something was up (every
     * tunnel is then dark with Undo), else once every server was told. Main thread.
     */
    fun disconnectAll(onDone: () -> Unit = {}) = asked {
        tunnelDown(TunnelDownTarget.All)
        onDone()
    }

    /** Disconnect exactly the selected tunnels through the common Undo owner. */
    fun disconnectSelected(tunnels: Set<TunnelRef>) = asked { tunnelDown(TunnelDownTarget.Selected(tunnels)).say() }

    /** Every tunnel of [profile] up now (the power button on the Devices tab's bar), with Undo. Main thread. */
    fun disconnectProfile(profile: String) = asked { tunnelDown(TunnelDownTarget.Profile(profile)).say() }

    /** Every tunnel of [profile] to [device] up now (the swipe on its row of the Devices tab, the power button on its card), with Undo. Main thread. */
    fun disconnectDevice(profile: String, device: String) = asked { tunnelDown(TunnelDownTarget.Device(profile, device)).say() }

    /**
     * Saves [connection] in [profile] (new, or [previous] changed in place)
     * and then, with [connectNow], connects it. A change that moves the last
     * connection off a port disconnects that port's tunnel. [onDone] gets
     * null, or what went wrong.
     */
    fun save(profile: String, connection: Connection, previous: Connection?, connectNow: Boolean, onDone: (String?) -> Unit) {
        val runtime = runtime(profile) ?: return onDone(Texts.get(R.string.profile_gone))
        scope.launch {
            val before = runtime.connections.connections.value
            var repairPending = false
            val failure = try {
                val result = withContext(Dispatchers.IO) {
                    saveConnectionWithReservations(
                        runtime.connections, runtime.localPorts, connection,
                        validate = {
                            val now = localPortContext(profile)
                            pinProblemOnSave(profile, connection, now.pins, now.held)?.let { throw PinRefused(it) }
                        },
                        reserve = { ports ->
                            pinToRelease(previous, runtime.connections.connections.value)?.let { (key, pin) ->
                                releasePin(ports, profilePortPrefix(profile) + key, pin)
                            }
                            connection.localPort?.let { pin -> reservePins(ports, mapOf(profilePortKey(profile, connection.device, connection.port) to pin)) }
                        },
                    )
                }
                repairPending = result == ConnectionSaveResult.SAVED_PORT_REPAIR_PENDING
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: PinRefused) {
                localPortProblemWords(e.problem).let { (res, args) -> Texts.get(res, *args.toTypedArray()) }
            } catch (e: Exception) {
                e.userMessage()
            }
            if (failure == null && repairPending) {
                app.notices.show(Texts.get(R.string.connection_saved_port_repair), NoticeKind.WARN, long = true)
            }
            if (failure == null && connectNow) runtime.tunnels.connectAsync(connection.device, connection.port, connection.kind)
            // No question about sessions on the old tunnel: the sheet locks kind and port while
            // that tunnel is up or changing (portLocked), and the device cannot be changed, so a
            // move only ever leaves a tunnel that is down.
            val moved = previous != null && (previous.device != connection.device || previous.port != connection.port)
            if (failure == null && moved && previous != null && lastOnItsTunnel(previous, before)) {
                val key = localPortKey(previous.device, previous.port)
                if (runtime.tunnels.state.value.tunnels.any { it.key == key }) runtime.tunnels.disconnectAsync(previous.device, previous.port)
            }
            onDone(failure)
        }
    }

    /**
     * Puts [row]'s connection in the favourites, or takes it out ([favorite]): the flag is stored with the connection. In the app's scope, so the
     * screen going away does not cancel it; a write that fails says so. Main thread.
     */
    fun setFavorite(row: ConnectionRow, favorite: Boolean) {
        if (!row.saved) return
        val runtime = runtime(row.profile) ?: return
        app.appScope.launch {
            val failure = try {
                withContext(Dispatchers.IO) { runtime.connections.setFavorite(row.connection.id, favorite) }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.userMessage()
            }
            if (failure != null) app.notices.show(Texts.get(R.string.favorite_save_failed, failure), NoticeKind.WARN, long = true)
        }
    }

    /** A local attachment may name only the same saved connection outside its pending deletion. */
    internal fun ownsSaved(row: ConnectionRow): Boolean = row.saved &&
        PendingUndo.connectionKey(row.profile, row.connection.id) !in app.pendingUndo.hidden.value &&
        runtime(row.profile)?.connections?.connections?.value?.any { it.id == row.connection.id && it.withoutFavorite == row.connection.withoutFavorite } == true

    /**
     * Deletes [row]'s connection, with Undo: it leaves the screens at once
     * and is removed when the notice goes ([ru.adsrv.frpjump.undo.PendingUndo]).
     * Main thread.
     */
    fun delete(row: ConnectionRow) {
        if (!row.saved) return
        app.pendingUndo.enqueue(PendingUndo.connectionKey(row.profile, row.connection.id), commit = { commitDelete(row) })
    }

    /**
     * Removes [row]'s connection; its tunnel goes too when no other
     * connection of the profile uses it. In the app's scope: the screen may
     * be gone by now. A failure says why; the row is then shown again.
     */
    private suspend fun commitDelete(row: ConnectionRow) {
        val runtime = runtime(row.profile) ?: return
        // Its explorer session, broker login, MQTT pins, publish memory and plugin settings go with it: first, so a
        // failure leaves the connection itself in place, as the message says.
        app.mqtt.closeConnection(row.profile, row.connection.id)
        val failure = try {
            withContext(Dispatchers.IO) {
                // The assistant's persistent permission for it goes first: a failure leaves the connection in place, never a permission behind.
                app.connectionGrants.forget(row.profile, row.connection.id)
                app.mqtt.changeStored {
                    app.mqttLogins.forget(row.profile, row.connection.id)
                    app.mqttPins.forget(row.profile, row.connection.id)
                    app.mqttPublished.forget(row.profile, row.connection.id)
                    app.mqttPlugins.forget(row.profile, row.connection.id)
                }
                runtime.connections.remove(row.connection.id)
                // Its pin, unless another connection to that device and port still has it, is free again.
                pinToRelease(row.connection, runtime.connections.connections.value)?.let { (key, pin) ->
                    runtime.localPorts.update { ports -> releasePin(ports, profilePortPrefix(row.profile) + key, pin) }
                }
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.userMessage()
        }
        if (failure != null) {
            app.notices.show(Texts.get(R.string.delete_failed, failure), NoticeKind.WARN, long = true)
            return
        }
        // As the list and the tunnel are now: of several deletes on one tunnel, the last one disconnects it.
        val key = localPortKey(row.connection.device, row.connection.port)
        val up = runtime.tunnels.state.value.tunnels.any { it.key == key }
        // Its Undo is gone already: at once, not with another one.
        if (disconnectsAfterDelete(row.connection, runtime.connections.connections.value, up)) runtime.tunnels.disconnectAsync(row.connection.device, row.connection.port)
    }

    /**
     * What a pinned local port of [profile] is checked against: the pins of
     * every profile's connections and the local ports of the tunnels up now.
     * Main thread.
     */
    fun localPortContext(profile: String): LocalPortContext = localPortContext(profile, app.profiles.state.value.runtimes.values)

    /** [localPortContext] as it changes: the sheet's check follows tunnels coming up and pins saved elsewhere. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun localPortContexts(profile: String): Flow<LocalPortContext> = app.profiles.state.flatMapLatest { state ->
        val runtimes = state.runtimes.values
        if (runtimes.isEmpty()) {
            flowOf(LocalPortContext(profile))
        } else {
            combine(runtimes.flatMap { listOf(it.connections.connections, it.tunnels.state) }) { localPortContext(profile, runtimes) }
        }
    }

    private fun localPortContext(profile: String, runtimes: Collection<ProfileRuntime>): LocalPortContext {
        return LocalPortContext(
            profile = profile,
            pins = runtimes.flatMap { r -> portPins(r.id, r.connections.connections.value) },
            held = runtimes.flatMap { r -> r.tunnels.state.value.tunnels.map { HeldPort(r.id, it.device, it.port, it.localPort) } },
        )
    }

    /** The login dialog's start: the connection's user, the method used last on this port. */
    fun sshLogin(row: ConnectionRow): SshLogin {
        val c = row.connection
        val last = runtime(row.profile)?.sshLogins?.get(c.device, c.port) ?: SshLogin()
        return last.copy(user = c.sshUser)
    }

    /**
     * Only whether one is kept and worth offering: the password itself is
     * unsealed by the session, off the main thread. Not one just refused
     * (or unreadable) for that user, see [offersSavedPassword].
     */
    fun hasRememberedPassword(row: ConnectionRow, user: String): Boolean {
        return offersSavedPassword(refusalOf(row, user), user.trim(), user) {
            app.sshPasswords.has(row.profile, row.connection.device, row.connection.port, user.trim())
        }
    }

    /** Why the last login as [user] to [row]'s device and port was refused, if it was (terminal or files). */
    private fun refusalOf(row: ConnectionRow, user: String): LoginRefusal? =
        app.sshEnv.refusals.get(row.profile, row.connection.device, row.connection.port, user.trim())

    /**
     * The remembered login of [row] when it can be used without the dialog
     * (see [ru.adsrv.frpjump.ssh.SshTargets.directLogin]); null when the dialog must ask. Main thread.
     */
    fun loginAtOnce(row: ConnectionRow): SshLogin? {
        val c = row.connection
        return app.sshTargets.directLogin(row.profile, c.device, c.port, c.sshUser)
    }

    internal fun referencedRow(target: TunnelReference): ConnectionRow? {
        val current = runtime(target.profileId) ?: return null
        val hidden = app.pendingUndo.hidden.value
        val tunnels = current.tunnels.state.value.withoutDark(PendingUndo.darkTunnels(hidden, target.profileId))
        return connectionRows(
            target.profileId, current.connections.connections.value, tunnels,
            target.device, PendingUndo.connectionIds(hidden, target.profileId),
        )
            .firstOrNull(target::matches)
    }

    /** Resolve a delayed picker action from the current tunnel owner, never its old local port. */
    fun currentTerminalRow(row: ConnectionRow): ConnectionRow? {
        val c = row.connection
        if (PendingUndo.tunnelKey(row.profile, c.device, c.port) in app.pendingUndo.hidden.value) return null
        val tunnel = runtime(row.profile)?.tunnels?.state?.value?.tunnels?.firstOrNull { it.device == c.device && it.port == c.port } ?: return null
        return row.copy(tunnel = tunnel)
    }

    /** Visible terminal tabs for the exact tunnel, including ended tabs for reconnect. */
    fun terminalChoices(row: ConnectionRow): List<ru.adsrv.frpjump.ssh.SshSession> {
        val c = row.connection
        val tunnel = TunnelRef(row.profile, c.device, c.port)
        return matchingTerminalSessions(app.ssh.sessions.value, tunnel, app.pendingUndo.hidden.value,
            tunnelOf = { TunnelRef(it.profile, it.device, it.port) }, idOf = { it.id })
    }

    /**
     * Remembers the method for this port and opens a session to [row]'s
     * tunnel; returns its id, or null when the profile is gone. An empty
     * password means "the remembered one". Main thread.
     */
    fun openSsh(row: ConnectionRow, user: String, method: SshAuthMethod, password: String, remember: Boolean): Int? =
        currentTerminalRow(row)?.tunnel?.localPort?.let { openSshAt(row, it, user, method, password, remember) }

    /**
     * As [openSsh], also with the tunnel down ("Change login" from "⋮"): it
     * is brought up first, then [onOpened] gets the session; a tunnel that
     * does not come up says why. Main thread.
     */
    fun openSshWhenUp(row: ConnectionRow, user: String, method: SshAuthMethod, password: String, remember: Boolean, onOpened: (Int) -> Unit) {
        if (row.tunnel != null) {
            val current = currentTerminalRow(row)
            if (current == null) app.notices.show(Texts.get(R.string.files_tunnel_down), NoticeKind.WARN)
            else current.tunnel?.localPort?.let { port -> openSshAt(current, port, user, method, password, remember)?.let(onOpened) }
            return
        }
        scope.launch {
            tunnelPortOrNotice(row) ?: return@launch
            val current = currentTerminalRow(row)
            if (current == null) app.notices.show(Texts.get(R.string.files_tunnel_down), NoticeKind.WARN)
            else current.tunnel?.localPort?.let { port -> openSshAt(current, port, user, method, password, remember)?.let(onOpened) }
        }
    }

    private fun openSshAt(row: ConnectionRow, localPort: Int, user: String, method: SshAuthMethod, password: String, remember: Boolean): Int? {
        val runtime = runtime(row.profile) ?: return null
        val c = row.connection
        val login = SshLogin(user.trim().ifEmpty { SshLogin.DEFAULT_USER }, method)
        scope.launch(Dispatchers.IO) { runtime.sshLogins.remember(c.device, c.port, login) }
        val auth = method.toAuth(password, remember)
        return app.ssh.open(row.profile, runtime.hostKeys, c.device, c.port, localPort, login.user, auth).id
    }

    /**
     * The explorer session of [row]'s connection: the one open ("MQTT"
     * returns to it), else a new one through its tunnel, which must be up;
     * null when it is not, or the profile is gone. Main thread.
     */
    fun openMqtt(row: ConnectionRow): Int? {
        val c = row.connection
        revive(row.profile, c.device, c.port)
        // Going down with its tunnel: [openMqttWhenUp] waits for it and opens a new one.
        if (app.disconnects.disconnecting(TunnelRef(row.profile, c.device, c.port))) return null
        app.mqtt.find(row.profile, c.id)?.let { return it.id }
        val localPort = row.tunnel?.localPort ?: return null
        if (runtime(row.profile) == null) return null
        return app.mqtt.open(row.profile, c.id, c.device, c.port, localPort).id
    }

    /**
     * As [openMqtt], also with the tunnel down: it is brought up first, then
     * [onOpened] gets the session; a tunnel that does not come up says why.
     * Main thread.
     */
    fun openMqttWhenUp(row: ConnectionRow, onOpened: (Int) -> Unit) {
        openMqtt(row)?.let { return onOpened(it) }
        scope.launch {
            val localPort = tunnelPortOrNotice(row) ?: return@launch
            val c = row.connection
            onOpened(app.mqtt.find(row.profile, c.id)?.id ?: app.mqtt.open(row.profile, c.id, c.device, c.port, localPort).id)
        }
    }

    /**
     * "Open as MQTT" of a TCP connection: saved as the MQTT kind under the
     * same id (allowed with the tunnel up: the wire protocol stays `tcp`),
     * then its explorer opens as [openMqttWhenUp] does. A save that fails
     * says why and opens nothing. Main thread.
     */
    fun openAsMqtt(row: ConnectionRow, onOpened: (Int) -> Unit) {
        val mqtt = row.connection.asMqtt()
        save(row.profile, mqtt, previous = row.connection, connectNow = false) { failure ->
            if (failure != null) {
                app.notices.show(failure, NoticeKind.WARN)
            } else {
                openMqttWhenUp(row.copy(connection = mqtt), onOpened)
            }
        }
    }

    /** The file session kept on [row]'s tunnel (its screen left while a terminal is open there), for the route; null when none. Main thread. */
    fun keptFiles(row: ConnectionRow): Int? = app.files.kept(TunnelRef(row.profile, row.connection.device, row.connection.port))

    /**
     * Remembers the method for this port and makes a file screen's login
     * for [row]; returns its id for the route, or null when the profile is
     * gone. The tunnel need not be up: the screen waits for it. Main thread.
     */
    fun openFiles(row: ConnectionRow, user: String, method: SshAuthMethod, password: String, remember: Boolean): Int? {
        val runtime = runtime(row.profile) ?: return null
        val c = row.connection
        revive(row.profile, c.device, c.port)
        val login = SshLogin(user.trim().ifEmpty { SshLogin.DEFAULT_USER }, method)
        scope.launch(Dispatchers.IO) { runtime.sshLogins.remember(c.device, c.port, login) }
        val auth = method.toAuth(password, remember)
        // A new password typed: the refusal of the old one says nothing about it.
        if (method == SshAuthMethod.PASSWORD && password.isNotEmpty()) app.sshEnv.refusals.clear(row.profile, c.device, c.port, login.user)
        return app.fileTargets.put(FilesTarget(row.profile, c.device, c.port, login.user, auth))
    }
}

/**
 * What the card's assistant mark says of one connection: the tools of its session grant (null: none) and of the remembered permission, with its date
 * (null: none). The sheet names what each lifetime covers from these sets, never more.
 */
data class AssistantMark(
    val sessionTools: Set<AssistantToolId>?,
    val rememberedAt: Long?,
    val rememberedTools: Set<AssistantToolId> = emptySet(),
) {
    val session: Boolean get() = sessionTools != null
}

/** What a grant covers, in the words of the sheet: the assistant's commands, its typing into tabs, or both. */
enum class GrantCover { COMMANDS, INPUT, BOTH, MQTT, HTTP, HTTP_UPLOAD, HTTP_BOTH }

internal fun coverOf(tools: Set<AssistantToolId>): GrantCover = when {
    AssistantToolId.HTTP_POST in tools && AssistantToolId.HTTP_UPLOAD in tools -> GrantCover.HTTP_BOTH
    AssistantToolId.HTTP_UPLOAD in tools -> GrantCover.HTTP_UPLOAD
    AssistantToolId.HTTP_POST in tools -> GrantCover.HTTP
    AssistantToolId.MQTT_PUBLISH in tools -> GrantCover.MQTT
    AssistantToolId.SSH_COMMAND in tools && AssistantToolId.TERMINAL_INPUT in tools -> GrantCover.BOTH
    tools == setOf(AssistantToolId.TERMINAL_INPUT) -> GrantCover.INPUT
    else -> GrantCover.COMMANDS
}

internal fun assistantMarks(
    session: Map<ru.adsrv.frpjump.settings.GrantTarget, Set<AssistantToolId>>,
    remembered: Map<ru.adsrv.frpjump.settings.GrantTarget, ru.adsrv.frpjump.settings.RememberedGrant>,
): Map<ru.adsrv.frpjump.settings.GrantTarget, AssistantMark> =
    (session.keys + remembered.keys).associateWith { target ->
        val record = remembered[target]
        AssistantMark(session[target], record?.at, record?.tools.orEmpty())
    }

internal fun TunnelReference.matches(row: ConnectionRow): Boolean =
    row.saved && row.profile == profileId && row.connection.let {
        it.id == connectionId && it.device == device && it.port == port && it.kind.name == kind && it.https == https
    }
