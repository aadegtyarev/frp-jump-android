package ru.adsrv.frpjump.wbcloud

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okhttp3.RequestBody.Companion.toRequestBody
import ru.adsrv.frpjump.agent.admitSideEffect
import ru.adsrv.frpjump.agent.blockingCancellable
import ru.adsrv.frpjump.api.WireJson
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable
data class WbTokens(val access: String, val refresh: String) {
    override fun toString() = "WbTokens(redacted)"
}

@Serializable
private data class LoginRequest(val email: String, val password: String, val totpCode: String, val recoveryCode: String)
@Serializable
private data class RefreshRequest(val refresh: String)
@Serializable
private data class RefreshResponse(val access: String, val refresh: String? = null)
@Serializable
data class WbUser(val id: String, val email: String)
@Serializable
data class WbOrganization(val id: String, val name: String)
@Serializable
data class WbController(val id: String, val serialNumber: String, val description: String? = null, val isAgentOk: Boolean)
@Serializable
private data class ControllerTunnelAccess(val tunnelRedirectUrl: String? = null)
@Serializable
data class WbControllerOrganization(val id: String)
@Serializable
data class WbControllerDetail(val id: String, val serialNumber: String, val organization: WbControllerOrganization, val isAgentOk: Boolean)
@Serializable
data class WbControllerPage(val count: Int, val next: String? = null, val results: List<WbController>)

@Serializable
data class WbService(val id: String, val port: Int, val name: String = "", val displayName: String)
@Serializable
private data class WbServiceRequest(val port: Int, val name: String = "")

@Serializable
private data class WbGrafanaReadiness(val isGrafanaReady: Boolean)
@Serializable
private data class WbGrafanaRequest(@SerialName("org_id") val organization: String)
@Serializable
private data class WbGrafanaNonce(val nonce: String)

/** Status only: neither server responses nor credentials enter UI or assistant errors. */
class WbHttpException(val status: Int, val needsSecondFactor: Boolean = false, val validationError: Boolean = false) : Exception("WB Cloud HTTP $status")

enum class WbSignInReason { SECOND_FACTOR, REJECTED, OFFLINE, SERVICE, ACCOUNT, ACTIVATION }
class WbSignInFailure(val reason: WbSignInReason) : Exception("WB Cloud sign-in: $reason")

