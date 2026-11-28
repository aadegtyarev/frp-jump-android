package ru.adsrv.frpjump.tunnel

import ru.adsrv.frpjump.connections.Connection
import ru.adsrv.frpjump.direct.DirectKeptStore
import ru.adsrv.frpjump.connections.ConnectionRow
import ru.adsrv.frpjump.errors.DevicePortNotOpen
import ru.adsrv.frpjump.errors.DomainError
import ru.adsrv.frpjump.errors.ErrorKind
import ru.adsrv.frpjump.errors.ProtocolMismatch
import ru.adsrv.frpjump.api.PROTOCOL_VERSION
import ru.adsrv.frpjump.api.ProtocolMismatchException
import org.junit.Assert.assertNull
import ru.adsrv.frpjump.ui.connections.problemOf
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.api.AgentApi
import ru.adsrv.frpjump.locale.Texts
import ru.adsrv.frpjump.api.ApiException
import ru.adsrv.frpjump.api.NetworkException
import ru.adsrv.frpjump.api.ConnectResponse
import ru.adsrv.frpjump.api.ConsumedGrant
import ru.adsrv.frpjump.api.DesiredStateResponse
import ru.adsrv.frpjump.ports.LocalPortStore
import ru.adsrv.frpjump.ports.PortKind
import ru.adsrv.frpjump.restore.RestoreRecord
import ru.adsrv.frpjump.session.ProfileSession
import ru.adsrv.frpjump.ssh.MemoryStorage
import ru.adsrv.frpjump.store.Credentials
import ru.adsrv.frpjump.store.StoredEnrollment

class TunnelManagerTest {
    private val grant = ConsumedGrant("g1", "secret", "svc", "tcp", "wb", 80)

    private class FakeFrpc : FrpcControl {
        override val states = MutableStateFlow<Map<String, VisitorState>>(emptyMap())
        override var heldPorts: Set<Int> = emptySet()
        @Volatile var running = false
        @Volatile var applies = 0
        @Volatile var wiped = false
        @Volatile var last: FrpcLaunch? = null
        val launches = java.util.Collections.synchronizedList(mutableListOf<FrpcLaunch>())
        @Volatile var expiries = 0
        @Volatile var failApply = false

        override fun apply(launch: FrpcLaunch, ports: Set<Int>) {
            if (failApply) throw IllegalStateException("reload failed")
            running = true
            applies++
            heldPorts = ports
            last = launch
            launches += launch
        }

        override fun expireTrying() {
            expiries++
        }

        override fun stop() {
            running = false
            heldPorts = emptySet()
        }

        override fun wipe() {
            stop()
            wiped = true
        }

        override fun recentLog() = emptyList<String>()

        /** Refusals per grant, as the parser counts them. */
        val refusals = java.util.concurrent.ConcurrentHashMap<String, Int>()

        override fun refusalsOf(grant: String) = refusals[grant] ?: 0

        /** As the parser: a connection with no refusal since ends a wait for the device. */
        @Volatile var readyCalls = 0

        override fun deviceReady(grant: String, refusalsBefore: Int) {
            readyCalls++
            val state = states.value[grant] ?: return
            if (refusalsOf(grant) != refusalsBefore || !(state.waitingForDevice || state.deviceMissing)) return
            states.value = states.value + (grant to VisitorState(TunnelStatus.RELAYED))
        }

        /** The device refuses a connection on [grant]: frpc logs it and the tunnel waits. */
        fun refuse(grant: String) {
            refusals.merge(grant, 1, Int::plus)
            states.value = states.value + (grant to VisitorState(TunnelStatus.RELAYED, waitingForDevice = true))
        }
    }

    /** Local ports connected to by the manager's checks; [onTouch] plays the device. */
    private val touched = java.util.Collections.synchronizedList(mutableListOf<Int>())
    @Volatile private var onTouch: () -> Touch = { Touch.OPEN }

    private inner class FakeApi : AgentApi {
        /** When set, heartbeat waits for it: a poll caught in flight. */
        @Volatile var gate: CompletableDeferred<Unit>? = null
        @Volatile var failure: Exception? = null
        @Volatile var consumed = listOf(grant)
        @Volatile var connectGate: CompletableDeferred<Unit>? = null
        @Volatile var disconnectGate: CompletableDeferred<Unit>? = null
        val connectCalls = java.util.concurrent.atomic.AtomicInteger()
        val disconnectCalls = java.util.concurrent.atomic.AtomicInteger()

        override suspend fun heartbeat(c: Credentials) {
            gate?.await()
            failure?.let { throw it }
        }

        @Volatile var desiredFailure: Exception? = null

        override suspend fun desiredState(c: Credentials): DesiredStateResponse {
            desiredFailure?.let { throw it }
            return DesiredStateResponse("id", "relay", 7000, consumed)
        }

        override suspend fun connect(c: Credentials, deviceName: String, targetPort: Int, protocol: String): ConnectResponse {
            connectCalls.incrementAndGet()
            connectGate?.await()
            failure?.let { throw it }
            return ConnectResponse("g1", deviceName, targetPort, protocol)
        }

        /** The server drops the grant, as it does. */
        override suspend fun disconnect(c: Credentials, deviceName: String, targetPort: Int): Boolean {
            disconnectCalls.incrementAndGet()
            disconnectGate?.await()
            failure?.let { throw it }
            disconnected += "$deviceName:$targetPort"
            consumed = consumed.filterNot { it.exposerDeviceName == deviceName && it.targetPort == targetPort }
            return true
        }

        val disconnected = mutableListOf<String>()
    }

    private fun credentials(token: String) = Credentials("https://s", "id", "phone", token, "cert", "key", "ca", "relay", 7000)

