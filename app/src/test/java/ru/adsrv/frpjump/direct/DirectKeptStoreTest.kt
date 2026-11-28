package ru.adsrv.frpjump.direct

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.adsrv.frpjump.ssh.MemoryStorage

class DirectKeptStoreTest {
    private val storage = MemoryStorage()
    private var now = 1_000L
    private fun store() = DirectKeptStore(storage) { now }.apply { load() }

    @Test
    fun `kept per profile, device and network`() {
        val kept = store()
        kept.keep("work", "wb", "wifi:aa")
        assertTrue(kept.isKept("work", "wb", "wifi:aa"))
        assertFalse("another network", kept.isKept("work", "wb", "mobile"))
        assertFalse("another device", kept.isKept("work", "beelink", "wifi:aa"))
        assertFalse("another profile", kept.isKept("home", "wb", "wifi:aa"))
        assertFalse("no network", kept.isKept("work", "wb", null))
    }

    @Test
    fun `survives a restart and a retry releases it on that network only`() {
        store().apply {
            keep("work", "wb", "wifi:aa")
            keep("work", "wb", "mobile")
        }
        val reread = store()
        assertTrue(reread.isKept("work", "wb", "mobile"))
        reread.release("work", "wb", "mobile")
        assertFalse(store().isKept("work", "wb", "mobile"))
        assertTrue(store().isKept("work", "wb", "wifi:aa"))
    }

    @Test
    fun `without a network nothing is kept`() {
        val kept = store()
        kept.keep("work", "wb", null)
        assertEquals(emptyList<KeptThroughServer>(), kept.kept.value)
        assertEquals(null, storage.text)
    }

    @Test
    fun `forgetting a profile drops its choices`() {
        val kept = store()
        kept.keep("work", "wb", "mobile")
        kept.keep("home", "wb", "mobile")
        kept.removeProfile("work")
        assertEquals(listOf(KeptThroughServer("home", "wb", "mobile", now + 86_400_000L)), store().kept.value)
    }

    @Test
    fun `deadline expires exactly and renewal replaces the tuple`() {
        val kept = store()
        kept.keep("work", "wb", "mobile")
        now += 86_399_999L
        assertTrue(store().isKept("work", "wb", "mobile"))
        kept.keep("work", "wb", "mobile")
        assertEquals(1, kept.kept.value.size)
        now += 1
        assertTrue(store().isKept("work", "wb", "mobile"))
        now += 86_399_999L
        assertFalse(store().isKept("work", "wb", "mobile"))
        kept.release("work", "wb", "mobile")
        assertTrue(store().kept.value.isEmpty())
    }

    @Test
    fun `undated choices expire and can be replaced or released`() {
        storage.text = """[{"profile":"work","device":"wb","network":"mobile"}]"""
        val kept = store()
        assertFalse(kept.isKept("work", "wb", "mobile"))
        kept.keep("work", "wb", "mobile")
        assertEquals(1, store().kept.value.size)
        assertTrue(store().isKept("work", "wb", "mobile"))
        kept.release("work", "wb", "mobile")
        assertTrue(store().kept.value.isEmpty())
    }

    @Test
    fun `choices remain bounded and renewal moves a tuple to the end`() {
        val kept = store()
        repeat(200) { kept.keep("work", "device$it", "mobile") }
        now++
        kept.keep("work", "device0", "mobile")
        kept.keep("work", "new", "mobile")
        assertEquals(200, store().kept.value.size)
        assertTrue(store().isKept("work", "device0", "mobile"))
        assertFalse(store().isKept("work", "device1", "mobile"))
    }

    @Test
    fun `an unreadable file keeps nothing`() {
        storage.text = "{not json"
        assertEquals(emptyList<KeptThroughServer>(), store().kept.value)
    }
}
