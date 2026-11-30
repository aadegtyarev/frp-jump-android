package ru.adsrv.frpjump.wbcloud

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import ru.adsrv.frpjump.api.WireJson
import ru.adsrv.frpjump.store.TextStorage

@Serializable
enum class WbSavedKind { SSH, HOME_UI, WEB_SERVICE, GRAFANA }

/** Nonsecret presentation and exact provider identity; the owning profile is the store. */
@Serializable
data class WbSavedTunnel(
    val organization: String,
    val controller: String,
    val serial: String,
    val deviceTitle: String,
    val kind: WbSavedKind,
    val serviceId: String? = null,
    val port: Int? = null,
    val title: String = "",
    val organizationTitle: String = "",
    val favorite: Boolean = false,
) {
    val key: String get() = "$organization/$controller/$serial/${kind.name}/${port ?: 0}"
    val identityKey: String get() = WireJson.encodeToString(listOf(organization, controller, serial, kind.name, port?.toString().orEmpty(), serviceId.orEmpty()))
    fun valid(): Boolean = organization.matches(Regex("[A-Za-z0-9-]+")) && controller.matches(Regex("[A-Za-z0-9-]+")) && serial.matches(Regex("[A-Za-z0-9-]+")) &&
        deviceTitle.length <= 128 && title.length <= 64 && organizationTitle.length <= 128 && when (kind) {
            WbSavedKind.SSH, WbSavedKind.HOME_UI, WbSavedKind.GRAFANA -> serviceId == null && port == null
            WbSavedKind.WEB_SERVICE -> !serviceId.isNullOrBlank() && port != null && validWbServicePort(port)
        }
}

/** Profile-scoped atomic local index. A write commits before it becomes visible. */
class WbSavedTunnels(private val storage: TextStorage) {
    private val loaded = runCatching { storage.read()?.let { WireJson.decodeFromString<List<WbSavedTunnel>>(it) }.orEmpty().also { items -> require(items.all { it.valid() }) } }
    val available: Boolean = loaded.isSuccess
    private val mutable = MutableStateFlow(loaded.getOrDefault(emptyList()))
    val items: StateFlow<List<WbSavedTunnel>> = mutable

    @Synchronized fun save(item: WbSavedTunnel) {
        check(available) { "Saved WB tunnels are unavailable" }
        require(item.valid())
        val old = mutable.value
        val previous = old.firstOrNull { it.key == item.key }
        val saved = when {
            previous == null -> item
            previous.identityKey == item.identityKey -> item.copy(favorite = previous.favorite)
            else -> item.copy(favorite = false)
        }
        if (previous == saved) return
        val next = if (previous != null) old.map { if (it.key == item.key) saved else it } else old + saved
        storage.write(WireJson.encodeToString(next))
        mutable.value = next
    }

    @Synchronized fun setFavorite(item: WbSavedTunnel, favorite: Boolean) {
        check(available) { "Saved WB tunnels are unavailable" }
        val old = mutable.value
        val current = old.firstOrNull { it.identityKey == item.identityKey } ?: return
        if (current.favorite == favorite) return
        val next = old.map { if (it.identityKey == item.identityKey) it.copy(favorite = favorite) else it }
        storage.write(WireJson.encodeToString(next))
        mutable.value = next
    }

    @Synchronized fun toggleFavorite(item: WbSavedTunnel) {
        val current = mutable.value.firstOrNull { it.identityKey == item.identityKey } ?: return
        setFavorite(current, !current.favorite)
    }

    @Synchronized fun removeExact(item: WbSavedTunnel) {
        check(available) { "Saved WB tunnels are unavailable" }
        val next = mutable.value.filterNot { it.identityKey == item.identityKey }
        if (next.size != mutable.value.size) { storage.write(WireJson.encodeToString(next)); mutable.value = next }
    }

    @Synchronized fun remove(key: String) {
        check(available) { "Saved WB tunnels are unavailable" }
        val next = mutable.value.filterNot { it.key == key }
        if (next.size != mutable.value.size) { storage.write(WireJson.encodeToString(next)); mutable.value = next }
    }

}

internal sealed interface WbOpenedTarget {
    data class Terminal(val target: WbTerminalTarget) : WbOpenedTarget
    data class Web(val target: WbWebTarget) : WbOpenedTarget
}

/** Both scoped and saved entries use the same exact-target admission and grant. */
internal suspend fun WbCatalog.openTarget(profile: String, item: WbSavedTunnel, owner: () -> Boolean): WbOpenedTarget {
    check(confirmSaved(item, owner))
    kotlinx.coroutines.currentCoroutineContext().ensureActive()
    check(owner())
    if (item.kind == WbSavedKind.GRAFANA) return WbOpenedTarget.Web(openGrafana(profile, item, owner))
    if (item.kind == WbSavedKind.SSH) return WbOpenedTarget.Terminal(
        WbTerminalTarget(profile, item.organization, item.controller, item.serial, item.deviceTitle),
    )
    val kind = when (item.kind) {
        WbSavedKind.HOME_UI -> WbWebKind.HOME_UI
        WbSavedKind.WEB_SERVICE -> WbWebKind.ServicePort(checkNotNull(item.port))
        WbSavedKind.SSH, WbSavedKind.GRAFANA -> error("Not a web tunnel target")
    }
    return WbOpenedTarget.Web(openWeb(profile, item.serial, item.deviceTitle, kind, owner))
}
