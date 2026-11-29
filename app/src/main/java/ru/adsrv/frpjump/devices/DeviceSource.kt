package ru.adsrv.frpjump.devices

import kotlinx.coroutines.flow.StateFlow

/** The catalog owned by one profile runtime. */
interface DeviceSource {
    val state: StateFlow<DeviceList>
    val wanted: Boolean
    fun want(screen: Any, on: Boolean)
    suspend fun restore()
    suspend fun refresh(wait: Boolean = false): Boolean
    suspend fun pull(): Boolean
    suspend fun pullAll(): Boolean = pull()
    suspend fun checkFeatures(): Boolean
    suspend fun setDisplay(name: String, change: DisplayChange)
    suspend fun forget()
}
