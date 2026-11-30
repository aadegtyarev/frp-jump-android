package ru.adsrv.frpjump.ui.connections

import ru.adsrv.frpjump.connections.ConnectionRow
import ru.adsrv.frpjump.connections.DeviceGroup
import ru.adsrv.frpjump.tunnel.TunnelRef

/** The saved UI filter stores alternating profile IDs and device names, never device names alone. */
internal fun inDeviceScope(scope: List<String>, group: DeviceGroup): Boolean =
    scope.isEmpty() || scope.chunked(2).any { it.size == 2 && it[0] == group.profile && it[1] == group.name }

/** A bulk action addresses distinct active tunnels, not inactive rows or other profiles. */
internal fun selectedTunnelRefs(rows: List<ConnectionRow>, selected: Set<String>): Set<TunnelRef> =
    rows.asSequence().filter { it.key in selected && it.active }
        .map { TunnelRef(it.profile, it.connection.device, it.connection.port) }.toSet()

/** WB identities are presentation scopes, never FRP tunnel references. */
internal fun WbSavedRow.scopeKey(): String = "wb:${item.organization}:${item.controller}:${item.serial}"
internal fun inSavedScope(scope: List<String>, row: WbSavedRow): Boolean = scope.isEmpty() ||
    scope.chunked(2).any { it.size == 2 && it[0] == row.profile && it[1] == row.scopeKey() }

internal fun wbKindLabel(context: android.content.Context, kind: ru.adsrv.frpjump.wbcloud.WbSavedKind): String =
    context.getString(when (kind) {
        ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH -> ru.adsrv.frpjump.R.string.kind_ssh
        ru.adsrv.frpjump.wbcloud.WbSavedKind.GRAFANA -> ru.adsrv.frpjump.R.string.wb_grafana
        else -> ru.adsrv.frpjump.R.string.kind_web
    })

internal fun wbSavedMatches(row: WbSavedRow, query: String, context: android.content.Context): Boolean =
    listOf(row.item.deviceTitle, row.item.serial, row.item.title, row.item.port?.toString().orEmpty(),
        wbKindLabel(context, row.item.kind)).any { ru.adsrv.frpjump.devices.searchMatches(it, query) }

/** Separate WB shortcut key, shared by both scoped and global projections. */
internal fun wbSavedUndoKey(profile: String, item: ru.adsrv.frpjump.wbcloud.WbSavedTunnel): String =
    ru.adsrv.frpjump.undo.PendingUndo.connectionKey(profile, "wb:${item.identityKey}")

internal fun visibleWbSaved(rows: List<WbSavedRow>, hidden: Set<String>): List<WbSavedRow> =
    rows.filterNot { wbSavedUndoKey(it.profile, it.item) in hidden }

/** Selection survives presentation edits but not replacement of a provider service. */
internal fun WbSavedRow.selectionKey(): String = "wb:${profile}:${item.identityKey}"

internal fun wbTunnelContext(row: WbSavedRow, profile: String, context: android.content.Context): ru.adsrv.frpjump.assistant.chat.ChatAttachment {
    val item = row.item
    val port = when (item.kind) {
        ru.adsrv.frpjump.wbcloud.WbSavedKind.SSH -> 22
        ru.adsrv.frpjump.wbcloud.WbSavedKind.HOME_UI -> 80
        ru.adsrv.frpjump.wbcloud.WbSavedKind.WEB_SERVICE -> item.port ?: 0
        ru.adsrv.frpjump.wbcloud.WbSavedKind.GRAFANA -> 0
    }
    val name = item.title.ifBlank { wbKindLabel(context, item.kind) }
    return ru.adsrv.frpjump.assistant.chat.ChatAttachment("wb_tunnel", "$name · ${item.deviceTitle} · $profile".take(256),
        profileId = row.profile, device = item.deviceTitle, port = port, connectionId = item.serviceId.orEmpty(),
        organizationId = item.organization, controllerId = item.controller, serial = item.serial,
        organization = item.organizationTitle, tunnelKind = item.kind.name)
}
