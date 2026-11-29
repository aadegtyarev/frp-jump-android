package ru.adsrv.frpjump.ui.enroll

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.launch
import ru.adsrv.frpjump.FrpJumpApp
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.ui.FormCard
import ru.adsrv.frpjump.ui.FormScreen
import ru.adsrv.frpjump.ui.SecretField
import ru.adsrv.frpjump.wbcloud.*

@Composable
fun WbSignIn(onBack: () -> Unit, onDone: () -> Unit, reauthenticate: WbCatalog? = null, authenticate: (suspend (String, String, String?) -> Unit)? = null, activate: (suspend () -> Unit)? = null) {
    val app = LocalContext.current.applicationContext as FrpJumpApp
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var secondFactor by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var committing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var work by remember { mutableStateOf<Job?>(null) }
    val back = {
        if (!committing) {
            work?.cancel()
            if (secondFactor) { secondFactor = false; code = ""; error = null } else onBack()
        }
    }
    DisposableEffect(Unit) { onDispose { work?.cancel() } }
    BackHandler { back() }
    FormScreen(title = if (secondFactor) stringResource(R.string.wb_confirm_title) else "WB Cloud", action = stringResource(if (secondFactor) R.string.wb_confirm else R.string.wb_sign_in), busy = busy,
        onBack = if (committing) null else back, actionEnabled = !busy && email.isNotBlank() && password.isNotEmpty() && (!secondFactor || code.isNotBlank()),
        onAction = {
            busy = true
            error = null
            work = scope.launch {
                try {
                    val commit: (suspend () -> Unit)? = if (authenticate != null) {
                        authenticate(email, password, code.takeIf { secondFactor })
                        activate
                    } else if (reauthenticate == null) {
                        val api = WbCloudApi()
                        val tokens = api.login(email, password, code.takeIf { secondFactor })
                        val user = api.user(tokens.access)
                        val commitAction: suspend () -> Unit = { app.profiles.enrollCloud(WbIdentity(user.id, user.email), tokens); Unit }
                        commitAction
                    } else {
                        reauthenticate.signIn(email, password, code.takeIf { secondFactor })
                        null
                    }
                    if (commit != null) {
                        coroutineContext.ensureActive()
                        committing = true
                        commit()
                    }
                    password = ""; code = ""
                    onDone()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (e is WbHttpException && e.needsSecondFactor && !secondFactor) secondFactor = true
                    else error = when (e) {
                        is WbWrongAccount -> R.string.wb_wrong_account
                        is java.io.IOException -> R.string.wb_offline
                        else -> R.string.wb_login_failed
                    }
                } finally { committing = false; busy = false }
            }
        }) {
        FormCard(title = null) {
            if (!secondFactor) {
                OutlinedTextField(email, { email = it }, label = { Text(stringResource(R.string.wb_email)) },
                    singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
                SecretField(password, { password = it }, stringResource(R.string.wb_password), noPersonalizedLearning = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
            } else {
                Text(stringResource(R.string.wb_second_factor))
                SecretField(code, { code = it }, stringResource(R.string.wb_code), noPersonalizedLearning = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
            }
            error?.let { Text(stringResource(it)) }
        }
    }
}
