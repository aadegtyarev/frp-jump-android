package ru.adsrv.frpjump.ui.connections

import ru.adsrv.frpjump.ui.AppModalBottomSheet
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.connections.Connection
import ru.adsrv.frpjump.connections.ConnectionDraft
import ru.adsrv.frpjump.connections.LocalPortContext
import ru.adsrv.frpjump.connections.LocalPortProblem
import ru.adsrv.frpjump.connections.localPortProblemWords
import ru.adsrv.frpjump.connections.PORT_PRESETS
import ru.adsrv.frpjump.connections.asksForHttps
import ru.adsrv.frpjump.connections.schemeIsHttps
import ru.adsrv.frpjump.connections.PortProblem
import ru.adsrv.frpjump.connections.connectionOf
import ru.adsrv.frpjump.connections.draftOf
import ru.adsrv.frpjump.connections.draftProblems
import ru.adsrv.frpjump.connections.parsePort
import ru.adsrv.frpjump.connections.draftLabel
import ru.adsrv.frpjump.connections.isPresetName
import ru.adsrv.frpjump.connections.nameAfterPreset
import ru.adsrv.frpjump.ports.PortKind
import ru.adsrv.frpjump.ui.SheetHeader
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ui.NoticeLayer
import ru.adsrv.frpjump.ui.Field
import ru.adsrv.frpjump.ui.Segmented
import java.util.UUID

/** Default for a new tunnel; editing always starts from the saved connection. */
internal fun newConnectionDraft() = ConnectionDraft(PortKind.SSH, "22", "")