    @Volatile private var stored: StoredEnrollment = StoredEnrollment.Enrolled(credentials("t1"))
    private val session = ProfileSession()
    private val frpc = FakeFrpc()
    private val api = FakeApi()
    private val ports = MemoryStorage()
    private var serviceStarts = 0
    @Volatile private var mode = DirectMode.ON
    private var modeFor: (String) -> DirectMode = { mode }
    private val record = RestoreRecord(MemoryStorage()).apply { load() }
    private val manager = TunnelManager(
        profile = "p1",
        enrollment = { stored },
        api = api,
        session = session,
        localPorts = LocalPortStore(ports),
        runner = frpc,
        startService = { serviceStarts++; true },
        directMode = { modeFor(it) },
        recordTunnels = { record.set("p1", it) },
        pins = { pins },
        pinnedRetryMs = 200,
        touchPort = { touched += it; onTouch() },
        deviceProbeMs = 50,
        missingProbeMs = 500,
        deviceWaitMs = 2_000,
        listenWaitMs = 300,
        refusalSettleMs = 20,
    ).apply { portRange = 47100..47199 }

    @Test fun `allocation reads the global recovery provider before invoking frpc`() = runBlocking {
        val disk = MemoryStorage()
        val runner = FakeFrpc()
        val pinKey = ru.adsrv.frpjump.ports.profilePortKey("A", "off", 22)
        val other = TunnelManager("B", { stored }, api, ProfileSession(), LocalPortStore(disk), runner, { true },
            reservations = { ru.adsrv.frpjump.ports.PortReservations(setOf("A", "B"), mapOf(pinKey to 47100)) },
            touchPort = { Touch.OPEN })
        other.portRange = 47100..47199
        try {
            other.sync()
            assertEquals(1, runner.applies)
            assertEquals(47100, LocalPortStore(disk).load()[pinKey])
            assertFalse(47100 in runner.heldPorts)
            val allocated = runner.heldPorts.single()
            assertTrue(allocated in 47101..47199)
            assertEquals(mapOf(ru.adsrv.frpjump.ports.profilePortKey("B", "wb", 80) to allocated), other.heldReservations)
        } finally { other.close(); manager.close() }
    }

    /** The profile's pinned local ports, as its connections give them. */
    @Volatile private var pins: Map<String, Int> = emptyMap()

    private fun admit(key: String, kind: PendingOp, target: TunnelManager = manager): Any? =
        TunnelManager::class.java.getDeclaredMethod("begin", String::class.java, PendingOp::class.java)
            .apply { isAccessible = true }.invoke(target, key, kind)

    private fun completeOperation(key: String, operation: Any) {
        TunnelManager::class.java.declaredMethods.single { it.name == "end" }
            .apply { isAccessible = true }.invoke(manager, key, operation)
    }

    private fun rowOf(tunnel: Tunnel) = ConnectionRow("p", Connection("c1", tunnel.device, tunnel.port, PortKind.WEB, "c"), saved = true, tunnel = tunnel, pending = null, error = null)

    private fun failOperation(key: String, operation: Any, error: DomainError) {
        TunnelManager::class.java.declaredMethods.single { it.name == "fail" }
            .apply { isAccessible = true }.invoke(manager, key, operation, error)
    }

