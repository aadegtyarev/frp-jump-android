package ru.adsrv.frpjump.ui.enroll

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.ui.FormCard

@Composable
fun ProviderChoice(onFrp: () -> Unit, onCloud: () -> Unit, onBack: (() -> Unit)?) {
    Scaffold(topBar = {
        Row(Modifier.statusBarsPadding().heightIn(min = 64.dp).padding(horizontal = 16.dp)) {
            if (onBack != null) TextButton(onClick = onBack) { Text("‹") }
            Text(stringResource(R.string.new_profile), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 18.dp))
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FormCard(title = null) {
                Column(Modifier.fillMaxWidth().clickable(onClick = onFrp).heightIn(min = 48.dp)) {
                    Text("FRP Jump", style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.wb_frp_description))
                }
            }
            FormCard(title = null) {
                Column(Modifier.fillMaxWidth().clickable(onClick = onCloud).heightIn(min = 48.dp)) {
                    Text("WB Cloud", style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.wb_cloud_description))
                }
            }
        }
    }
}
