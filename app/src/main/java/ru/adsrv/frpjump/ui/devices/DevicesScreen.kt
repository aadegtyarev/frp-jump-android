package ru.adsrv.frpjump.ui.devices

import androidx.compose.foundation.background
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import ru.adsrv.frpjump.ui.AppDropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.devices.DeviceRow
import ru.adsrv.frpjump.ui.userText
import ru.adsrv.frpjump.errors.DomainError
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ui.wasOnline
import ru.adsrv.frpjump.ui.ageText
import ru.adsrv.frpjump.ui.caption
import ru.adsrv.frpjump.ui.shortTime
import ru.adsrv.frpjump.ui.profiles.Chip
import ru.adsrv.frpjump.ui.profiles.ProfileItem
import java.time.Instant

/** Shared profile and organization catalog. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DevicesScreen(
    vm: DevicesViewModel,
    profiles: List<ProfileItem>,
    onProfiles: () -> Unit,
    onOpen: (String, String) -> Unit,
    onSettings: () -> Unit,
    onAskAssistant: ((ru.adsrv.frpjump.assistant.chat.ChatAttachment) -> Unit)? = null,
    onCloudOpen: (String, String, DeviceRow) -> Unit = { _, _, _ -> },
) {
    SharedDevicesScreen(vm, profiles, onProfiles, onOpen, onSettings, onAskAssistant, onCloudOpen)
}

/** One line for profiles whose server deleted this phone while another profile was shown. Tap for the profile list. */
@Composable
internal fun RemovedElsewhereLine(removed: List<ProfileItem>, onClick: () -> Unit) {
    if (removed.isEmpty()) return
    val colors = AppTheme.colors
    Text(
        if (removed.size == 1) {
            stringResource(R.string.removed_elsewhere_one, removed.single().name)
        } else {
            pluralStringResource(R.plurals.removed_elsewhere_many, removed.size, removed.size)
        },
        color = colors.onErrorContainer,
        fontSize = 14.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .background(colors.errorContainer, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

/**
 * One device; [onDisconnect], while it has tunnels, is also offered to
 * TalkBack as an action of the row, since the swipe is not.
 */
@Composable
internal fun DeviceItem(device: DeviceRow, favorite: Boolean, onClick: (() -> Unit)?, onFavorite: () -> Unit, onEdit: ((Boolean) -> Unit)?, onAsk: (() -> Unit)? = null) {
    val colors = AppTheme.colors
    val favoriteLabel = stringResource(if (favorite) R.string.favorite_remove else R.string.favorite_add)
    val askLabel = stringResource(R.string.terminal_ask_assistant)
    val stateText = when {
        device.online && device.stale -> wasOnline(device)
        device.online -> stringResource(R.string.device_online)
        device.serialNumber != null -> stringResource(R.string.device_offline)
        device.lastSeen == null -> stringResource(R.string.device_never_seen)
        else -> stringResource(R.string.device_last_seen, ageText(device.lastSeen))
    }
    // Name, label, state, then the icon's name (the generic glyph says nothing).
    val spoken = listOfNotNull(
        if (device.serialNumber != null) device.label ?: device.serialNumber else device.name,
        if (device.serialNumber != null) device.serialNumber else device.label,
        stateText,
        stringResource(R.string.favorite_spoken).takeIf { favorite },
        stringResource(R.string.device_disabled).takeIf { device.disabled },
        device.icon?.let { stringResource(it.caption) },
    ).joinToString(", ")
    Surface(
        color = colors.card,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .testTag("device_" + device.name)
            .semantics {
                customActions = listOfNotNull(CustomAccessibilityAction(favoriteLabel) { onFavorite(); true }, onAsk?.let { ask -> CustomAccessibilityAction(askLabel) { ask(); true } })
            },
    ) {
        Row(
            Modifier
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .semantics { contentDescription = spoken },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DeviceTile(
                device.icon,
                when {
                    !device.online -> colors.offline
                    // Online as of the last answer only.
                    device.stale -> colors.online.copy(alpha = 0.4f)
                    else -> colors.online
                },
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text((if (device.serialNumber != null) device.label?.takeIf { it.isNotBlank() } ?: device.serialNumber else device.name) + if (favorite) " ★" else "", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                LabelAndState(if (device.serialNumber != null && !device.label.isNullOrBlank()) device.serialNumber else device.label, state = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stateText,
                            fontSize = 13.sp,
                            color = colors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )

                    }
                })
            }
            if (device.disabled) Chip(stringResource(R.string.device_disabled), colors.errorContainer, colors.onErrorContainer)
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more)) }
                AppDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(favoriteLabel) }, onClick = { menu = false; onFavorite() })
                    onAsk?.let { ask -> DropdownMenuItem(text = { Text(askLabel) }, onClick = { menu = false; ask() }) }
                    onEdit?.let { edit ->
                        DropdownMenuItem(text = { Text(stringResource(R.string.device_menu_label)) }, onClick = { menu = false; edit(true) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.device_menu_icon)) }, onClick = { menu = false; edit(false) })
                    }
                }
            }
        }
    }
}

/** The list is an old one: says since when, and why if known. Tap to try again. */
@Composable
internal fun OfflineBanner(since: Instant, unreachable: Boolean, error: DomainError?, onRetry: () -> Unit) {
    val colors = AppTheme.colors
    Surface(
        onClick = onRetry,
        color = colors.warningContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(if (unreachable) R.string.offline_unreachable else R.string.offline_server_error, shortTime(since)),
                color = colors.onWarningContainer,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                listOfNotNull(error?.userText(), stringResource(R.string.tap_to_retry)).joinToString(" · "),
                color = colors.onWarningContainer,
                fontSize = 13.sp,
            )
        }
    }
}
