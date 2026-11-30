package ru.adsrv.frpjump.wbcloud

import org.junit.Assert.*
import org.junit.Test
import ru.adsrv.frpjump.store.TextStorage

class WbSavedTunnelsTest {
    private class Memory : TextStorage {
        var value: String? = null
        var writes = 0
        var fail = false
        override fun read() = value
        override fun write(text: String) { if (fail) error("storage"); value = text; writes++ }
        override fun delete() { value = null }
    }

    @Test fun atomicSaveDeduplicatesAndReloadsExactIdentity() {
        val file = Memory()
        val store = WbSavedTunnels(file)
        val item = WbSavedTunnel("org", "controller", "WB-1", "Boiler", WbSavedKind.WEB_SERVICE, "service-1", 8080, "Panel")
        store.save(item); store.save(item)
        assertEquals(1, file.writes)
        assertEquals(listOf(item), WbSavedTunnels(file).items.value)
        file.fail = true
        try { store.save(item.copy(title = "New")); fail() } catch (_: IllegalStateException) { }
        assertEquals(listOf(item), store.items.value)
    }

    @Test fun invalidOrReservedIdentityNeverWrites() {
        val file = Memory()
        val store = WbSavedTunnels(file)
        val item = WbSavedTunnel("org", "controller", "WB-1", "Boiler", WbSavedKind.WEB_SERVICE, "s", 22)
        try { store.save(item); fail() } catch (_: IllegalArgumentException) { }
        assertEquals(0, file.writes)
    }
    @Test fun corruptIndexLeavesProfileUsableAndCannotBeOverwritten() {
        val file = Memory().apply { value = "not-json" }
        val store = WbSavedTunnels(file)
        assertFalse(store.available)
        assertTrue(store.items.value.isEmpty())
        try { store.save(WbSavedTunnel("org", "controller", "WB-1", "Boiler", WbSavedKind.SSH)); fail() }
        catch (_: IllegalStateException) { }
        assertEquals("not-json", file.value)
    }

}
