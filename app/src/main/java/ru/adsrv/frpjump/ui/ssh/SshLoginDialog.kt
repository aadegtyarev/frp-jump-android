package ru.adsrv.frpjump.ui.ssh

import ru.adsrv.frpjump.wbcloud.WbTerminalAuth
import ru.adsrv.frpjump.ui.AppAlertDialog
import ru.adsrv.frpjump.ui.settings.keySummary
import ru.adsrv.frpjump.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ru.adsrv.frpjump.ssh.SshAuthMethod
import ru.adsrv.frpjump.ssh.SshLogin
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ui.Field
import ru.adsrv.frpjump.ui.SecretField
import ru.adsrv.frpjump.ui.Segmented
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

class WbLoginDialog(
    val onConnect: (String, WbTerminalAuth, Boolean) -> Unit,
    val hasPasswordToForget: (String) -> Boolean,
    val onForgetPassword: (String) -> Unit,
    val onUserChanged: (String) -> Unit = {},
    val busy: Boolean = false,
    val keys: List<ru.adsrv.frpjump.ssh.SshKeyChoice> = emptyList(),
    val onKey: (String, ru.adsrv.frpjump.ssh.SshKeyChoice, Boolean) -> Unit = { _, _, _ -> },
    val onKeyMode: () -> Unit = {},
    val hasKeyToForget: (String) -> Boolean = { false },
    val onForgetKey: (String) -> Unit = {},
)

/**
 * User name (remembered per device and port), then the app's keys or a
 * password. A password is kept only if "Remember" is ticked; an empty
 * field with a remembered password uses that one. [passwordOnly] asks for
 * a password just once ("Use key login"): no method, nothing to remember,
 * [note] says what for, [problem] what went wrong the last time.
 */
