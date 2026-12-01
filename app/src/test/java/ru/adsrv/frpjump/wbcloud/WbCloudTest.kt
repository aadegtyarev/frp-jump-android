package ru.adsrv.frpjump.wbcloud

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import ru.adsrv.frpjump.store.SecretBox
import ru.adsrv.frpjump.store.TextStorage

class WbCloudTest {
    private class Memory : TextStorage {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
        override fun delete() { text = null }
    }
    private class Box : SecretBox {
        override fun seal(plain: String) = plain.reversed()
        override fun open(sealed: String) = sealed.reversed()
        override fun destroy() = Unit
    }
    private fun makeApi(handler: (Request) -> Pair<Int, String>): WbCloudApi {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (code, body) = handler(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("synthetic").body(body.toResponseBody()).build()
        }.build()
        return WbCloudApi("https://synthetic.invalid/".toHttpUrl(), client)
    }

    @Test fun controllerWebUsesSessionAndPreservesCapability() = runBlocking {
        val requests = mutableListOf<Request>()
        val api = makeApi { request ->
            requests += request
            200 to """{"tunnelRedirectUrl":"https://wb-001.http.wirenboard.cloud/path?ticket=canary"}"""
        }
        val session = WbSession(Memory(), Box(), api)
        session.saveInitial(WbIdentity("id", "synthetic@example.invalid"), WbTokens("access", "refresh"))
        val target = WbCatalog(session, api).openWeb("profile", "WB-001", "Boiler")
        assertEquals("/api/v1/controllers/WB-001/tcp-tunnels/http/", requests.single().url.encodedPath)
        assertEquals("POST", requests.single().method)
        assertEquals("Bearer access", requests.single().header("Authorization"))
        assertEquals("https://wb-001.http.wirenboard.cloud/path?ticket=canary", target.url)
        assertFalse(target.toString().contains("canary"))
    }

    @Test fun controllerSshUsesOnlyItsOwnOriginAndTunnel() = runBlocking {
        val requests = mutableListOf<Request>()
        val api = makeApi { request ->
            requests += request
            200 to """{"tunnelRedirectUrl":"https://wb-001.ssh.wirenboard.cloud/?ticket=canary"}"""
        }
        val session = WbSession(Memory(), Box(), api)
        session.saveInitial(WbIdentity("id", "synthetic@example.invalid"), WbTokens("access", "refresh"))
        val target = WbCatalog(session, api).openWeb("profile", "WB-001", "Boiler", WbWebKind.SSH_TERMINAL)
        assertEquals("/api/v1/controllers/WB-001/tcp-tunnels/ssh/", requests.single().url.encodedPath)
        assertEquals("POST", requests.single().method)
        assertEquals(WbWebKind.SSH_TERMINAL, target.kind)
        assertFalse(target.toString().contains("canary"))
        assertTrue(validWbWebUrl("WB-001", target.url, WbWebKind.SSH_TERMINAL))
        assertFalse(validWbWebUrl("WB-001", target.url, WbWebKind.HOME_UI))
        assertFalse(validWbWebUrl("WB-001", "https://wb-001.http.wirenboard.cloud/", WbWebKind.SSH_TERMINAL))
        assertFalse(validWbWebUrl("WB-001", "https://wb-002.ssh.wirenboard.cloud/", WbWebKind.SSH_TERMINAL))
        assertFalse(validWbWebUrl("WB-001", "http://wb-001.ssh.wirenboard.cloud/", WbWebKind.SSH_TERMINAL))
    }

    @Test fun controllerWebPendingCanBeCancelled() = runBlocking {
        val requested = kotlinx.coroutines.CompletableDeferred<Unit>()
        val api = makeApi { requested.complete(Unit); 200 to """{"tunnelRedirectUrl":null}""" }
        val session = WbSession(Memory(), Box(), api)
        session.saveInitial(WbIdentity("id", "synthetic@example.invalid"), WbTokens("access", "refresh"))
        val job = launch { WbCatalog(session, api).openWeb("profile", "WB-001", "Boiler"); fail("opened pending tunnel") }
        requested.await()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
    }

    @Test fun controllerWebExpiredSessionPromptsReauthentication() = runBlocking {
        val api = makeApi { 401 to "{}" }
        val session = WbSession(Memory(), Box(), api)
        session.saveInitial(WbIdentity("id", "synthetic@example.invalid"), WbTokens("access", "refresh"))
        val catalog = WbCatalog(session, api)
        try { catalog.openWeb("profile", "WB-001", "Boiler"); fail() }
        catch (_: WbReauthenticationRequired) { assertTrue(catalog.view.value.reauthentication) }
    }

