package ru.adsrv.frpjump.ssh

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import ru.adsrv.frpjump.api.WireJson
import ru.adsrv.frpjump.store.TextStorage

@Serializable
enum class SshAuthMethod {
    @SerialName("key") KEY,
    @SerialName("password") PASSWORD,
}

/** What the login dialog offers for a device and port. */
@Serializable
data class SshLogin(val user: String = DEFAULT_USER, val method: SshAuthMethod = SshAuthMethod.KEY) {
    companion object {
        /** Wiren Board controllers log in as root. */
        const val DEFAULT_USER = "root"
    }
}

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
private data class StoredLogin(
    val user: String = SshLogin.DEFAULT_USER,
    val method: SshAuthMethod = SshAuthMethod.KEY,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val wbKeys: Map<String, SshKeyChoice> = emptyMap(),
) {
    fun login() = SshLogin(user, method)
}

/** The last user name and auth method per (device, port). Passwords are not kept here. */
class SshLoginMemory(private val storage: TextStorage) {
    private var unreadable = false
    private var logins: Map<String, Map<String, StoredLogin>> = read()

    /** False while the stored logins could not be read (they then show as none): what a decision bound to them must not trust. A write or a wipe makes it true again. */
    val readable: Boolean @Synchronized get() = !unreadable

    private val _changes = MutableStateFlow(0)

    /** Counts the changes, so a screen that shows a method follows it. */
    val changes: StateFlow<Int> = _changes

    @Synchronized
    fun get(device: String, port: Int): SshLogin = stored(device, port) ?: SshLogin()

    /** The login kept for [device]:[port]; null when none was ever chosen there (the dialog asks then). */
    @Synchronized
    fun stored(device: String, port: Int): SshLogin? = logins[device]?.get(port.toString())?.login()

    @Synchronized
    fun remember(device: String, port: Int, login: SshLogin) {
        val current = logins[device]?.get(port.toString()) ?: StoredLogin()
        save(device, port, current.copy(user = login.user.trim().ifEmpty { SshLogin.DEFAULT_USER }, method = login.method))
    }

    @Synchronized
    fun wbKey(device: String, port: Int, user: String): SshKeyChoice? = logins[device]?.get(port.toString())?.wbKeys?.get(user)

    @Synchronized
    fun rememberWbKey(device: String, port: Int, user: String, key: SshKeyChoice, expectedStamp: Int): Boolean {
        if (_changes.value != expectedStamp) return false
        val current = logins[device]?.get(port.toString()) ?: StoredLogin()
        save(device, port, current.copy(user = user.trim().ifEmpty { SshLogin.DEFAULT_USER }, method = SshAuthMethod.KEY,
            wbKeys = current.wbKeys + (user to key)))
        return true
    }

    @Synchronized
    fun forgetWbKey(device: String, port: Int, user: String) {
        val current = logins[device]?.get(port.toString()) ?: return
        if (user in current.wbKeys) save(device, port, current.copy(wbKeys = current.wbKeys - user))
    }

    private fun save(device: String, port: Int, record: StoredLogin) {
        val value = logins + (device to (logins[device].orEmpty() + (port.toString() to record)))
        storage.write(WireJson.encodeToString(value))
        logins = value
        unreadable = false
        _changes.value++
    }

    @Synchronized
    fun wipe() {
        storage.delete()
        logins = emptyMap()
        unreadable = false
        _changes.value++
    }

    private fun read(): Map<String, Map<String, StoredLogin>> =
        runCatching { storage.read()?.let { WireJson.decodeFromString<Map<String, Map<String, StoredLogin>>>(it) } }
            .onFailure { unreadable = true }.getOrNull().orEmpty()
}