/**
 * "New connection" to [device] (or "Change connection" for [editing]) as
 * the mockup's bottom sheet: kind, port with presets, name, then HTTPS for
 * web or the user for SSH, and "Connect now" for a new one. [portLocked]
 * keeps the port of a connection whose tunnel is up. [onSave] gets the
 * connection, "connect now" and a callback taking null or the failure.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConnectionSheet(
    device: String,
    editing: Connection?,
    portLocked: Boolean,
    existing: List<Connection>,
    /** Every profile's pins and the tunnels up now, for the local port's check. */
    ports: LocalPortContext,
    onSave: (connection: Connection, connectNow: Boolean, done: (String?) -> Unit) -> Unit,
    onDismiss: () -> Unit,
    /** Opens the MQTT plugins of the connection [editing]; offered while the kind is MQTT. */
    onPlugins: (() -> Unit)? = null,
) {
    val colors = AppTheme.colors
    val context = LocalContext.current
    val start = remember(editing) { editing?.let(::draftOf) ?: newConnectionDraft() }
    var kind by rememberSaveable { mutableStateOf(start.kind) }
    var portText by rememberSaveable { mutableStateOf(start.portText) }
    var name by rememberSaveable { mutableStateOf(start.name) }
    var https by rememberSaveable { mutableStateOf(start.https) }
    var user by rememberSaveable { mutableStateOf(start.user) }
    var localPortText by rememberSaveable { mutableStateOf(start.localPortText) }
    var connectNow by rememberSaveable { mutableStateOf(true) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val draft = ConnectionDraft(kind, portText, name, https, user, localPortText)
    val kindWord = { k: PortKind -> kindWord(context, k) }
    val shownName = draftLabel(draft, kindWord)
    val problems = draftProblems(draft, device, existing, editing?.id, kindWord)
    val localProblem = ports.problem(localPortText, device, parsePort(portText), editing?.id)
    val ok = problems.ok && localProblem == null

    val save = {
        tried = true
        if (ok && !busy) {
            busy = true
            error = null
            val connection = connectionOf(draft, editing?.id ?: UUID.randomUUID().toString(), device)
            onSave(connection, editing == null && connectNow) { failure ->
                busy = false
                if (failure == null) onDismiss() else error = context.getString(R.string.save_failed, failure)
            }
        }
    }

    val portProblem = problems.port?.takeIf { tried || it == PortProblem.OUT_OF_RANGE }
    ConnectionEditor(
        title = stringResource(if (editing == null) R.string.new_connection else R.string.change_connection),
        device = device,
        busy = busy,
        onDismiss = onDismiss,
        port = portText,
        onPort = { typed ->
            portText = typed
            parsePort(portText)?.takeIf { !asksForHttps(it) }?.let { https = schemeIsHttps(it, https) }
        },
        portLabel = stringResource(R.string.port_on_device),
        portEnabled = !portLocked,
        portProblem = when (portProblem) {
            PortProblem.MISSING -> stringResource(R.string.port_missing)
            PortProblem.OUT_OF_RANGE -> stringResource(R.string.port_out_of_range)
            null -> null
        },
        portNote = stringResource(R.string.kind_locked).takeIf { portLocked },
        name = name,
        onName = { name = it },
        nameLimit = 40,
        nameLabel = stringResource(R.string.connection_name),
        namePlaceholder = stringResource(R.string.connection_name_hint, shownName.ifEmpty { kindWord(kind) }),
        nameProblem = stringResource(R.string.connection_name_taken).takeIf { problems.nameTaken },
        saveEnabled = !busy && (!tried || ok),
        onSave = save,
        beforePort = {
            KindSwitch(kind, enabled = !portLocked) { picked ->
                if (picked != kind) {
                    // A preset of the old kind (or nothing) gives way to the new kind's first preset.
                    val wasPreset = portText.isBlank() || PORT_PRESETS[kind].orEmpty().any { it.port.toString() == portText }
                    if (!portLocked && wasPreset) {
                        portText = PORT_PRESETS.getValue(picked).first().port.toString()
                        https = false
                    }
                    // A preset's name belongs to the old kind's port; the default name says the new one.
                    if (isPresetName(name)) name = ""
                    kind = picked
                }
            }
            problems.protocolClash?.let {
                Text(
                    stringResource(if (it == "ssh") R.string.protocol_clash_ssh else R.string.protocol_clash_other),
                    color = colors.error,
                    fontSize = 13.sp,
                )
            }
        },
        portExtra = {
            if (!portLocked) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PORT_PRESETS.getValue(kind).forEach { preset ->
                        val label = preset.name?.let { stringResource(R.string.preset_named, it, preset.port) }
                            ?: webSchemeLabel(kind, preset.port)?.let { stringResource(R.string.preset_named, it, preset.port) }
                            ?: preset.port.toString()
                        PresetChip(label, selected = parsePort(portText) == preset.port) {
                            portText = preset.port.toString()
                            name = nameAfterPreset(name, preset)
                            if (kind == PortKind.WEB) https = preset.port == 443
                        }
                    }
                }
            }
        },
        afterName = {
            // 80 and 443 say their scheme themselves; other ports may be either.
            if (kind == PortKind.WEB && asksForHttps(parsePort(portText))) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(value = https, role = Role.Switch, onValueChange = { https = it }),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.https), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(R.string.https_hint), fontSize = 13.sp, color = colors.muted)
                    }
                    Switch(checked = https, onCheckedChange = null)
                }
            }
            // Blank is "Auto"; a number pins 127.0.0.1:N to this connection for good.
            Field(
                label = stringResource(R.string.local_port),
                value = localPortText,
                onValueChange = { typed -> localPortText = typed.filter(Char::isDigit).take(5) },
                enabled = !portLocked,
                mono = true,
                keyboard = KeyboardType.Number,
                placeholder = stringResource(R.string.local_port_auto),
                problem = localProblem?.let { localPortProblemText(it) },
                note = stringResource(if (portLocked) R.string.local_port_locked else R.string.local_port_note),
            )
            if (kind == PortKind.SSH) {
                Field(
                    label = stringResource(R.string.ssh_user),
                    value = user,
                    onValueChange = { user = it.trim().take(64) },
                    keyboard = KeyboardType.Ascii,
                    problem = stringResource(R.string.ssh_user_missing).takeIf { problems.userMissing },
                )
            }
            if (kind == PortKind.MQTT && editing != null && onPlugins != null) {
                PluginsRow(onPlugins)
            }
            if (editing == null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(value = connectNow, role = Role.Checkbox, onValueChange = { connectNow = it }),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(checked = connectNow, onCheckedChange = null)
                    Text(stringResource(R.string.connect_now), fontSize = 15.sp)
                }
            }
        },
        beforeSave = { error?.let { Text(it, color = colors.error, fontSize = 14.sp) } },
    )
}