    @Test fun controllerWebRejectsInvalidOrigins() {
        val valid = "https://wb-001.http.wirenboard.cloud/path?ticket=canary"
        assertTrue(validWbWebUrl("WB-001", valid))
        for (value in listOf("", "http://wb-001.http.wirenboard.cloud/", "https://wb-001.http.wirenboard.cloud:444/", "https://wb-001.http.wirenboard.cloud.evil.invalid/", "https://@wb-001.http.wirenboard.cloud/", "https://u@wb-001.http.wirenboard.cloud/", "https://127.0.0.1/")) {
            assertFalse(value, validWbWebUrl("WB-001", value))
        }
        assertFalse(validWbWebUrl("", valid))
    }

    @Test fun savedTargetChecksOrganizationControllerAndServiceWithoutChangingSelection() = runBlocking {
        var organization = "org"
        var serviceId = "service"
        val requests = mutableListOf<Request>()
        val api = makeApi { request ->
            requests += request
            when {
                request.url.encodedPath == "/api/v1/organizations/" -> 200 to """[{"id":"org","name":"Org"},{"id":"other","name":"Other"}]"""
                request.url.encodedPath == "/api/v1/controllers/" -> 200 to """{"count":0,"next":null,"results":[]}"""
                request.url.encodedPath == "/api/v1/controllers/WB-1/" -> 200 to """{"id":"controller","serialNumber":"WB-1","organization":{"id":"$organization"},"isAgentOk":true}"""
                request.url.encodedPath.endsWith("/services/") -> 200 to """[{"id":"$serviceId","port":8080,"displayName":"Panel"}]"""
                else -> 500 to "{}"
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        catalog.refresh(); catalog.select(catalog.view.value.organizations!!.last())
        val item = WbSavedTunnel("org", "controller", "WB-1", "Boiler", WbSavedKind.WEB_SERVICE, "service", 8080, "Panel")
        val before = catalog.view.value.selected
        assertTrue(catalog.confirmSaved(item) { true })
        assertEquals(before, catalog.view.value.selected)
        serviceId = "recreated"
        assertFalse(catalog.confirmSaved(item) { true })
        serviceId = "service"; organization = "other"
        assertFalse(catalog.confirmSaved(item) { true })
        assertEquals(before, catalog.view.value.selected)
        val count = requests.size
        assertFalse(catalog.confirmSaved(item) { false })
        assertEquals(count, requests.size)
    }

    @Test fun grafanaReadinessDistinguishesUnavailableFromLookupFailure() = runBlocking {
        var detailCode = 200
        var readyCode = 200
        var ready = false
        val api = makeApi { request ->
            when (request.url.encodedPath) {
                "/api/v1/organizations/" -> 200 to """[{"id":"org","name":"Org"}]"""
                "/api/v1/controllers/WB-1/" -> detailCode to """{"id":"controller","serialNumber":"WB-1","organization":{"id":"org"},"isAgentOk":false}"""
                "/api/v1/organizations/org/grafana-access/" -> readyCode to """{"isGrafanaReady":$ready}"""
                else -> 500 to "{}"
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        val item = WbSavedTunnel("org", "controller", "WB-1", "Boiler", WbSavedKind.GRAFANA)
        assertFalse(catalog.grafanaReadyForTarget(item) { true })
        ready = true
        assertTrue(catalog.grafanaReadyForTarget(item) { true })
        detailCode = 500
        assertTrue(runCatching { catalog.grafanaReadyForTarget(item) { true } }.isFailure)
        detailCode = 200; readyCode = 500
        assertTrue(runCatching { catalog.grafanaReadyForTarget(item) { true } }.isFailure)
    }

    @Test fun grafanaUsesFreshNonceForExactOfflineControllerAndStrictOrigin() = runBlocking {
        val requests = mutableListOf<Request>()
        var nonce = 0
        var organization = "org"
        var ready = true
        var forbidden = false
        val api = makeApi { request ->
            requests += request
            when (request.url.encodedPath) {
                "/api/v1/organizations/" -> 200 to """[{"id":"org","name":"Org"}]"""
                "/api/v1/controllers/WB-1/" -> 200 to """{"id":"controller","serialNumber":"WB-1","organization":{"id":"$organization"},"isAgentOk":false}"""
                "/api/v1/organizations/org/grafana-access/" -> if (forbidden) 403 to "{}" else 200 to """{"isGrafanaReady":$ready}"""
                "/api/v1/grafana-session-start/" -> 200 to """{"nonce":"secret${++nonce}"}"""
                else -> 500 to "{}"
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        val item = WbSavedTunnel("org", "controller", "WB-1", "Boiler", WbSavedKind.GRAFANA)
        val one = (catalog.openTarget("profile", item) { true } as WbOpenedTarget.Web).target
        val two = (catalog.openTarget("profile", item) { true } as WbOpenedTarget.Web).target
        assertNotEquals(one.url, two.url)
        assertTrue(validGrafanaStart("WB-1", one.url))
        assertFalse(one.toString().contains("secret"))
        val request = requests.last { it.url.encodedPath == "/api/v1/grafana-session-start/" }
        assertEquals("POST", request.method)
        assertTrue(request.body!!.isOneShot())
        val buffer = okio.Buffer(); request.body!!.writeTo(buffer)
        assertEquals("""{"org_id":"org"}""", buffer.readUtf8())
        assertFalse(validGrafanaStart("WB-2", one.url))
        assertFalse(validGrafanaStart("WB-1", one.url + "&nonce=other"))
        assertFalse(validWbWebUrl("WB-1", "https://metrics.wirenboard.cloud.evil.invalid/", WbWebKind.GRAFANA))
        val count = nonce
        organization = "other"
        try { catalog.openTarget("profile", item) { true }; fail() } catch (_: Exception) { }
        organization = "org"; ready = false
        try { catalog.openTarget("profile", item) { true }; fail() } catch (_: Exception) { }
        assertEquals(count, nonce)
        ready = true; forbidden = true
        try { catalog.openTarget("profile", item) { true }; fail() } catch (_: Exception) { }
        assertEquals(count, nonce)
        assertFalse(catalog.view.value.reauthentication)
    }

    @Test fun serviceOriginsRequireExactPortAndDedicatedHost() {
        val kind = WbWebKind.ServicePort(8080)
        assertTrue(validWbWebUrl("WB-001", "https://wb-001-8080.apps.wirenboard.cloud/a", kind))
        for (url in listOf("http://wb-001-8080.apps.wirenboard.cloud/", "https://wb-001-08080.apps.wirenboard.cloud/", "https://wb-001-8081.apps.wirenboard.cloud/", "https://wb-001-8080.apps.wirenboard.cloud:444/", "https://wb-001-8080.apps.wirenboard.cloud.evil.invalid/", "https://x@wb-001-8080.apps.wirenboard.cloud/", "https://wb-001.http.wirenboard.cloud/")) {
            assertFalse(url, validWbWebUrl("WB-001", url, kind))
        }
        for (port in listOf(0, 22, 80, 1883, 8883, 6720, 18883, 18884, 18885, 18886, 65536)) assertFalse(validWbServicePort(port))
        assertTrue(validWbServicePort(8080))
    }

    @Test fun servicesUseCloudOwnerAndOneShotPost() = runBlocking {
        val requests = mutableListOf<Request>()
        val api = makeApi { request ->
            requests += request
            when {
                request.url.encodedPath == "/api/v1/organizations/" -> 200 to """[{"id":"org","name":"Org"}]"""
                request.url.encodedPath == "/api/v1/controllers/WB-1/" -> 200 to """{"id":"controller","serialNumber":"WB-1","organization":{"id":"org"},"isAgentOk":true}"""
                request.url.encodedPath == "/api/v1/controllers/" -> 200 to """{"count":1,"next":null,"results":[{"id":"controller","serialNumber":"WB-1","isAgentOk":true}]}"""
                request.method == "GET" && request.url.encodedPath.endsWith("/services/") -> 200 to """[{"id":"s1","port":8080,"name":"Dash","displayName":"Dash"}]"""
                request.method == "POST" && request.url.encodedPath.endsWith("/services/") -> 201 to """{"id":"s2","port":8081,"name":"New","displayName":"New"}"""
                request.url.encodedPath.endsWith("/tcp-tunnels/8081/") -> 200 to """{"tunnelRedirectUrl":"https://wb-1-8081.apps.wirenboard.cloud/"}"""
                else -> 500 to "{}"
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        catalog.refresh(); catalog.select(catalog.view.value.organizations!!.single())
        assertEquals(listOf(8080), catalog.servicesForTarget(WbSavedTunnel("org", "controller", "WB-1", "Boiler", WbSavedKind.SSH)) { true }.map { it.port })
        val before = requests.size
        try { catalog.addServiceForTarget(WbSavedTunnel("wrong", "controller", "WB-1", "Boiler", WbSavedKind.SSH), 8081, "New") { true }; fail() } catch (_: IllegalStateException) { }
        assertEquals(before, requests.size)
        val saved = catalog.addServiceForTarget(WbSavedTunnel("org", "controller", "WB-1", "Boiler", WbSavedKind.SSH), 8081, "New") { true }
        assertEquals(8081, saved.port)
        val mutation = requests.single { it.method == "POST" && it.url.encodedPath.endsWith("/services/") }
        assertTrue(mutation.body!!.isOneShot())
        val body = okio.Buffer().also { mutation.body!!.writeTo(it) }.readUtf8()
        assertTrue(body.contains("\"port\":8081")); assertTrue(body.contains("\"name\":\"New\""))
        val target = catalog.openWeb("profile", "WB-1", "Boiler", WbWebKind.ServicePort(8081))
        assertEquals(WbWebKind.ServicePort(8081), target.kind)
        assertEquals(1, requests.count { it.url.encodedPath.endsWith("/tcp-tunnels/8081/") })
    }

    @Test fun servicePostRefreshes401WithFreshOneShotRequest() = runBlocking {
        val posts = mutableListOf<Request>()
        val api = makeApi { request ->
            when {
                request.url.encodedPath == "/api/v1/organizations/" -> 200 to """[{"id":"org","name":"Org"}]"""
                request.url.encodedPath == "/api/v1/controllers/WB-1/" -> 200 to """{"id":"controller","serialNumber":"WB-1","organization":{"id":"org"},"isAgentOk":true}"""
                request.url.encodedPath == "/api/v1/controllers/" -> 200 to """{"count":1,"next":null,"results":[{"id":"controller","serialNumber":"WB-1","isAgentOk":true}]}"""
                request.url.encodedPath.endsWith("/services/") -> {
                    posts += request
                    if (posts.size == 1) 401 to "{}" else 201 to """{"id":"s","port":8081,"name":"","displayName":"8081"}"""
                }
                request.url.encodedPath.contains("token/refresh") -> 200 to """{"access":"new","refresh":"next"}"""
                else -> 500 to "{}"
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("old", "r")) }
        val catalog = WbCatalog(session, api)
        catalog.refresh(); catalog.select(catalog.view.value.organizations!!.single())
        assertEquals(8081, catalog.addServiceForTarget(WbSavedTunnel("org", "controller", "WB-1", "Boiler", WbSavedKind.SSH), 8081, "") { true }.port)
        assertEquals(listOf("Bearer old", "Bearer new"), posts.map { it.header("Authorization") })
        assertTrue(posts.all { it.body!!.isOneShot() })
        assertNotSame(posts[0].body, posts[1].body)
    }

    @Test fun serviceSaveRechecksOwnerAfterControllerConfirmation() = runBlocking {
        var owner = true
        var controllerRequests = 0
        var posts = 0
        val api = makeApi { request ->
            when {
                request.url.encodedPath == "/api/v1/organizations/" -> 200 to """[{"id":"org","name":"Org"}]"""
                request.url.encodedPath == "/api/v1/controllers/" -> 200 to """{"count":1,"next":null,"results":[{"id":"controller","serialNumber":"WB-1","isAgentOk":true}]}"""
                request.url.encodedPath == "/api/v1/controllers/WB-1/" -> {
                    controllerRequests++; owner = false
                    200 to """{"id":"controller","serialNumber":"WB-1","organization":{"id":"org"},"isAgentOk":true}"""
                }
                else -> { posts++; 500 to "{}" }
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        catalog.refresh(); catalog.select(catalog.view.value.organizations!!.single())
        try { catalog.addServiceForTarget(WbSavedTunnel("org", "controller", "WB-1", "Boiler", WbSavedKind.SSH), 8081, "Panel") { owner }; fail() } catch (_: IllegalStateException) { }
        assertEquals(0, posts)
    }

    @Test fun serviceListExpiredCredentialsSetCatalogReauthentication() = runBlocking {
        val api = makeApi { request ->
            when (request.url.encodedPath) {
                "/api/v1/organizations/" -> 200 to """[{"id":"org","name":"Org"}]"""
                "/api/v1/controllers/WB-1/" -> 200 to """{"id":"controller","serialNumber":"WB-1","organization":{"id":"org"},"isAgentOk":true}"""
                "/api/v1/controllers/" -> 200 to """{"count":1,"next":null,"results":[{"id":"controller","serialNumber":"WB-1","isAgentOk":true}]}"""
                else -> 401 to "{}"
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        catalog.refresh(); catalog.select(catalog.view.value.organizations!!.single())
        try { catalog.servicesForTarget(WbSavedTunnel("org", "controller", "WB-1", "Boiler", WbSavedKind.SSH)) { true }; fail() }
        catch (_: WbReauthenticationRequired) { assertTrue(catalog.view.value.reauthentication) }
    }

    @Test fun secondFactorSignalIsSpecificAndErrorsAreSanitized() = runBlocking {
        val api = makeApi { 400 to """{"nonFieldErrors":["sensitive detail"]}""" }
        try { api.login("synthetic@example.invalid", "password-canary", null); fail() }
        catch (e: WbHttpException) { assertTrue(e.needsSecondFactor); assertFalse(e.toString().contains("sensitive")) }
        val bad = makeApi { 401 to """{"detail":"bad password"}""" }
        try { bad.login("synthetic@example.invalid", "password-canary", null); fail() }
        catch (e: WbHttpException) { assertFalse(e.needsSecondFactor) }
    }

    @Test fun signInMatchesProviderRequestAndVerifiesIdentity() = runBlocking {
        val requests = mutableListOf<Request>()
        val bodies = mutableListOf<String>()
        val api = makeApi { request ->
            requests += request
            request.body?.let { body -> bodies += okio.Buffer().also { body.writeTo(it) }.readUtf8() }
            if (request.url.encodedPath.endsWith("/token/")) 200 to """{"access":"a","refresh":"r"}"""
            else if (request.url.encodedPath == "/api/v1/users/me/" && request.header("Authorization") == "Bearer a")
                200 to """{"id":"user-id","email":"person@example.invalid"}"""
            else 401 to "{}"
        }
        val (identity, _) = api.verifySignIn(" Person@Example.Invalid ", "password", null)
        assertEquals("user-id", identity.userId)
        assertEquals("""{"email":"person@example.invalid","password":"password","totpCode":"","recoveryCode":""}""", bodies.single())
        assertEquals("Bearer a", requests.last().header("Authorization"))
    }

    @Test fun signInFailuresIdentifyTheirStageWithoutResponseDetails() = runBlocking {
        suspend fun checkReason(expected: WbSignInReason, handler: (Request) -> Pair<Int, String>) {
            try { makeApi(handler).verifySignIn("a@example.invalid", "secret", null); fail() }
            catch (e: WbSignInFailure) {
                assertEquals(expected, e.reason)
                assertFalse(e.toString().contains("canary"))
            }
        }
        checkReason(WbSignInReason.REJECTED) { 401 to """{"detail":"canary"}""" }
        checkReason(WbSignInReason.SECOND_FACTOR) { 400 to """{"nonFieldErrors":["canary"]}""" }
        checkReason(WbSignInReason.SECOND_FACTOR) { 401 to """{"nonFieldErrors":["canary"]}""" }
        checkReason(WbSignInReason.SERVICE) { 500 to """{"nonFieldErrors":["canary"]}""" }
        checkReason(WbSignInReason.REJECTED) { 400 to """{"password":["canary"]}""" }
        checkReason(WbSignInReason.SERVICE) { 400 to "canary" }
        checkReason(WbSignInReason.SERVICE) { 403 to "canary" }
        checkReason(WbSignInReason.SERVICE) { 500 to "canary" }
        checkReason(WbSignInReason.SERVICE) { 200 to "canary" }
        checkReason(WbSignInReason.ACCOUNT) { request ->
            if (request.url.encodedPath.endsWith("/token/")) 200 to """{"access":"a","refresh":"r"}""" else 401 to "canary"
        }
        checkReason(WbSignInReason.OFFLINE) { throw java.io.IOException("canary") }
    }

    @Test fun reauthenticationReportsStorageFailureAfterVerifiedAccount() = runBlocking {
        val storage = Memory()
        val api = makeApi { request ->
            if (request.url.encodedPath.endsWith("/token/")) 200 to """{"access":"a","refresh":"r"}"""
            else 200 to """{"id":"one","email":"a@example.invalid"}"""
        }
        val failingBox = object : SecretBox {
            override fun seal(plain: String): String = error("canary")
            override fun open(sealed: String) = sealed
            override fun destroy() = Unit
        }
        WbSession(storage, Box(), api).saveInitial(WbIdentity("one", "a@example.invalid"), WbTokens("old", "old"))
        try { WbSession(storage, failingBox, api).signIn("a@example.invalid", "secret"); fail() }
        catch (e: WbSignInFailure) { assertEquals(WbSignInReason.ACTIVATION, e.reason); assertFalse(e.toString().contains("canary")) }
    }

    @Test fun expiredAccessRenewsAndPersistsRotatedTokens() = runBlocking {
        val storage = Memory()
        val calls = mutableListOf<String>()
        val api = makeApi { request ->
            calls += request.url.encodedPath
            when {
                request.url.encodedPath.endsWith("/refresh/") -> 200 to """{"access":"new-access","refresh":"new-refresh"}"""
                request.header("Authorization") == "Bearer old-access" -> 401 to "{}"
                request.header("Authorization") == "Bearer new-access" -> 200 to "[]"
                else -> 403 to "{}"
            }
        }
        val session = WbSession(storage, Box(), api)
        session.saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("old-access", "old-refresh"))
        assertEquals(emptyList<WbOrganization>(), session.request(api::organizations))
        assertEquals(listOf("/api/v1/organizations/", "/api/v1/auth/token/refresh/", "/api/v1/organizations/"), calls)
        assertFalse(storage.text!!.contains("new-access"))
        assertEquals("new-access", WbSession(storage, Box(), api).request { it })
    }

    @Test fun controllersUseBearerWithQueryParameters() = runBlocking {
        val api = makeApi { request ->
            if (request.url.encodedPath == "/api/v1/controllers/" &&
                request.header("Authorization") == "Bearer synthetic-access" &&
                request.url.queryParameter("organization_id") == "org" &&
                request.url.queryParameter("page") == "2" &&
                request.url.queryParameter("search") == "serial")
                200 to """{"count":0,"results":[]}"""
            else 403 to "{}"
        }
        assertEquals(0, api.controllers("synthetic-access", "org", 2, "serial").count)
    }

    @Test fun selectedPagesAlsoAppearInSharedPartialInventory() = runBlocking {
        val api = makeApi { request ->
            when (request.url.encodedPath) {
                "/api/v1/organizations/" -> 200 to """[{"id":"org","name":"Organization"}]"""
                else -> if (request.url.queryParameter("page") == "1")
                    200 to """{"count":2,"next":"https://untrusted.invalid/ignored","results":[{"id":"one","serialNumber":"SN1","description":"First","isAgentOk":true}]}"""
                else 200 to """{"count":2,"next":null,"results":[{"id":"two","serialNumber":"SN2","description":"Second","isAgentOk":false}]}"""
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        assertTrue(catalog.refresh())
        catalog.select(catalog.view.value.organizations!!.single())
        assertEquals(listOf("one"), catalog.state.value.devices!!.map { it.name })
        assertTrue(catalog.state.value.partial)
        catalog.more()
        assertEquals(listOf("SN1", "SN2"), catalog.state.value.devices!!.map { it.serialNumber })
        assertNull(catalog.view.value.nextPage)
        val terminal = WbTerminalTarget("profile", "org", "one", "SN1", "First")
        catalog.leaveOrganization()
        assertTrue(catalog.confirmTerminalController(terminal))
        assertFalse(catalog.confirmTerminalController(terminal.copy(organization = "another")))
        assertFalse(catalog.confirmTerminalController(terminal.copy(serial = "another")))
        assertFalse(catalog.confirmTerminalController(terminal.copy(controller = "two", serial = "SN2")))
        assertTrue(catalog.pullAll())
        assertFalse(catalog.state.value.partial)
    }

    @Test fun controllerConfirmationStopsPagingWhenOwnerLeaves() = runBlocking {
        var allowed = true
        var requests = 0
        val api = makeApi { request ->
            if (request.url.encodedPath == "/api/v1/organizations/") 200 to """[{"id":"org","name":"Org"}]"""
            else {
                requests++
                allowed = false
                200 to """{"count":2,"next":"https://synthetic.invalid/next","results":[]}"""
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        assertTrue(catalog.refresh())
        assertFalse(catalog.confirmTerminalController(WbTerminalTarget("p", "org", "id", "SN", "title")) { allowed })
        assertEquals(1, requests)
        assertFalse(catalog.view.value.reauthentication)
    }

    @Test fun rejectedRefreshRequiresSignInAndDoesNotEraseIdentity() = runBlocking {
        val storage = Memory()
        val api = makeApi { 401 to "{}" }
        val session = WbSession(storage, Box(), api)
        session.saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("access", "refresh"))
        try { session.request(api::organizations); fail() } catch (_: WbReauthenticationRequired) { }
        assertTrue(storage.text!!.contains("one"))
    }
    @Test fun organizationLoadsHeadersThenOnlySelectedThreePages() = runBlocking {
        val requests = mutableListOf<String>()
        val api = makeApi { request ->
            requests += request.url.encodedPath + "?" + request.url.encodedQuery.orEmpty()
            if (request.url.encodedPath == "/api/v1/organizations/") 200 to """[{"id":"org-a","name":"A"},{"id":"org-b","name":"B"}]"""
            else {
                val page = request.url.queryParameter("page")!!.toInt()
                val start = (page - 1) * 100 + 1
                val rows = (start..minOf(start + 99, 201)).joinToString(",") { """{"id":"item-$it","serialNumber":"SN-$it","isAgentOk":true}""" }
                val next = if (page < 3) "\"https://synthetic.invalid/next\"" else "null"
                200 to """{"count":201,"next":$next,"results":[$rows]}"""
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        catalog.refresh()
        assertEquals(1, requests.size)
        catalog.select(catalog.view.value.organizations!!.first())
        assertEquals(100, catalog.view.value.controllers!!.size)
        assertEquals(201, catalog.view.value.counts["org-a"])
        catalog.more(); catalog.more()
        assertEquals(201, catalog.view.value.controllers!!.size)
        assertNull(catalog.view.value.nextPage)
        assertEquals(4, requests.size)
        assertTrue(requests.drop(1).all { "org-a" in it })
    }

    @Test fun scopedRefreshFindsControllerBeyondFirstPage() = runBlocking {
        val pages = mutableListOf<String>()
        val api = makeApi { request ->
            if (request.url.encodedPath == "/api/v1/organizations/") 200 to """[{"id":"org","name":"Organization"}]"""
            else {
                val page = request.url.queryParameter("page").orEmpty(); pages += page
                if (page == "1") 200 to """{"count":201,"next":"https://ignored.invalid/","results":[{"id":"first","serialNumber":"SN1","isAgentOk":true}]}"""
                else 200 to """{"count":201,"next":null,"results":[{"id":"second","serialNumber":"SN2","isAgentOk":true}]}"""
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        catalog.refresh(); catalog.select(catalog.view.value.organizations!!.single()); catalog.more()
        pages.clear()
        val selected = ru.adsrv.frpjump.ui.connections.WbDeviceScope("profile", "org", "second", "SN2")
        catalog.refreshController(selected.organization, selected.name, selected.serial) { true }
        assertEquals(listOf("1", "2"), pages)
        assertNotNull(ru.adsrv.frpjump.ui.connections.wbScopedRow(selected, catalog.view.value))
    }

    @Test fun mixedProfileOperationRefreshesUnvisitedCloudPagesAndExcludesSecrets() = runBlocking {
        ru.adsrv.frpjump.profiles.SyntheticProfileInformation().use { fixture ->
            var denied = false
            val api = makeApi { request ->
                when (request.url.encodedPath) {
                    "/api/v1/organizations/" -> if (denied) 403 to "{}" else 200 to """[{"id":"org","name":"Unvisited"}]"""
                    else -> if (request.url.queryParameter("page") == "1")
                        200 to """{"count":2,"next":"https://synthetic.invalid/page2","results":[{"id":"first","serialNumber":"CLOUD-1","isAgentOk":true}]}"""
                    else 200 to """{"count":2,"next":null,"results":[{"id":"second","serialNumber":"CLOUD-2","description":"Later page","isAgentOk":false}]}"""
                }
            }
            val session = WbSession(Memory(), Box(), api).apply {
                saveInitial(WbIdentity("cloud-user", "synthetic@example.invalid"), WbTokens("secret-access-canary", "secret-refresh-canary"))
            }
            val cloud = WbCatalog(session, api)
            val profile = ru.adsrv.frpjump.profiles.Profile("cloud", "Cloud", "blue", "alias", provider = "wb_cloud")
            val runtime = ru.adsrv.frpjump.profiles.ProfileRuntime(profile.id,
                ru.adsrv.frpjump.store.CredentialStore(Memory(), Box()), java.io.File("synthetic/cloud"),
                kotlinx.coroutines.flow.MutableStateFlow<String?>("work"), fixture.shared, cloud)
            try {
                fixture.state.value = fixture.state.value.copy(
                    index = fixture.state.value.index.copy(profiles = fixture.profiles + profile),
                    runtimes = fixture.runtimes + (profile.id to runtime))
                val tool = ru.adsrv.frpjump.assistant.AssistantProfileInformationTool(fixture.information)
                val result = tool.execute(kotlinx.serialization.json.buildJsonObject { put("query", kotlinx.serialization.json.JsonPrimitive("CLOUD-2")) })
                val found = result.text
                val state = fixture.information.observe().first()
                assertTrue(found.contains("Later page")); assertTrue(found.contains("CLOUD-2"))
                assertFalse(found.contains("secret-access-canary")); assertFalse(found.contains("secret-refresh-canary"))
                assertTrue(state.profiles.first { it.id == "work" }.devices!!.devices!!.any { it.name == "same" })
                assertTrue(state.profiles.first { it.id == "cloud" }.rows.isEmpty())
                denied = true
                val deniedResult = tool.execute(kotlinx.serialization.json.buildJsonObject { })
                assertFalse(deniedResult.text.contains("CLOUD-2"))
                assertNull(fixture.information.observe().first().profiles.first { it.id == "cloud" }.devices!!.devices)
                assertNull(cloud.view.value.organizations)
            } finally { runtime.close() }
        }
    }

    @Test fun admissionIsCheckedForEveryPageBeforeDispatch() = runBlocking {
        var calls = 0
        val api = makeApi { request ->
            calls++
            if (request.url.encodedPath.endsWith("organizations/")) 200 to """[{"id":"org","name":"Org"}]"""
            else 200 to """{"count":2,"next":"https://synthetic.invalid/ignored","results":[{"id":"one","serialNumber":"SN","isAgentOk":true}]}"""
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("one", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        var admitted = 0
        try {
            kotlinx.coroutines.withContext(ru.adsrv.frpjump.agent.SideEffectAdmission { ++admitted < 3 }) { catalog.pullAll() }
            fail("The second page must not dispatch after admission is revoked")
        } catch (_: kotlinx.coroutines.CancellationException) { }
        assertEquals(3, admitted)
        assertEquals(2, calls)
    }

    @Test fun membershipPrunesRevokedRowsBeforeAnotherOrganizationTimesOut() = runBlocking {
        var revoked = false
        val api = makeApi { request ->
            if (request.url.encodedPath.endsWith("organizations/")) {
                200 to if (revoked) """[{"id":"b","name":"B"}]""" else """[{"id":"a","name":"A"},{"id":"b","name":"B"}]"""
            } else {
                val org = request.url.queryParameter("organization_id")
                if (revoked) throw java.io.IOException("synthetic timeout")
                200 to """{"count":1,"results":[{"id":"$org","serialNumber":"serial-$org","isAgentOk":true}]}"""
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("u", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        assertTrue(catalog.pullAll())
        catalog.select(WbOrganization("a", "A"))
        revoked = true
        assertFalse(catalog.pullAll())
        assertNull(catalog.view.value.selected)
        assertEquals(listOf("b"), catalog.state.value.devices!!.map { it.name })
        val part = ru.adsrv.frpjump.profiles.ProfileInformationPart("cloud", "Cloud", "blue", false, true, devices = catalog.state.value, cloud = true)
        val text = ru.adsrv.frpjump.assistant.profileInformationText(ru.adsrv.frpjump.profiles.ProfileInformationState(loaded = true, profiles = listOf(part)))
        assertFalse(text.contains("serial-a")); assertTrue(text.contains("serial-b"))
    }

    @Test fun forbiddenUnselectedOrganizationDoesNotClearSelectedOrganization() = runBlocking {
        var denyA = false
        val api = makeApi { request ->
            if (request.url.encodedPath.endsWith("organizations/")) 200 to """[{"id":"a","name":"A"},{"id":"b","name":"B"}]"""
            else {
                val org = request.url.queryParameter("organization_id")
                if (denyA && org == "a") 403 to "{}" else 200 to """{"count":1,"results":[{"id":"$org","serialNumber":"serial-$org","isAgentOk":true}]}"""
            }
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("u", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        assertTrue(catalog.pullAll())
        catalog.select(WbOrganization("b", "B"))
        denyA = true
        assertFalse(catalog.pullAll())
        assertEquals("b", catalog.view.value.selected?.id)
        assertEquals(listOf("b"), catalog.view.value.controllers!!.map { it.name })
        assertEquals(listOf("b"), catalog.state.value.devices!!.map { it.name })
    }

    @Test fun missingStoredIdentityCannotBeRebound() = runBlocking {
        var calls = 0
        val session = WbSession(Memory(), Box(), makeApi { calls++; 200 to "{}" })
        try { session.signIn("synthetic@example.invalid", "password"); fail() }
        catch (_: WbReauthenticationRequired) { }
        assertEquals(0, calls)
    }

    @Test fun leavingDuringHeldPageImmediatelyDetachesAndLateResponseCannotRestoreIt() = runBlocking {
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val api = makeApi {
            entered.countDown(); release.await()
            200 to """{"count":1,"results":[{"id":"late","serialNumber":"late","isAgentOk":true}]}"""
        }
        val session = WbSession(Memory(), Box(), api).apply { saveInitial(WbIdentity("u", "synthetic@example.invalid"), WbTokens("a", "r")) }
        val catalog = WbCatalog(session, api)
        val work = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch { catalog.select(WbOrganization("a", "A")) }
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            work.cancel()
            catalog.leaveOrganization()
            assertNull(catalog.view.value.selected)
            assertFalse(catalog.view.value.loading)
        } finally {
            release.countDown()
            work.join()
        }
        assertNull(catalog.view.value.selected)
        assertNull(catalog.view.value.controllers)
        assertNull(catalog.state.value.devices)
    }

}
