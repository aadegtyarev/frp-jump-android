package ru.adsrv.frpjump.ui.profiles

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import ru.adsrv.frpjump.ui.AppTheme
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.ui.FormCard
import ru.adsrv.frpjump.ui.FormScreen

/** A profile's name and colour. */
@Composable
fun ProfileEditScreen(vm: ProfileEditViewModel, onBack: () -> Unit, item: ProfileItem? = null, forget: ForgetState? = null, onForget: (() -> Unit)? = null) {
    var confirm by remember { mutableStateOf(false) }
    val state by vm.state.collectAsStateWithLifecycle()
    val forgetting = forget?.busy == true
    androidx.activity.compose.BackHandler(enabled = forgetting) { }
    FormScreen(
        title = item?.name ?: stringResource(R.string.name_and_color),
        action = stringResource(R.string.save),
        busy = state.saving || forgetting,
        onAction = { vm.save(onBack) },
        onBack = { if (!forgetting) onBack() },
        error = state.error,
    ) {
        FormCard(title = null) {
            ProfileNameField(state.name, vm::onName, state.nameError, enabled = !state.saving && !forgetting)
            ProfileColorPicker(state.color, vm::onColor, enabled = !state.saving && !forgetting)
        }
        if (item != null && onForget != null) FormCard(title = null) {
            TextButton(onClick = { confirm = true }, enabled = item.serverLoaded && forget?.busy != true && !state.saving) {
                if (forget?.busy == true) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.forget_profile), color = AppTheme.colors.error)
            }
            Text(forget?.error ?: stringResource(if (item.cloud) R.string.forget_text_local else R.string.forget_profile_hint), color = if (forget?.error != null) AppTheme.colors.error else AppTheme.colors.muted)
        }
    }
    if (confirm && item != null && onForget != null) ForgetProfileDialog(item, forget?.busy == true,
        onConfirm = { confirm = false; onForget() }, onDismiss = { confirm = false })
}

/** The profile's name, its problem right under it. */
@Composable
fun ProfileNameField(value: String, onChange: (String) -> Unit, error: String?, enabled: Boolean) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.profile_name)) },
        singleLine = true,
        enabled = enabled,
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth(),
    )
}