/** One editor layout; adapters provide supported sections and validation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectionEditor(
    title: String,
    device: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    port: String,
    onPort: (String) -> Unit,
    portLabel: String,
    portEnabled: Boolean,
    portProblem: String? = null,
    portNote: String? = null,
    portTag: String = "",
    name: String,
    onName: (String) -> Unit,
    nameLimit: Int,
    nameLabel: String,
    nameEnabled: Boolean = true,
    namePlaceholder: String? = null,
    nameProblem: String? = null,
    nameTag: String = "",
    saveEnabled: Boolean,
    onSave: () -> Unit,
    saveTag: String = "",
    beforePort: @Composable () -> Unit = {},
    portExtra: @Composable () -> Unit = {},
    showPort: Boolean = true,
    showName: Boolean = true,
    afterName: @Composable () -> Unit = {},
    beforeSave: @Composable () -> Unit = {},
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = AppTheme.colors
    AppModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = sheet, containerColor = colors.card) {
        NoticeLayer {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp)
                    .navigationBarsPadding().imePadding(),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                SheetHeader(sheet, onDismiss, enabled = !busy) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.connection_to, device), fontSize = 13.sp, color = colors.muted)
                    }
                }
                beforePort()
                if (showPort) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(
                        label = portLabel, value = port, onValueChange = { onPort(it.filter(Char::isDigit).take(5)) },
                        modifier = if (portTag.isEmpty()) Modifier else Modifier.testTag(portTag), enabled = portEnabled,
                        mono = true, keyboard = KeyboardType.Number, problem = portProblem, note = portNote,
                    )
                    portExtra()
                }
                if (showName) Field(
                    label = nameLabel, value = name, onValueChange = { onName(it.take(nameLimit)) },
                    modifier = if (nameTag.isEmpty()) Modifier else Modifier.testTag(nameTag), enabled = nameEnabled,
                    placeholder = namePlaceholder, problem = nameProblem,
                )
                afterName()
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    beforeSave()
                    Button(
                        onClick = onSave, enabled = saveEnabled, shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            disabledContainerColor = if (busy) colors.accent else colors.tile,
                            disabledContentColor = if (busy) colors.card else colors.muted,
                        ),
                        modifier = (if (saveTag.isEmpty()) Modifier else Modifier.testTag(saveTag)).fillMaxWidth().height(52.dp),
                    ) {
                        if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = colors.card, strokeWidth = 2.dp)
                        else Text(stringResource(R.string.save), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** The scoped WB adapter supplies only kinds and operations supported by Cloud. */
internal sealed interface WbSaveChoice {
    data object Ssh : WbSaveChoice
    data object HomeUi : WbSaveChoice
    data object Grafana : WbSaveChoice
    data class Existing(val service: ru.adsrv.frpjump.wbcloud.WbService) : WbSaveChoice
    data class NewWeb(val port: Int, val name: String) : WbSaveChoice
}

private enum class WbEditorKind { SSH, WEB, GRAFANA }