    @Suppress("UNCHECKED_CAST")
    private fun coreMap(name: String): Map<String, Any> {
        val flow = TunnelManager::class.java.getDeclaredField("core").apply { isAccessible = true }.get(manager) as MutableStateFlow<*>
        val value = flow.value!!
        return value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value) as Map<String, Any>
    }

    @Test fun `completion and error belong to one operation even with the same public kind`() {
        val old = admit("wb:80", PendingOp.CONNECTING)!!
        completeOperation("wb:80", old)
        val current = admit("wb:80", PendingOp.CONNECTING)!!
        failOperation("wb:80", current, DomainError.ServerError("current failure"))
        completeOperation("wb:80", old)
        failOperation("wb:80", old, DomainError.ServerError("stale failure"))
        assertTrue(coreMap("pending")["wb:80"] === current)
        assertEquals(DomainError.ServerError("current failure"), coreMap("errors")["wb:80"])
        completeOperation("wb:80", current)
        assertTrue(coreMap("pending").isEmpty())
        manager.close()
    }

    @Test fun `reset invalidates old completion and error without clearing a new owner`() = runBlocking {
        for (kind in PendingOp.entries) {
            val old = admit("wb:80", kind)!!
            manager.shutdown {}
            val current = admit("wb:80", kind)!!
            completeOperation("wb:80", old)
            failOperation("wb:80", old, DomainError.ServerError("stale failure"))
            assertTrue(coreMap("pending")["wb:80"] === current)
            assertTrue(coreMap("errors").isEmpty())
            completeOperation("wb:80", current)
        }
        manager.close()
    }

    @Test fun `reset without a new owner cannot acquire a late operation error`() = runBlocking {
        val old = admit("wb:80", PendingOp.DISCONNECTING)!!
        manager.shutdown {}
        failOperation("wb:80", old, DomainError.ServerError("stale failure"))
        completeOperation("wb:80", old)
        assertTrue(coreMap("pending").isEmpty())
        assertTrue(coreMap("errors").isEmpty())
        manager.close()
    }

    @Test fun `different keys remain independently owned and project the existing public kinds`() = runBlocking {
        val first = admit("wb:80", PendingOp.CONNECTING)!!
        val other = admit("other:22", PendingOp.DISCONNECTING)!!
        eventually("public pending kinds") {
            manager.state.value.pending == mapOf("wb:80" to PendingOp.CONNECTING, "other:22" to PendingOp.DISCONNECTING)
        }
        completeOperation("wb:80", first)
        assertTrue(coreMap("pending")["other:22"] === other)
        assertEquals(1, coreMap("pending").size)
        completeOperation("other:22", other)
        manager.close()
    }

    @Test fun `different profile managers admit the same tunnel independently`() {
        val other = TunnelManager("p2", { stored }, api, ProfileSession(), LocalPortStore(MemoryStorage()), FakeFrpc(), { true })
        try {
            val first = admit("wb:80", PendingOp.CONNECTING)!!
            val second = admit("wb:80", PendingOp.CONNECTING, other)!!
            assertFalse(first === second)
            assertTrue(coreMap("pending")["wb:80"] === first)
        } finally {
            other.close()
            manager.close()
        }
    }

    @Test fun `CAS in flight before reset cannot admit into an empty new epoch`() = pausedAdmission(reset = true)

    @Test fun `CAS retry after another key changes still admits within the same epoch`() = pausedAdmission(reset = false)

    private fun pausedAdmission(reset: Boolean) = runBlocking {
        val field = TunnelManager::class.java.getDeclaredField("core").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val original = field.get(manager) as MutableStateFlow<Any>
        val reached = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val first = java.util.concurrent.atomic.AtomicBoolean(true)
        field.set(manager, object : MutableStateFlow<Any> by original {
            override fun compareAndSet(expect: Any, update: Any): Boolean {
                if (first.getAndSet(false)) {
                    reached.countDown()
                    check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                }
                return original.compareAndSet(expect, update)
            }
        })
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val result = pool.submit<Any?> { admit("wb:80", PendingOp.CONNECTING) }
            assertTrue(reached.await(5, java.util.concurrent.TimeUnit.SECONDS))
            if (reset) manager.shutdown {} else admit("other:22", PendingOp.DISCONNECTING)
            release.countDown()
            val admitted = result.get(10, java.util.concurrent.TimeUnit.SECONDS)
            if (reset) {
                assertEquals(null, admitted)
                assertTrue(coreMap("pending").isEmpty())
            } else {
                assertTrue(admitted != null)
                assertEquals(setOf("wb:80", "other:22"), coreMap("pending").keys)
            }
        } finally {
            release.countDown()
            pool.shutdownNow()
            manager.close()
        }
    }

    @Test fun `public connect cannot duplicate an in-flight connect`() = assertPendingRequest(true, true)
    @Test fun `public disconnect cannot duplicate an in-flight disconnect`() = assertPendingRequest(false, false)
    @Test fun `public disconnect cannot overtake an in-flight connect`() = assertPendingRequest(true, false)
    @Test fun `public connect cannot overtake an in-flight disconnect`() = assertPendingRequest(false, true)

    private fun assertPendingRequest(firstConnect: Boolean, secondConnect: Boolean) = runBlocking {
        val gate = CompletableDeferred<Unit>()
        api.connectGate = gate
        api.disconnectGate = gate
        val first = async(kotlinx.coroutines.Dispatchers.Default) {
            if (firstConnect) manager.connect("wb", 80, PortKind.WEB) else manager.disconnect("wb", 80)
        }
        try {
            eventually("first API request entered") { api.connectCalls.get() + api.disconnectCalls.get() == 1 }
            withTimeout(2_000) {
                if (secondConnect) manager.connect("wb", 80, PortKind.WEB) else manager.disconnect("wb", 80)
            }
            assertEquals(1, api.connectCalls.get() + api.disconnectCalls.get())
            gate.complete(Unit)
            first.await()
            eventually("owner completed") { manager.state.value.pending.isEmpty() }
        } finally {
            gate.complete(Unit)
            first.cancel()
            manager.close()
        }
    }

    @Test fun `CAS retry admits only one of two connects for the same tunnel`() =
        assertSingleAdmission(PendingOp.CONNECTING, PendingOp.CONNECTING)

    @Test fun `CAS retry admits only one of two disconnects for the same tunnel`() =
        assertSingleAdmission(PendingOp.DISCONNECTING, PendingOp.DISCONNECTING)

    @Test fun `CAS retry admits only one connect versus disconnect for the same tunnel`() =
        assertSingleAdmission(PendingOp.CONNECTING, PendingOp.DISCONNECTING)

    @Test fun `CAS retry admits only one disconnect versus connect for the same tunnel`() =
        assertSingleAdmission(PendingOp.DISCONNECTING, PendingOp.CONNECTING)

    /** Force both contenders to compute their first update from the same state. */
    private fun assertSingleAdmission(first: PendingOp, second: PendingOp) {
        val field = TunnelManager::class.java.getDeclaredField("core").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val original = field.get(manager) as MutableStateFlow<Any>
        val ready = java.util.concurrent.CountDownLatch(2)
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val controlled = object : MutableStateFlow<Any> by original {
            override fun compareAndSet(expect: Any, update: Any): Boolean {
                if (attempts.incrementAndGet() <= 2) {
                    ready.countDown()
                    check(ready.await(5, java.util.concurrent.TimeUnit.SECONDS)) { "Both admission attempts must reach CAS" }
                }
                return original.compareAndSet(expect, update)
            }
        }
        field.set(manager, controlled)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val results = listOf(first, second).map { op ->
                pool.submit<Boolean> { admit("wb:80", op) != null }
            }.map { it.get(10, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals("Only the successful CAS owns admission", 1, results.count { it })
        } finally {
            pool.shutdownNow()
            manager.close()
        }
    }

    // A state not there yet (an empty list, say) is "not yet", not a failure; slow CI runners get time.
    private suspend fun eventually(what: String, check: () -> Boolean) {
        var last: Throwable? = null
        fun holds() = runCatching(check).onFailure { last = it }.getOrDefault(false)
        withTimeoutOrNull(10_000) { while (!holds()) delay(10) }
        if (!holds()) throw AssertionError(what + (last?.let { " (last check threw $it)" } ?: ""), last)
    }

    @Test
    fun `a server newer or older than the app is a typed mismatch with the kind that says which side to update`() = runBlocking {
        for ((server, kind) in listOf(
            PROTOCOL_VERSION + 1 to ErrorKind.PROTOCOL_UPDATE_APP,
            PROTOCOL_VERSION + 4 to ErrorKind.PROTOCOL_UPDATE_APP,
            PROTOCOL_VERSION - 1 to ErrorKind.PROTOCOL_UPDATE_SERVER,
        )) {
            api.desiredFailure = ProtocolMismatchException(server)
            manager.sync()
            eventually("mismatch $server") { manager.state.value.mismatch == ProtocolMismatch(server, PROTOCOL_VERSION) }
            assertEquals(kind, manager.state.value.mismatch!!.kind)
            assertNull("a mismatch is not a sync error", manager.state.value.syncError)
            api.desiredFailure = null
            manager.sync()
            eventually("cleared") { manager.state.value.mismatch == null }
        }
    }

    @Test
    fun `a failed poll keeps the typed error of what failed`() = runBlocking {
        api.failure = NetworkException(NetworkException.Reason.UNREACHABLE, "s", "offline", IOException("offline"))
        manager.sync()
        eventually("unreachable") { manager.state.value.syncError == DomainError.Unreachable("s", "offline") }
        assertEquals(ErrorKind.UNREACHABLE, manager.state.value.syncError!!.kind)
        assertNull(manager.state.value.mismatch)
        api.failure = ApiException(500, "server broke")
        manager.sync()
        eventually("server error") { manager.state.value.syncError == DomainError.ServerError("server broke") }
        api.failure = null
        manager.sync()
        eventually("cleared") { manager.state.value.syncError == null }
    }

    @Test
    fun `a poll that finds no free local port keeps it as a typed error with the range`() = runBlocking {
        manager.portRange = 47150..47151
        ServerSocket().use { first ->
            ServerSocket().use { second ->
                first.bind(InetSocketAddress("127.0.0.1", 47150))
                second.bind(InetSocketAddress("127.0.0.1", 47151))
                manager.sync()
                eventually("no free port") { manager.state.value.syncError == DomainError.NoFreePort(47150, 47151) }
                assertEquals(ErrorKind.NO_FREE_PORT, manager.state.value.syncError!!.kind)
            }
        }
    }

    @Test
    fun `a granted tunnel the server never lists fails as not listed`() = runBlocking {
        val quick = TunnelManager("p1", { stored }, api, ProfileSession(), LocalPortStore(MemoryStorage()), FakeFrpc(), { true },
            touchPort = { Touch.OPEN }, connectAttempts = 2, connectRetryMs = 1)
        quick.portRange = 47100..47199
        api.consumed = emptyList()
        quick.connect("wb", 80, PortKind.WEB)
        eventually("not listed") { quick.state.value.errors["wb:80"] == DomainError.NotListed }
        assertEquals(ErrorKind.NOT_LISTED, quick.state.value.errors["wb:80"]!!.kind)
        assertEquals(1, api.connectCalls.get())
        quick.close()
    }

    @Test
    fun `a refused connect or disconnect keeps the typed error of the refusal`() = runBlocking {
        api.failure = ApiException(409, "device is busy")
        manager.connect("wb", 80, PortKind.WEB)
        eventually("connect") { manager.state.value.errors["wb:80"] == DomainError.ServerError("device is busy") }
        api.failure = NetworkException(NetworkException.Reason.BROKE, "s", "reset", IOException("reset"))
        manager.disconnect("wb", 80)
        eventually("disconnect") { manager.state.value.errors["wb:80"] == DomainError.ConnectionBroken("s", "reset") }
    }

    @Test
    fun `a sync starts frpc and the service for a consumed grant`() = runBlocking {
        manager.sync()
        assertTrue(frpc.running)
        assertEquals(1, serviceStarts)
        eventually("the tunnel is listed") { manager.state.value.tunnels.map { it.grantId } == listOf("g1") }
    }

    @Test
    fun `a 401 marks the phone removed and stops frpc`() = runBlocking {
        manager.sync()
        api.failure = ApiException(401, "unknown token")
        manager.sync()
        assertTrue(session.removed.value)
        assertFalse(frpc.running)
        eventually("no tunnels listed") { manager.state.value.tunnels.isEmpty() }
    }

    @Test
    fun `removal seen elsewhere (the device list) stops frpc too`() = runBlocking {
        manager.sync()
        session.markRemoved()
        eventually("frpc stopped") { !frpc.running }
    }

    @Test
    fun `no sync starts frpc while the phone is removed`() = runBlocking {
        session.markRemoved()
        manager.sync()
        assertFalse(frpc.running)
        assertEquals(0, frpc.applies)
    }

    @Test
    fun `a late 401 for a token that is no longer stored does not mark removal`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        api.connectGate = gate
        api.failure = ApiException(401, "unknown token")
        val connect = async { manager.connect("wb", 80, PortKind.WEB) }
        delay(50)
        // Forgotten and enrolled again while the call was in flight.
        stored = StoredEnrollment.Enrolled(credentials("t2"))
        gate.complete(Unit)
        connect.await()
        assertFalse(session.removed.value)
    }

    @Test
    fun `a poll caught in flight by Forget cannot leave frpc running`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        api.gate = gate
        val poll = async { manager.sync() }
        // The poll holds the lock, waiting for the server.
        delay(50)
        val forget = async { manager.shutdown { stored = StoredEnrollment.NotEnrolled } }
        delay(50)
        gate.complete(Unit)
        poll.await()
        forget.await()
        assertFalse(frpc.running)
        assertTrue(frpc.wiped)
        assertEquals(StoredEnrollment.NotEnrolled, stored)
        assertEquals(emptyMap<String, Int>(), LocalPortStore(ports).load())
        // Later polls find no credentials and start nothing.
        val applies = frpc.applies
        api.gate = null
        manager.sync()
        assertEquals(applies, frpc.applies)
        assertFalse(frpc.running)
    }

    @Test
    fun `a sync without credentials stops a frpc that still runs`() = runBlocking {
        manager.sync()
        assertTrue(frpc.running)
        stored = StoredEnrollment.NotEnrolled
        manager.sync()
        assertFalse(frpc.running)
    }

    @Test
    fun `unreadable storage leaves frpc running`() = runBlocking {
        manager.sync()
        stored = StoredEnrollment.Unavailable("KeyStoreException")
        manager.sync()
        assertTrue(frpc.running)
    }

    @Test
    fun `direct on, kept or off decides the tunnel's visitors`() = runBlocking {
        manager.sync()
        assertEquals(true, frpc.last!!.visitors.single().direct)
        eventually("listed as direct") { manager.state.value.tunnels.single().direct == DirectMode.ON }
        mode = DirectMode.KEPT
        manager.sync()
        assertEquals(false, frpc.last!!.visitors.single().direct)
        eventually("listed as kept") { manager.state.value.tunnels.single().direct == DirectMode.KEPT }
        mode = DirectMode.OFF
        manager.sync()
        assertEquals(false, frpc.last!!.visitors.single().direct)
    }

    @Test
    fun `expired choice preserves active grant through polls and unrelated retry until reconnect`() = runBlocking {
        var now = 1_000L
        val kept = DirectKeptStore(MemoryStorage()) { now }
        kept.keep("p1", "wb", "mobile")
        modeFor = { if (kept.isKept("p1", it, "mobile")) DirectMode.KEPT else DirectMode.ON }
        val other = ConsumedGrant("g2", "secret", "svc", "tcp", "other", 80)
        api.consumed = listOf(grant, other)
        manager.sync()
        assertFalse(frpc.last!!.visitors.first { it.grantId == "g1" }.direct)
        now += 86_400_000L
        manager.sync()
        assertFalse(frpc.last!!.visitors.first { it.grantId == "g1" }.direct)
        val sibling = ConsumedGrant("g3", "secret", "svc", "tcp", "wb", 81)
        api.consumed = listOf(grant, other, sibling)
        manager.sync()
        assertFalse(frpc.last!!.visitors.first { it.grantId == "g1" }.direct)
        assertTrue(frpc.last!!.visitors.first { it.grantId == "g3" }.direct)
        assertTrue(manager.retryDirect("other"))
        assertFalse(frpc.last!!.visitors.first { it.grantId == "g1" }.direct)
        api.failure = IllegalStateException("offline")
        manager.disconnect("wb", 80)
        api.failure = null
        manager.sync()
        assertFalse(frpc.last!!.visitors.first { it.grantId == "g1" }.direct)
        manager.disconnect("wb", 80)
        api.consumed = listOf(grant, other)
        manager.connect("wb", 80, PortKind.WEB)
        assertTrue(frpc.last!!.visitors.first { it.grantId == "g1" }.direct)
    }

    @Test
    fun `expired active choice is refreshed by retry and explicit reapply`() = runBlocking {
        var now = 1_000L
        val kept = DirectKeptStore(MemoryStorage()) { now }
        kept.keep("p1", "wb", "mobile")
        modeFor = { if (kept.isKept("p1", it, "mobile")) DirectMode.KEPT else DirectMode.ON }
        manager.sync()
        now += 86_400_000L
        manager.sync()
        frpc.failApply = true
        assertTrue(manager.retryDirect("wb"))
        assertFalse(frpc.last!!.visitors.single().direct)
        frpc.failApply = false
        manager.sync()
        assertTrue(frpc.last!!.visitors.single().direct)
        kept.keep("p1", "wb", "mobile")
        manager.reapply("wb")
        assertFalse(frpc.last!!.visitors.single().direct)
        now += 86_400_000L
        manager.reapply()
        assertTrue(frpc.last!!.visitors.single().direct)
    }

    @Test
    fun `reapply changes the visitors without asking the server`() = runBlocking {
        manager.sync()
        api.failure = IllegalStateException("offline")
        mode = DirectMode.KEPT
        manager.reapply()
        assertEquals(false, frpc.last!!.visitors.single().direct)
    }

    @Test
    fun `retry direct gives the device's tunnels not direct a new attempt, kept across polls`() = runBlocking {
        api.consumed = listOf(grant, ConsumedGrant("g2", "secret", "svc", "ssh", "wb", 22), ConsumedGrant("g3", "secret", "svc", "tcp", "other", 80))
        manager.sync()
        frpc.states.value = mapOf(
            "g1" to VisitorState(TunnelStatus.RELAYED, directFailed = true),
            "g2" to VisitorState(TunnelStatus.DIRECT),
            "g3" to VisitorState(TunnelStatus.RELAYED, directFailed = true),
        )
        assertTrue(manager.retryDirect("wb"))
        assertEquals(mapOf("g1" to 1, "g2" to 0, "g3" to 0), frpc.last!!.visitors.associate { it.grantId to it.attempt })
        manager.sync()
        assertEquals("a poll does not undo it", 1, frpc.last!!.visitors.first().attempt)
        assertFalse("no such device", manager.retryDirect("nowhere"))
    }

    @Test
    fun `turning direct again starts a new attempt`() = runBlocking {
        manager.sync()
        assertEquals(0, frpc.last!!.visitors.single().attempt)
        mode = DirectMode.KEPT
        manager.reapply()
        mode = DirectMode.ON
        manager.reapply()
        assertEquals(true, frpc.last!!.visitors.single().direct)
        assertEquals("not the old xtcp name: its late lines would count", 1, frpc.last!!.visitors.single().attempt)
        manager.reapply()
        assertEquals("only on the change", 1, frpc.last!!.visitors.single().attempt)
    }

    @Test
    fun `nothing is reapplied after the tunnels stopped`() = runBlocking {
        manager.sync()
        stored = StoredEnrollment.NotEnrolled
        manager.sync()
        stored = StoredEnrollment.Enrolled(credentials("t1"))
        val applies = frpc.applies
        manager.reapply()
        assertEquals(applies, frpc.applies)
        assertFalse(frpc.running)
    }

    @Test
    fun `trying direct is expired while it lasts`() = runBlocking {
        manager.sync()
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.TRYING))
        withTimeout(10_000) { while (frpc.expiries == 0) delay(20) }
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.DIRECT))
        val expiries = frpc.expiries
        delay(1_500)
        assertTrue("no ticks once it is decided", frpc.expiries <= expiries + 1)
    }

    @Test
    fun `a device not ready yet gets another attempt shortly`() = runBlocking {
        manager.sync()
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.TRYING, waitingForPeer = true))
        withTimeout(5_000) { while (frpc.last!!.visitors.single().attempt == 0) delay(20) }
        assertEquals(1, frpc.last!!.visitors.single().attempt)
    }

    @Test
    fun `a tunnel whose local port another app took moves to a free one`() = runBlocking {
        manager.sync()
        val first = frpc.last!!.visitors.single().localPort
        ServerSocket().use { squatter ->
            squatter.reuseAddress = true
            squatter.bind(InetSocketAddress("127.0.0.1", first))
            frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.FAILED, "listen tcp 127.0.0.1:$first: bind: address already in use"))
            withTimeout(5_000) { while (frpc.last!!.visitors.single().localPort == first) delay(20) }
        }
        assertTrue(frpc.last!!.visitors.single().localPort in 47100..47199)
    }

    @Test
    fun `a port taken again and again is moved three times, then left failed`() = runBlocking {
        manager.sync()
        repeat(5) {
            val before = frpc.applies
            frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.FAILED, "bind: address already in use #$it"))
            if (it < 3) withTimeout(5_000) { while (frpc.applies == before) delay(20) } else delay(300)
        }
        assertEquals(4, frpc.applies)
    }

    @Test
    fun `a tunnel that worked again may move again`() = runBlocking {
        manager.sync()
        repeat(3) {
            val before = frpc.applies
            frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.FAILED, "bind: address already in use #$it"))
            withTimeout(5_000) { while (frpc.applies == before) delay(20) }
        }
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.RELAYED))
        delay(100)
        val before = frpc.applies
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.FAILED, "bind: address already in use again"))
        withTimeout(5_000) { while (frpc.applies == before) delay(20) }
    }

    @Test
    fun `a pinned tunnel is served on its pin and never moves when its port is taken`() = runBlocking {
        pins = mapOf("wb:80" to 18080)
        manager.sync()
        assertEquals(18080, frpc.last!!.visitors.single().localPort)
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.FAILED, "listen tcp 127.0.0.1:18080: bind: address already in use"))
        // The state carries the typed flag, no wording of its own; the screens say it plainly, not in frpc's words.
        eventually("flagged") {
            manager.state.value.tunnels.single().let { it.pinned && it.localPort == 18080 && it.state.pinnedPortTaken }
        }
        val said = problemOf(rowOf(manager.state.value.tunnels.single()))!!
        assertEquals(Texts.get(R.string.local_port_taken_pinned, 18080, TunnelManager.PINNED_RETRY_MS / 1000), said)
        assertFalse(said.contains("address already in use"))
        // Not moved (a rebind would apply at once, on another port).
        delay(100)
        assertEquals(1, frpc.applies)
    }

    @Test
    fun `a pinned tunnel whose port is taken tries the same port again until it is up`() = runBlocking {
        pins = mapOf("wb:80" to 18080)
        manager.sync()
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.FAILED, "bind: address already in use"))
        // Alone in frpc: it restarts on the same port after the wait.
        withTimeout(5_000) { while (frpc.applies < 2) delay(20) }
        assertEquals(18080, frpc.last!!.visitors.single().localPort)
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.RELAYED))
        val applies = frpc.applies
        delay(500)
        assertEquals(applies, frpc.applies)
    }

    @Test
    fun `retrying a pinned port leaves the other tunnels in place and takes it back`() = runBlocking {
        pins = mapOf("wb:80" to 18080)
        api.consumed = listOf(grant, ConsumedGrant("g2", "secret2", "svc2", "tcp", "wb", 22))
        manager.sync()
        frpc.states.value = mapOf(
            "g1" to VisitorState(TunnelStatus.FAILED, "bind: address already in use"),
            "g2" to VisitorState(TunnelStatus.RELAYED),
        )
        withTimeout(5_000) { while (frpc.applies < 3) delay(20) }
        // Dropped for one reload, then back on its pin; the other tunnel never left.
        val middle = frpc.launches[1].visitors.map { it.grantId }
        assertEquals(listOf("g2"), middle)
        assertEquals(setOf(18080), frpc.launches[2].visitors.filter { it.grantId == "g1" }.map { it.localPort }.toSet())
        assertTrue(frpc.launches[2].visitors.any { it.grantId == "g2" })
        // Meanwhile it kept saying its port is taken, not "Connecting…".
        assertEquals(TunnelStatus.FAILED, manager.state.value.tunnels.first { it.grantId == "g1" }.state.status)
    }

    @Test
    fun `the retry stops when the pinned tunnel is disconnected`() = runBlocking {
        pins = mapOf("wb:80" to 18080)
        manager.sync()
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.FAILED, "bind: address already in use"))
        manager.disconnect("wb", 80)
        frpc.states.value = emptyMap()
        val applies = frpc.applies
        delay(600)
        assertEquals(applies, frpc.applies)
    }

    @Test
    fun `the retry stops when the port is no longer pinned`() = runBlocking {
        pins = mapOf("wb:80" to 18080)
        api.consumed = listOf(grant, ConsumedGrant("g2", "secret2", "svc2", "tcp", "wb", 22))
        manager.sync()
        frpc.states.value = mapOf("g2" to VisitorState(TunnelStatus.RELAYED), "g1" to VisitorState(TunnelStatus.FAILED, "bind: address already in use"))
        pins = emptyMap()
        manager.reapply()
        val from = frpc.launches.size
        delay(600)
        // No more reloads that leave it out to try its old pin again (an auto tunnel moves instead).
        assertTrue(frpc.launches.drop(from).all { launch -> launch.visitors.any { it.grantId == "g1" } })
        assertTrue(frpc.launches.drop(from).none { launch -> launch.visitors.any { it.grantId == "g1" && it.localPort == 18080 } })
    }

    @Test
    fun `other start errors do not move the tunnel`() = runBlocking {
        manager.sync()
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.FAILED, "proxy not found"))
        delay(300)
        assertEquals(1, frpc.applies)
    }

    // The restore record: which profiles a cold start brings back.

    private fun recorded() = record.profiles.value?.get("p1")

    @Test
    fun `connecting records the profile's tunnels, a later poll their new count`() = runBlocking {
        manager.connect("wb", 80, PortKind.WEB)
        assertEquals(1, recorded())
        api.consumed = listOf(grant, ConsumedGrant("g2", "secret", "svc", "ssh", "wb", 22))
        manager.sync()
        assertEquals(2, recorded())
    }

    @Test
    fun `disconnecting the last tunnel clears the record, one of two does not`() = runBlocking {
        api.consumed = listOf(grant, ConsumedGrant("g2", "secret", "svc", "ssh", "wb", 22))
        manager.sync()
        manager.disconnect("wb", 22)
        assertEquals(1, recorded())
        manager.disconnect("wb", 80)
        assertEquals(null, recorded())
        assertFalse(frpc.running)
    }

    @Test
    fun `a tunnel disconnected elsewhere clears the record on the next poll`() = runBlocking {
        manager.sync()
        api.consumed = emptyList()
        manager.sync()
        assertEquals(null, recorded())
    }

    @Test
    fun `disconnect all clears the record once the server was told`() = runBlocking {
        manager.sync()
        assertTrue(manager.disconnectAll())
        assertEquals(null, recorded())
        assertFalse(frpc.running)
    }

    @Test
    fun `disconnect all the server could not hear stops frpc but keeps the record`() = runBlocking {
        manager.sync()
        api.failure = IOException("offline")
        assertFalse(manager.disconnectAll())
        assertFalse(frpc.running)
        assertEquals("they may come back", 1, recorded())
    }

    @Test
    fun `disconnect all while tunnels are still being restored disconnects them on the server`() = runBlocking {
        // A cold start: recorded, nothing applied yet.
        record.set("p1", 1)
        assertTrue(manager.disconnectAll())
        assertEquals(listOf("wb:80"), api.disconnected)
        assertEquals(null, recorded())
        assertFalse("the next poll brings nothing back", frpc.running)
    }

    @Test
    fun `disconnect all while restoring keeps the record when the server's list cannot be read`() = runBlocking {
        record.set("p1", 1)
        api.desiredFailure = IOException("offline")
        assertFalse(manager.disconnectAll())
        assertEquals(1, recorded())
    }

    @Test
    fun `disconnect all with the Keystore locked keeps the record`() = runBlocking {
        record.set("p1", 1)
        stored = StoredEnrollment.Unavailable("KeyStoreException")
        assertFalse(manager.disconnectAll())
        assertEquals(1, recorded())
    }

    @Test
    fun `polls say what a restore waits for`() = runBlocking {
        api.failure = NetworkException(NetworkException.Reason.UNREACHABLE, "s", "offline", IOException("offline"))
        manager.poll()
        eventually("waiting for network") { manager.state.value.waiting == Waiting.NETWORK }
        api.failure = null
        stored = StoredEnrollment.Unavailable("KeyStoreException")
        manager.poll()
        eventually("waiting for unlock") { manager.state.value.waiting == Waiting.UNLOCK }
        stored = StoredEnrollment.Enrolled(credentials("t1"))
        manager.poll()
        eventually("nothing to wait for") { manager.state.value.waiting == null }
        api.failure = ApiException(500, "boom")
        manager.poll()
        assertEquals("a server error is not the network", null, manager.state.value.waiting)
    }

    @Test
    fun `forget clears the record`() = runBlocking {
        manager.sync()
        manager.shutdown { stored = StoredEnrollment.NotEnrolled }
        assertEquals(null, recorded())
    }

    @Test
    fun `removal by the server clears the record`() = runBlocking {
        manager.sync()
        api.failure = ApiException(401, "unknown token")
        manager.sync()
        assertEquals(null, recorded())
    }

    @Test
    fun `a failed poll or a busy Keystore keeps the record`() = runBlocking {
        // As after a cold start: the record says 1, nothing runs, the server is not reachable yet.
        record.set("p1", 1)
        api.failure = IllegalStateException("offline")
        assertFalse(manager.poll())
        assertEquals(1, recorded())
        api.failure = null
        stored = StoredEnrollment.Unavailable("KeyStoreException")
        assertFalse(manager.poll())
        assertEquals(1, recorded())
        stored = StoredEnrollment.Enrolled(credentials("t1"))
        assertTrue(manager.poll())
        assertTrue("brought back", frpc.running)
        assertEquals(1, recorded())
    }

    @Test
    fun `a tunnel waiting for its device tries a connection until one gets through`() = runBlocking {
        manager.sync()
        val localPort = frpc.last!!.visitors.single().localPort
        // Refused twice more, then the device has its proxy.
        var refusalsLeft = 2
        onTouch = { if (refusalsLeft-- > 0) frpc.refuse("g1"); Touch.CLOSED }
        frpc.refuse("g1")
        eventually("the wait ends") { frpc.states.value["g1"] == VisitorState(TunnelStatus.RELAYED) }
        assertEquals(listOf(localPort, localPort, localPort), touched.toList())
        delay(200)
        assertEquals("no more connections once it works", 3, touched.size)
    }

    @Test
    fun `a tunnel given up on names the device's port`() = runBlocking {
        manager.sync()
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.FAILED, deviceMissing = true))
        eventually("flagged") { manager.state.value.tunnels.single().state.deviceMissing }
        // The screens word it from the flag, with the tunnel's device port.
        assertEquals(Texts.get(R.string.device_port_not_open, 80), problemOf(rowOf(manager.state.value.tunnels.single())))
    }

    /** frpc says [state] for g1, and the manager shows it: what an opener sees after tunnelPort. */
    private suspend fun shown(state: VisitorState) {
        frpc.states.value = mapOf("g1" to state)
        eventually("shown") { manager.state.value.tunnels.singleOrNull()?.state == state }
    }

    @Test
    fun `an opener of a tunnel brought up just now checks the device once`() = runBlocking {
        manager.sync()
        shown(VisitorState(TunnelStatus.RELAYED))
        assertEquals(null, manager.awaitDevice("wb", 80, fresh = true))
        assertEquals(1, touched.size)
        assertEquals("an older tunnel is used as it is", null, manager.awaitDevice("wb", 80, fresh = false))
        assertEquals(1, touched.size)
    }

    @Test
    fun `an opener right after a sync checks although the manager does not show the tunnel yet`() = runBlocking {
        manager.sync()
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.RELAYED))
        // No wait for manager.state: the opener reads the plan and frpc's states themselves.
        assertEquals(null, withTimeout(10_000) { manager.awaitDevice("wb", 80, fresh = true) })
        assertEquals(1, touched.size)
    }

    @Test
    fun `an opener does not take a refusal the manager does not show yet as listening`() = runBlocking {
        manager.sync()
        shown(VisitorState(TunnelStatus.RELAYED))
        // The check is refused once; frpc's state says so at once, the manager's view a moment later.
        var refusalsLeft = 1
        onTouch = { if (refusalsLeft-- > 0) frpc.refuse("g1"); Touch.CLOSED }
        assertEquals(null, withTimeout(10_000) { manager.awaitDevice("wb", 80, fresh = true) })
        assertTrue("waited for a check that got through", touched.size >= 2)
    }

    @Test
    fun `an opener waits while the device refuses, and is told when it gives up`() = runBlocking {
        manager.sync()
        shown(VisitorState(TunnelStatus.RELAYED))
        onTouch = { frpc.refuse("g1"); Touch.CLOSED }
        val opened = async { manager.awaitDevice("wb", 80, fresh = true) }
        eventually("waiting") { touched.size >= 2 }
        assertFalse(opened.isCompleted)
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.FAILED, deviceMissing = true))
        assertEquals(DevicePortNotOpen(80), withTimeout(10_000) { opened.await() })
    }

    @Test
    fun `an opener waits until the device takes connections`() = runBlocking {
        manager.sync()
        shown(VisitorState(TunnelStatus.RELAYED))
        var refusalsLeft = 3
        onTouch = { if (refusalsLeft-- > 0) frpc.refuse("g1"); Touch.CLOSED }
        assertEquals(null, withTimeout(10_000) { manager.awaitDevice("wb", 80, fresh = true) })
        assertEquals(VisitorState(TunnelStatus.RELAYED), frpc.states.value["g1"])
    }

    @Test
    fun `a check frpc did not take proves nothing`() = runBlocking {
        manager.sync()
        onTouch = { Touch.NOT_CONNECTED }
        frpc.refuse("g1")
        eventually("checked a few times") { touched.size >= 3 }
        assertEquals("never taken as working", 0, frpc.readyCalls)
        assertTrue(frpc.states.value.getValue("g1").waitingForDevice)
    }

    @Test
    fun `a tunnel given up on keeps being checked, slower, and comes back by itself`() = runBlocking {
        manager.sync()
        onTouch = { Touch.CLOSED.also { frpc.refuse("g1"); frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.FAILED, deviceMissing = true)) } }
        frpc.states.value = mapOf("g1" to VisitorState(TunnelStatus.FAILED, deviceMissing = true))
        delay(100)
        assertEquals("not before the slow interval", 0, touched.size)
        eventually("checked") { touched.size >= 1 }
        onTouch = { Touch.OPEN }
        withTimeout(10_000) { while (frpc.states.value["g1"] != VisitorState(TunnelStatus.RELAYED)) delay(10) }
    }

    @Test
    fun `checks stop once the tunnel is gone`() = runBlocking {
        manager.sync()
        // The device's refusal is the tunnel's own state: a check still under way when the tunnel goes must not put that state back
        // (the fake's refuse() writes it), or the probes start again and the count grows with no fault in the manager. The flag and
        // the clearing share one lock, so a refusal lands either before the clearing or not at all.
        val lock = Any()
        var gone = false
        onTouch = { synchronized(lock) { if (!gone) frpc.refuse("g1") }; Touch.CLOSED }
        frpc.refuse("g1")
        eventually("checking") { touched.isNotEmpty() }
        synchronized(lock) { gone = true; frpc.states.value = emptyMap() }
        // A check under way, or one probe that fires before the manager sees the empty states, may still count. Wait for the condition,
        // not a fixed time: no new check for ten probe periods (the manager sees the change as late as a loaded machine lets it).
        var seen = touched.size
        var quietSince = System.nanoTime()
        withTimeout(10_000) {
            while (System.nanoTime() - quietSince < 500_000_000L) {
                delay(10)
                if (touched.size != seen) { seen = touched.size; quietSince = System.nanoTime() }
            }
        }
        delay(300)
        assertEquals("checks went on after the tunnel was gone", seen, touched.size)
    }

    @Test
    fun `an opener stops waiting after the wait and says why`() = runBlocking {
        manager.sync()
        shown(VisitorState(TunnelStatus.RELAYED))
        onTouch = { frpc.refuse("g1"); Touch.CLOSED }
        assertEquals(DevicePortNotOpen(80), withTimeout(5_000) { manager.awaitDevice("wb", 80, fresh = true) })
    }

    @Test
    fun `an opener does not wait for a tunnel that never listens`() = runBlocking {
        manager.sync()
        shown(VisitorState(TunnelStatus.CONNECTING))
        assertEquals(null, withTimeout(10_000) { manager.awaitDevice("wb", 80, fresh = true) })
        assertEquals("nothing to check yet", 0, touched.size)
    }

    @Test
    fun `waiting for the device is expired while it lasts`() = runBlocking {
        manager.sync()
        onTouch = { Touch.NOT_CONNECTED }
        frpc.refuse("g1")
        withTimeout(10_000) { while (frpc.expiries == 0) delay(20) }
    }
}