/** All endpoints are constructed from one fixed origin; redirects are never followed. */
class WbCloudApi internal constructor(
    private val origin: HttpUrl,
    client: OkHttpClient,
) {
    constructor() : this(
        "https://wirenboard.cloud/".toHttpUrl(),
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build(),
    )

    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    suspend fun login(email: String, password: String, code: String?): WbTokens {
        val value = code?.trim()?.takeIf { it.isNotEmpty() }
        val body = LoginRequest(email.trim().lowercase(), password, value?.takeIf { it.length == 6 }.orEmpty(), value?.takeIf { it.length != 6 }.orEmpty())
        return WireJson.decodeFromString(call(request("auth", "token").post(WireJson.encodeToString(body).toRequestBody(JSON)).build(), login = true))
    }

    suspend fun verifySignIn(email: String, password: String, code: String?): Pair<WbIdentity, WbTokens> {
        val tokens = try {
            login(email, password, code).also { require(it.access.isNotBlank() && it.refresh.isNotBlank()) }
        } catch (e: CancellationException) { throw e }
        catch (e: WbHttpException) {
            throw WbSignInFailure(if (e.needsSecondFactor && e.status in 400..499) WbSignInReason.SECOND_FACTOR
                else if (e.status == 401 || (e.status == 400 && e.validationError)) WbSignInReason.REJECTED else WbSignInReason.SERVICE)
        } catch (e: IOException) { throw WbSignInFailure(WbSignInReason.OFFLINE) }
        catch (e: Exception) { throw WbSignInFailure(WbSignInReason.SERVICE) }
        val user = try {
            user(tokens.access).also { require(it.id.isNotBlank() && it.email.isNotBlank()) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { throw WbSignInFailure(WbSignInReason.ACCOUNT) }
        return WbIdentity(user.id, user.email) to tokens
    }

    suspend fun refresh(refresh: String): WbTokens {
        val result = WireJson.decodeFromString<RefreshResponse>(
            call(request("auth", "token", "refresh").post(WireJson.encodeToString(RefreshRequest(refresh)).toRequestBody(JSON)).build()),
        )
        return WbTokens(result.access, result.refresh ?: refresh)
    }

    suspend fun user(access: String): WbUser = WireJson.decodeFromString(call(authorized(access, "users", "me").get().build()))
    suspend fun organizations(access: String): List<WbOrganization> = WireJson.decodeFromString(call(authorized(access, "organizations").get().build()))
    suspend fun controllers(access: String, organizationId: String, page: Int, search: String = ""): WbControllerPage {
        val url = endpoint("controllers").newBuilder().addQueryParameter("organization_id", organizationId)
            .addQueryParameter("page", page.toString()).addQueryParameter("page_size", "100")
            .apply { if (search.isNotBlank()) addQueryParameter("search", search) }.build()
        return WireJson.decodeFromString(call(authorized(access, url).get().build()))
    }

    suspend fun services(access: String, serial: String): List<WbService> =
        WireJson.decodeFromString(call(authorized(access, "controllers", serial, "services").get().build()))

    suspend fun addService(access: String, serial: String, port: Int, name: String): WbService =
        WireJson.decodeFromString(call(authorized(access, "controllers", serial, "services")
            .post(oneShot(WireJson.encodeToString(WbServiceRequest(port, name)).toRequestBody(JSON))).build()))

    suspend fun controller(access: String, serial: String): WbControllerDetail =
        WireJson.decodeFromString(call(authorized(access, "controllers", serial).get().build()))

    suspend fun grafanaReady(access: String, organization: String): Boolean =
        WireJson.decodeFromString<WbGrafanaReadiness>(call(authorized(access, "organizations", organization, "grafana-access").get().build())).isGrafanaReady

    suspend fun grafanaNonce(access: String, organization: String): String =
        WireJson.decodeFromString<WbGrafanaNonce>(call(authorized(access, "grafana-session-start")
            .post(oneShot(WireJson.encodeToString(WbGrafanaRequest(organization)).toRequestBody(JSON))).build())).nonce

    suspend fun webUrl(access: String, serial: String, kind: WbWebKind = WbWebKind.HOME_UI): String? = WireJson.decodeFromString<ControllerTunnelAccess>(
        call(authorized(access, "controllers", serial, "tcp-tunnels", kind.service).post(ByteArray(0).toRequestBody(null)).build()),
    ).tunnelRedirectUrl

    private fun oneShot(body: RequestBody): RequestBody = object : RequestBody() {
        override fun contentType() = body.contentType()
        override fun contentLength() = body.contentLength()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    }

    private fun endpoint(vararg path: String): HttpUrl = origin.newBuilder().addPathSegments("api/v1")
        .apply { path.forEach { addPathSegment(it) }; addPathSegment("") }.build()
    private fun request(vararg path: String) = Request.Builder().url(endpoint(*path))
    private fun authorized(access: String, vararg path: String) = authorized(access, endpoint(*path))
    private fun authorized(access: String, url: HttpUrl) = Request.Builder().url(url).header("Authorization", "Bearer $access")

    private suspend fun call(request: Request, login: Boolean = false): String {
        admitSideEffect(request.url.pathSegments.lastOrNull { it.isNotEmpty() }.orEmpty())
        val call = http.newCall(request)
        return blockingCancellable(call::cancel) {
            val response = try { call.execute() } catch (e: RuntimeException) { throw IOException("WB Cloud request failed", e) }
            response.use {
                val body = it.body?.string() ?: throw IOException("Empty WB Cloud response")
                if (!it.isSuccessful) {
                    val needsSecondFactor = login && runCatching {
                        (WireJson.parseToJsonElement(body).jsonObject["nonFieldErrors"] as? JsonArray)?.isNotEmpty() == true
                    }.getOrDefault(false)
                    val validationError = login && it.code == 400 && runCatching {
                        val fields = WireJson.parseToJsonElement(body).jsonObject
                        listOf("email", "password", "totpCode", "recoveryCode", "nonFieldErrors")
                            .any { key -> (fields[key] as? JsonArray)?.isNotEmpty() == true }
                    }.getOrDefault(false)
                    throw WbHttpException(it.code, needsSecondFactor, validationError)
                }
                body
            }
        }
    }

    private companion object { val JSON = "application/json".toMediaType() }
}
