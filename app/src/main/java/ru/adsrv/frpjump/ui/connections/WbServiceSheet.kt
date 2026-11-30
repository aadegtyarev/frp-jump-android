package ru.adsrv.frpjump.ui.connections

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.ui.AppModalBottomSheet
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ui.Field
import ru.adsrv.frpjump.ui.SheetHeader
import ru.adsrv.frpjump.wbcloud.WbService
import ru.adsrv.frpjump.wbcloud.validWbServicePort

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WbServiceSheet(device: String, services: List<WbService>, busy: Boolean, uncertain: Boolean, refreshing: Boolean, available: Boolean,
    onDismiss: () -> Unit, onSave: (Int, String) -> Unit, onRefresh: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var port by rememberSaveable(device) { mutableStateOf("") }
    var name by rememberSaveable(device) { mutableStateOf("") }
    val number = port.toIntOrNull()
    val duplicate = number != null && services.any { it.port == number }
    val valid = number != null && validWbServicePort(number) && !duplicate && services.size < 20
    val colors = AppTheme.colors
    AppModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = sheet, containerColor = colors.card) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp).navigationBarsPadding().imePadding(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            SheetHeader(sheet, onDismiss, enabled = !busy) {
                Column { Text(stringResource(R.string.wb_new_web_service), color = colors.ink, fontSize = 20.sp); Text(device, color = colors.muted, fontSize = 13.sp) }
            }
            Field(label = stringResource(R.string.wb_web_service_port), value = port,
                onValueChange = { port = it.filter(Char::isDigit).take(5) }, modifier = Modifier.testTag("wb_service_port"),
                enabled = !busy, mono = true, keyboard = KeyboardType.Number,
                problem = if (port.isNotEmpty() && !valid) stringResource(if (services.size >= 20) R.string.wb_web_service_limit else if (duplicate) R.string.wb_web_service_taken else R.string.wb_web_service_invalid) else null)
            Field(label = stringResource(R.string.wb_web_service_name), value = name, onValueChange = { name = it.take(64) },
                modifier = Modifier.testTag("wb_service_name"), enabled = !busy)
            if (!available) Text(stringResource(R.string.wb_controller_unavailable), color = colors.error)
            if (uncertain) {
                Text(stringResource(R.string.wb_web_service_save_uncertain), color = colors.error)
                TextButton(onClick = onRefresh, enabled = available && !busy && !refreshing, modifier = Modifier.testTag("wb_service_refresh")) { Text(stringResource(R.string.wb_web_services_refresh)) }
            }
            Button(onClick = { number?.let { onSave(it, name.trim()) } }, modifier = Modifier.fillMaxWidth().testTag("wb_service_save"), enabled = available && valid && !busy && !uncertain && !refreshing) {
                Text(stringResource(R.string.save))
            }
        }
    }
}