@Composable
internal fun WbServiceSheet(device: String, services: List<ru.adsrv.frpjump.wbcloud.WbService>, busy: Boolean, uncertain: Boolean, refreshing: Boolean, available: Boolean,
    onDismiss: () -> Unit, onSave: (WbSaveChoice) -> Unit, onRefresh: () -> Unit, loadError: Boolean = false,
    canSave: (WbSaveChoice) -> Boolean = { true }, grafanaStatus: WbGrafanaStatus = WbGrafanaStatus.CHECKING,
    onGrafanaRetry: () -> Unit = {}, servicesAvailable: Boolean = true) {
    var kind by rememberSaveable(device) { mutableStateOf(WbEditorKind.SSH) }
    var port by rememberSaveable(device) { mutableStateOf("80") }
    var name by rememberSaveable(device) { mutableStateOf("") }
    val number = port.toIntOrNull()
    val existing = services.firstOrNull { it.port == number }
    val choice = when {
        kind == WbEditorKind.GRAFANA && grafanaStatus == WbGrafanaStatus.READY -> WbSaveChoice.Grafana
        kind == WbEditorKind.SSH -> WbSaveChoice.Ssh
        kind == WbEditorKind.WEB && number == 80 -> WbSaveChoice.HomeUi
        kind == WbEditorKind.WEB && existing != null -> WbSaveChoice.Existing(existing)
        kind == WbEditorKind.WEB && number != null && ru.adsrv.frpjump.wbcloud.validWbServicePort(number) && services.size < 20 -> WbSaveChoice.NewWeb(number, name.trim())
        else -> null
    }
    val colors = AppTheme.colors
    ConnectionEditor(
        title = stringResource(R.string.new_connection), device = device, busy = busy, onDismiss = onDismiss,
        port = port, onPort = { port = it }, portLabel = stringResource(if (kind == WbEditorKind.SSH) R.string.port_on_device else R.string.wb_web_service_port), portEnabled = !busy && kind == WbEditorKind.WEB,
        portProblem = if (kind == WbEditorKind.WEB && port.isNotEmpty() && choice == null) stringResource(if (services.size >= 20) R.string.wb_web_service_limit else R.string.wb_web_service_invalid) else null,
        portTag = "wb_service_port", name = name, onName = { name = it }, nameLimit = 64,
        nameLabel = stringResource(R.string.wb_web_service_name), nameEnabled = !busy, nameTag = "wb_service_name",
        saveEnabled = available && choice != null && canSave(choice) && !busy && !uncertain &&
            (choice !is WbSaveChoice.Existing && choice !is WbSaveChoice.NewWeb || servicesAvailable && !refreshing),
        onSave = { choice?.let(onSave) }, saveTag = "wb_service_save",
        beforePort = {
            Segmented(listOf(WbEditorKind.SSH, WbEditorKind.WEB, WbEditorKind.GRAFANA), kind,
                label = { when (it) { WbEditorKind.SSH -> kindLabel(PortKind.SSH); WbEditorKind.WEB -> kindLabel(PortKind.WEB); WbEditorKind.GRAFANA -> stringResource(R.string.wb_grafana) } }, enabled = !busy) {
                kind = it
            }
        },
        portExtra = {
            if (kind == WbEditorKind.WEB) Text(stringResource(when {
                number == 80 -> R.string.wb_web_home_hint
                existing != null -> R.string.wb_web_existing_hint
                else -> R.string.wb_web_new_hint
            }), color = colors.muted, fontSize = 13.sp)
            if (kind == WbEditorKind.WEB && services.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    services.forEach { service ->
                        PresetChip("${service.displayName} · ${service.port}", selected = number == service.port) {
                            port = service.port.toString(); name = service.name
                        }
                    }
                }
            }
        },
        showPort = kind == WbEditorKind.WEB,
        showName = kind == WbEditorKind.WEB && number != 80 && existing == null,
        beforeSave = {
            if (kind == WbEditorKind.GRAFANA) {
                Text(stringResource(if (!available) R.string.wb_controller_unavailable else when (grafanaStatus) {
                    WbGrafanaStatus.CHECKING -> R.string.wb_grafana_checking
                    WbGrafanaStatus.READY -> R.string.wb_grafana_ready
                    WbGrafanaStatus.UNAVAILABLE -> R.string.wb_grafana_unavailable
                    WbGrafanaStatus.FAILED -> R.string.wb_grafana_failed
                }), color = if (grafanaStatus == WbGrafanaStatus.FAILED) colors.error else colors.muted)
                if (available && grafanaStatus == WbGrafanaStatus.FAILED) TextButton(onClick = onGrafanaRetry, enabled = !busy, modifier = Modifier.testTag("wb_grafana_retry")) { Text(stringResource(R.string.wb_retry)) }
            }
            if (refreshing && kind == WbEditorKind.WEB) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            if (loadError && kind == WbEditorKind.WEB) {
                Text(stringResource(R.string.wb_web_services_failed), color = colors.error)
                TextButton(onClick = onRefresh, enabled = !busy, modifier = Modifier.testTag("wb_service_load_retry")) { Text(stringResource(R.string.wb_retry)) }
            } else if (!available && !refreshing) Text(stringResource(R.string.wb_controller_unavailable), color = colors.error)
            if (uncertain) {
                Text(stringResource(R.string.wb_web_service_save_uncertain), color = colors.error)
                TextButton(onClick = onRefresh, enabled = available && !busy && !refreshing, modifier = Modifier.testTag("wb_service_refresh")) { Text(stringResource(R.string.wb_web_services_refresh)) }
            }
        },
    )
}

/** "Plugins ›": the connection's MQTT plugins, saved on their own (not by Save). */
@Composable
private fun PluginsRow(onClick: () -> Unit) {
    val colors = AppTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.plugins_title), fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(stringResource(R.string.plugin_status_command), fontSize = 13.sp, color = colors.muted)
        }
        Text("›", fontSize = 22.sp, color = colors.muted)
    }
}

/** Why a typed local port cannot be pinned, in words. */
@Composable
private fun localPortProblemText(problem: LocalPortProblem): String =
    localPortProblemWords(problem).let { (res, args) -> stringResource(res, *args.toTypedArray()) }

/** Web / SSH / TCP as the mockup's segmented control. */
@Composable
private fun KindSwitch(kind: PortKind, enabled: Boolean, onPick: (PortKind) -> Unit) =
    Segmented(PortKind.entries, kind, label = { kindLabel(it) }, enabled = enabled, onPick = onPick)

@Composable
private fun PresetChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = AppTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) colors.accentContainer else colors.tile,
        border = BorderStroke(1.dp, if (selected) colors.accent else colors.outline),
    ) {
        Text(
            label,
            fontSize = 13.sp,
            color = if (selected) colors.onAccentContainer else colors.ink,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** The web presets on their standard ports say their scheme: "HTTP · 80", "HTTPS · 443". */
private fun webSchemeLabel(kind: PortKind, port: Int): String? = when {
    kind != PortKind.WEB -> null
    port == 80 -> "HTTP"
    port == 443 -> "HTTPS"
    else -> null
}
