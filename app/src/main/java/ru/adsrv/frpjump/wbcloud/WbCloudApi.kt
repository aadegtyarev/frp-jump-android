package ru.adsrv.frpjump.wbcloud

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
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
private data class LoginRequest(val email: String, val password: String, val totpCode: String? = null, val recoveryCode: String? = null)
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
data class WbControllerPage(val count: Int, val next: String? = null, val results: List<WbController>)

/** Status only: neither server responses nor credentials enter UI or assistant errors. */
class WbHttpException(val status: Int, val needsSecondFactor: Boolean = false) : Exception("WB Cloud HTTP $status")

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
        val body = LoginRequest(email.trim(), password, value?.takeIf { it.length == 6 }, value?.takeIf { it.length != 6 })
        return WireJson.decodeFromString(call(request("auth", "token").post(WireJson.encodeToString(body).toRequestBody(JSON)).build(), login = true))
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
        return WireJson.decodeFromString(call(Request.Builder().url(url).header("Authorization", "Token $access").get().build()))
    }

    private fun endpoint(vararg path: String): HttpUrl = origin.newBuilder().addPathSegments("api/v1")
        .apply { path.forEach { addPathSegment(it) }; addPathSegment("") }.build()
    private fun request(vararg path: String) = Request.Builder().url(endpoint(*path))
    private fun authorized(access: String, vararg path: String) = request(*path).header("Authorization", "Token $access")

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
                    throw WbHttpException(it.code, needsSecondFactor)
                }
                body
            }
        }
    }

    private companion object { val JSON = "application/json".toMediaType() }
}
