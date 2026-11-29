package ru.adsrv.frpjump.ui.ssh

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.adsrv.frpjump.wbcloud.WbTerminalAuth
import ru.adsrv.frpjump.ui.AppAlertDialog
import ru.adsrv.frpjump.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
    val keyDisclosure: Int = R.string.wb_key_disclosure,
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
    val remembered = method == SshAuthMethod.PASSWORD && hasRememberedPassword(user)
    // Ticked unless the owner unticks it: the password is sealed on the phone, and typing it every time is what was asked not to be.
    var remember by if (transient) remember { mutableStateOf(wb == null) } else rememberSaveable { mutableStateOf(true) }
    var keyBytes by remember { mutableStateOf<ByteArray?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var keyProblem by remember { mutableStateOf(false) }
    var keyGeneration by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val picker = if (wb != null) rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val generation = ++keyGeneration
            keyBytes = null
            keyProblem = false
            scope.launch {
                val bytes = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            val output = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(4096)
                            while (output.size() <= 16 * 1024) {
                                val count = stream.read(buffer, 0, minOf(buffer.size, 16 * 1024 + 1 - output.size()))
                                if (count < 0) break
                                if (count == 0) break
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray().also { WbTerminalAuth.PrivateKey(it) }
                        }
                    }.getOrNull()
                }
                if (generation == keyGeneration) {
                    keyBytes = bytes
                    keyProblem = bytes == null
                }
            }
        }
    } else null
    val ready = user.isNotBlank() && (if (method == SshAuthMethod.KEY) wb == null || keyBytes != null else password.isNotEmpty() || remembered)
    val autofill = LocalAutofillManager.current
    // Removed by its screen (the tunnel went, the session closed): the fill session ends with it.
    // After commit() this is a no-op.
    DisposableEffect(autofill) { onDispose { autofill?.cancel() } }
    // A password typed (or filled in) and sent: the password manager may offer to save it.
    // The dialog closes on Connect, before the login is tried; nothing else to offer then.
    val connect = connect@{
        if (!transient && method == SshAuthMethod.PASSWORD && password.isNotEmpty()) autofill?.commit() else autofill?.cancel()
        if (wb != null) {
            val auth = if (method == SshAuthMethod.KEY) {
                val bytes = keyBytes ?: return@connect
                WbTerminalAuth.PrivateKey(bytes, passphrase.ifEmpty { null })
            } else WbTerminalAuth.Password(password)
            wb.onConnect(user, auth, remember)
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
                        Text(stringResource(wb.keyDisclosure), fontSize = 13.sp, color = AppTheme.colors.muted)
                        TextButton(onClick = {
                            try { picker?.launch(arrayOf("*/*")) } catch (_: ActivityNotFoundException) { keyProblem = true }
                        }) { Text(stringResource(if (keyBytes == null) R.string.wb_key_choose else R.string.wb_key_chosen)) }
                        SecretField(passphrase, { passphrase = it }, stringResource(R.string.wb_key_passphrase),
                            contentType = null, noPersonalizedLearning = true)
                        if (keyProblem) Text(stringResource(R.string.wb_key_invalid), color = AppTheme.colors.error)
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
}
