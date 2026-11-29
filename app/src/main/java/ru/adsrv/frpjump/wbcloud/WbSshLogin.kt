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
    serial: String,
    private val logins: SshLoginMemory,
    private val passwords: SshPasswords,
) {
    private val device = WireJson.encodeToString(listOf(organization, serial))
    private val port = 0

    fun login(): SshLogin = logins.get(device, port)
    fun hasPassword(user: String): Boolean = passwords.has(profile, device, port, user)
    fun password(user: String): String? = passwords.get(profile, device, port, user)
    fun forgetPassword(user: String) = passwords.forget(profile, device, port, user)

    /** Call only after authentication and admission of the native session. */
    fun admitted(user: String, typedPassword: String, remember: Boolean) {
        if (remember && typedPassword.isNotEmpty()) passwords.remember(profile, device, port, user, typedPassword)
        logins.remember(device, port, SshLogin(user, SshAuthMethod.PASSWORD))
    }
}
