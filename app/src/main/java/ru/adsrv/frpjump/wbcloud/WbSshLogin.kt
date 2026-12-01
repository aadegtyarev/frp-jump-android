package ru.adsrv.frpjump.wbcloud

import kotlinx.serialization.encodeToString
import ru.adsrv.frpjump.api.WireJson
import ru.adsrv.frpjump.ssh.SshAuthMethod
import ru.adsrv.frpjump.ssh.SshLogin
import ru.adsrv.frpjump.ssh.SshLoginMemory
import ru.adsrv.frpjump.ssh.SshPasswords

/** Port zero reserves a namespace that cannot overlap a valid FRP connection. */
internal class WbSshLogin(
    private val profile: String,
    organization: String,
    controller: String,
    serial: String,
    private val logins: SshLoginMemory,
    private val passwords: SshPasswords,
) {
    private val device = WireJson.encodeToString(listOf(organization, controller, serial))
    private val legacyDevice = WireJson.encodeToString(listOf(organization, serial))
    private val port = 0

    fun key(user: String): ru.adsrv.frpjump.ssh.SshKeyChoice? = logins.wbKey(device, port, user)
    fun bindingStamp(): Int = logins.changes.value
    fun admittedKey(user: String, key: ru.adsrv.frpjump.ssh.SshKeyChoice, expectedStamp: Int = bindingStamp()): Boolean =
        logins.rememberWbKey(device, port, user, key, expectedStamp)
    fun forgetKey(user: String) = logins.forgetWbKey(device, port, user)
    fun login(): SshLogin = logins.stored(device, port) ?: logins.stored(legacyDevice, port) ?: SshLogin(method = SshAuthMethod.PASSWORD)
    fun automaticLogin(user: String? = null): Pair<String, String>? {
        val login = logins.stored(device, port) ?: return null
        if (user == null && login.method != SshAuthMethod.PASSWORD) return null
        val selected = user ?: login.user
        return passwords.get(profile, device, port, selected)?.let { selected to it }
    }
    fun hasPassword(user: String): Boolean = passwords.has(profile, device, port, user) || passwords.has(profile, legacyDevice, port, user)
    class PasswordChoice(val value: String, val legacy: Boolean)
    fun passwordChoice(user: String): PasswordChoice? = synchronized(passwords) {
        passwords.get(profile, device, port, user)?.let { PasswordChoice(it, false) }
            ?: passwords.get(profile, legacyDevice, port, user)?.let { PasswordChoice(it, true) }
    }
    fun password(user: String): String? = passwordChoice(user)?.value
    fun forgetPassword(user: String) = synchronized(passwords) {
        passwords.forget(profile, device, port, user)
        passwords.forget(profile, legacyDevice, port, user)
    }

    /** Promote a deliberately used legacy password only while the same value is still current. */
    fun admittedSaved(user: String, choice: PasswordChoice) = synchronized(passwords) {
        val exact = passwords.get(profile, device, port, user)
        if (!choice.legacy && exact == choice.value) logins.remember(device, port, SshLogin(user, SshAuthMethod.PASSWORD))
        else if (choice.legacy && exact == null && passwords.get(profile, legacyDevice, port, user) == choice.value) {
            passwords.remember(profile, device, port, user, choice.value)
            logins.remember(device, port, SshLogin(user, SshAuthMethod.PASSWORD))
        }
    }

    /** Call only after authentication and admission of the native session. */
    fun admitted(user: String, typedPassword: String, remember: Boolean) {
        if (remember && typedPassword.isNotEmpty()) passwords.remember(profile, device, port, user, typedPassword)
        logins.remember(device, port, SshLogin(user, SshAuthMethod.PASSWORD))
    }
}