@Composable
fun SshLoginDialog(
    target: String,
    initial: SshLogin,
    hasRememberedPassword: (user: String) -> Boolean,
    onConnect: (user: String, method: SshAuthMethod, password: String, remember: Boolean) -> Unit,
    onDismiss: () -> Unit,
    title: String? = null,
    passwordOnly: Boolean = false,
    note: String? = null,
    problem: String? = null,
    confirmLabel: String? = null,
    ephemeral: Boolean = false,
    wb: WbLoginDialog? = null,
) {
    val transient = ephemeral || wb != null
    var user by if (transient) remember { mutableStateOf(initial.user) } else rememberSaveable { mutableStateOf(initial.user) }
    var method by if (transient) remember { mutableStateOf(if (passwordOnly) SshAuthMethod.PASSWORD else initial.method) }
        else rememberSaveable { mutableStateOf(if (passwordOnly) SshAuthMethod.PASSWORD else initial.method) }
    var password by remember { mutableStateOf("") }
    LaunchedEffect(user) { wb?.onUserChanged?.invoke(user) }
    LaunchedEffect(method) { if (method == SshAuthMethod.KEY) wb?.onKeyMode?.invoke() }
    val remembered = method == SshAuthMethod.PASSWORD && hasRememberedPassword(user)
    // Ticked unless the owner unticks it: the password is sealed on the phone, and typing it every time is what was asked not to be.
    var remember by if (transient) remember { mutableStateOf(wb == null) } else rememberSaveable { mutableStateOf(true) }
    var rememberKey by remember { mutableStateOf(false) }
    var selectedKey by remember { mutableStateOf<ru.adsrv.frpjump.ssh.SshKeyChoice?>(null) }
    var pendingKey by remember { mutableStateOf<ru.adsrv.frpjump.ssh.SshKeyChoice?>(null) }
    val ready = user.isNotBlank() && (if (method == SshAuthMethod.KEY) wb == null || selectedKey != null else password.isNotEmpty() || remembered)
    val autofill = LocalAutofillManager.current
    // Removed by its screen (the tunnel went, the session closed): the fill session ends with it.
    // After commit() this is a no-op.
    DisposableEffect(autofill) { onDispose { autofill?.cancel() } }
    // A password typed (or filled in) and sent: the password manager may offer to save it.
    // The dialog closes on Connect, before the login is tried; nothing else to offer then.
    val connect = connect@{
        if (!transient && method == SshAuthMethod.PASSWORD && password.isNotEmpty()) autofill?.commit() else autofill?.cancel()
        if (wb != null) {
            if (method == SshAuthMethod.KEY) {
                pendingKey = selectedKey ?: return@connect
            } else wb.onConnect(user, WbTerminalAuth.Password(password), remember)
        } else onConnect(user, method, password, if (ephemeral) false else remember)
    }
    val dismiss = {
        autofill?.cancel()
        onDismiss()
    }
    AppAlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title ?: stringResource(R.string.ssh_login_title, target), fontSize = 20.sp, fontWeight = FontWeight.Bold) },
        text = {
            // The text slot of the dialog does not scroll and clips what does not fit (landscape, 200% font): the body scrolls, the buttons stay.
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Field(
                    label = stringResource(R.string.ssh_user),
                    value = user,
                    onValueChange = { user = it.trim() },
                    keyboard = KeyboardType.Ascii,
                    contentType = if (transient) null else ContentType.Username,
                )
                if (!passwordOnly) {
                    Segmented(
                        options = listOf(SshAuthMethod.KEY, SshAuthMethod.PASSWORD),
                        selected = method,
                        label = { stringResource(if (it == SshAuthMethod.KEY) R.string.ssh_method_key else R.string.ssh_method_password) },
                        onPick = { method = it },
                    )
                }
                note?.let { Text(it, fontSize = 13.sp, color = AppTheme.colors.muted) }
                if (method == SshAuthMethod.KEY) {
                    if (wb == null) Text(
                        stringResource(R.string.ssh_login_key_hint, stringResource(R.string.ssh_keys)),
                        fontSize = 13.sp, color = AppTheme.colors.muted,
                    ) else {
                        KeyChoiceRows(wb.keys, selectedKey) { selectedKey = it }
                        if (wb.hasKeyToForget(user)) TextButton(onClick = { wb.onForgetKey(user) }) { Text(stringResource(R.string.wb_forget_key)) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = rememberKey, onCheckedChange = { rememberKey = it })
                            Text(stringResource(R.string.wb_remember_key))
                        }
                    }
                } else {
                    SecretField(
                        password,
                        { password = it },
                        stringResource(R.string.ssh_method_password),
                        saved = stringResource(R.string.ssh_password_saved).takeIf { remembered },
                        savedSpoken = stringResource(R.string.ssh_password_saved_spoken, stringResource(R.string.ssh_method_password)),
                        contentType = if (transient) null else ContentType.Password,
                        noPersonalizedLearning = transient,
                    )
                    if (!passwordOnly || wb != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = remember, onCheckedChange = { remember = it })
                            Text(stringResource(R.string.ssh_remember_password))
                        }
                    }
                    if (wb != null && wb.hasPasswordToForget(user)) {
                        TextButton(onClick = { wb.onForgetPassword(user) }) { Text(stringResource(R.string.wb_forget_password)) }
                    }
                }
                problem?.let { Text(it, fontSize = 13.sp, color = AppTheme.colors.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = ready && wb?.busy != true, onClick = connect) { Text(confirmLabel ?: stringResource(R.string.connect)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
    pendingKey?.let { choice ->
        AppAlertDialog(onDismissRequest = { pendingKey = null },
            title = { Text(stringResource(R.string.wb_key_consent_title)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.wb_key_consent, keyTitle(choice.slot), target, user, keySummary(choice.publicLine).orEmpty()))
                Text(stringResource(if (rememberKey) R.string.wb_key_will_remember else R.string.wb_key_once), modifier = Modifier.padding(top = 12.dp))
            } },
            confirmButton = { TextButton(onClick = { pendingKey = null; wb?.onKey?.invoke(user, choice, rememberKey) }) { Text(stringResource(R.string.key_transfer_continue)) } },
            dismissButton = { TextButton(onClick = { pendingKey = null }) { Text(stringResource(R.string.cancel)) } })
    }

}
