package ru.adsrv.frpjump.wbcloud

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import ru.adsrv.frpjump.api.WireJson
import ru.adsrv.frpjump.store.SecretBox
import ru.adsrv.frpjump.store.TextStorage

@Serializable
private data class StoredWbSession(val userId: String, val email: String, val access: String, val refresh: String)

data class WbIdentity(val userId: String, val email: String)
class WbReauthenticationRequired : Exception("WB Cloud sign-in required")
class WbWrongAccount : Exception("Different WB Cloud account")

/** A profile's tokens share its Keystore key; storage never contains plaintext tokens. */
class WbSession(private val storage: TextStorage, private val box: SecretBox, private val api: WbCloudApi) {
    private val mutex = Mutex()
    private var cached: Pair<WbIdentity, WbTokens>? = null
    private var closed = false

    fun identity(): WbIdentity? = storage.read()?.let {
        val saved = WireJson.decodeFromString<StoredWbSession>(it)
        WbIdentity(saved.userId, saved.email)
    }

    private fun read(): Pair<WbIdentity, WbTokens>? {
        cached?.let { return it }
        val stored = storage.read()?.let { WireJson.decodeFromString<StoredWbSession>(it) } ?: return null
        if (stored.access.isEmpty() || stored.refresh.isEmpty()) throw WbReauthenticationRequired()
        val tokens = try { WbTokens(box.open(stored.access), box.open(stored.refresh)) } catch (e: Exception) {
            if (ru.adsrv.frpjump.store.isPermanentLoss(e)) throw WbReauthenticationRequired()
            throw e
        }
        return (WbIdentity(stored.userId, stored.email) to tokens).also { cached = it }
    }

    private fun save(identity: WbIdentity, tokens: WbTokens) {
        storage.write(WireJson.encodeToString(StoredWbSession(identity.userId, identity.email, box.seal(tokens.access), box.seal(tokens.refresh))))
        cached = identity to tokens
    }

    fun saveInitial(identity: WbIdentity, tokens: WbTokens) {
        check(storage.read() == null)
        save(identity, tokens)
    }

    suspend fun signIn(email: String, password: String, code: String? = null): WbIdentity = withContext(Dispatchers.IO) { mutex.withLock {
        check(!closed)
        val old = try { identity() } catch (e: CancellationException) { throw e } catch (e: Exception) { throw WbSignInFailure(WbSignInReason.ACTIVATION) }
            ?: throw WbReauthenticationRequired()
        val (identity, tokens) = api.verifySignIn(email, password, code)
        if (old.userId != identity.userId) throw WbWrongAccount()
        coroutineContext.ensureActive()
        try { save(identity, tokens) } catch (e: CancellationException) { throw e } catch (e: Exception) { throw WbSignInFailure(WbSignInReason.ACTIVATION) }
        identity
    } }

    suspend fun prepareForget(keepIdentity: Boolean) = withContext(Dispatchers.IO) { mutex.withLock {
        val saved = if (keepIdentity) storage.read()?.let { WireJson.decodeFromString<StoredWbSession>(it) } else null
        cached = null
        if (saved != null) storage.write(WireJson.encodeToString(saved.copy(access = "", refresh = ""))) else storage.delete()
        box.destroy()
        closed = !keepIdentity
    } }

    suspend fun <T> request(block: suspend (String) -> T): T = withContext(Dispatchers.IO) { mutex.withLock {
        check(!closed)
        val (identity, tokens) = read() ?: throw WbReauthenticationRequired()
        try {
            block(tokens.access)
        } catch (e: WbHttpException) {
            if (e.status != 401) throw e
            val renewed = try { api.refresh(tokens.refresh) } catch (failure: WbHttpException) {
                if (failure.status == 401 || failure.status == 403) throw WbReauthenticationRequired()
                throw failure
            }
            save(identity, renewed)
            try { block(renewed.access) } catch (failure: WbHttpException) {
                if (failure.status == 401) throw WbReauthenticationRequired()
                throw failure
            }
        }
    } }
}
