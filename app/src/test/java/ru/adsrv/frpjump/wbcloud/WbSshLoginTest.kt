package ru.adsrv.frpjump.wbcloud

import org.junit.Assert.*
import org.junit.Test
import ru.adsrv.frpjump.profiles.FakeKeystore
import ru.adsrv.frpjump.ssh.MemoryStorage
import ru.adsrv.frpjump.ssh.SshLoginMemory
import ru.adsrv.frpjump.ssh.SshPasswords

class WbSshLoginTest {
    @Test fun `identity is scoped and a failed or unremembered attempt keeps the old password`() {
        val passwords = SshPasswords(MemoryStorage(), FakeKeystore().box("ssh"))
        val memory = SshLoginMemory(MemoryStorage())
        fun target(profile: String = "p", org: String = "a", serial: String = "b") =
            WbSshLogin(profile, org, "controller", serial, memory, passwords)
        val first = target()
        first.admitted("root", "old", true)
        assertEquals("old", first.password("root"))
        assertNull(target("other").password("root"))
        assertNull(target(org = "other").password("root"))
        assertNull(target(serial = "other").password("root"))
        assertNull(first.password("admin"))
        assertNull(target(org = "a,b", serial = "c").password("root"))
        assertNull(target(org = "a", serial = "b,c").password("root"))
        assertNull(passwords.get("p", "[\"a\",\"b\"]", 22, "root"))
        // A refusal calls no admission; an admitted one-shot login also preserves it.
        first.admitted("root", "new", false)
        assertEquals("old", first.password("root"))
        first.admitted("root", "new", true)
        assertEquals("new", first.password("root"))
        first.forgetPassword("root")
        assertNull(first.password("root"))
    }

    @Test fun `only exact controller credentials are automatic and legacy remains explicit`() {
        val passwords = SshPasswords(MemoryStorage(), FakeKeystore().box("ssh"))
        val memory = SshLoginMemory(MemoryStorage())
        val legacy = "[\"org\",\"WB-1\"]"
        memory.remember(legacy, 0, ru.adsrv.frpjump.ssh.SshLogin("root", ru.adsrv.frpjump.ssh.SshAuthMethod.PASSWORD))
        passwords.remember("p", legacy, 0, "root", "legacy")
        val exact = WbSshLogin("p", "org", "id", "WB-1", memory, passwords)
        assertNull(exact.automaticLogin())
        assertEquals("legacy", exact.password("root"))
        exact.admitted("root", "new", true)
        assertEquals("root" to "new", exact.automaticLogin())
        assertNull(exact.automaticLogin("other-user"))
        memory.remember("[\"org\",\"id\",\"WB-1\"]", 0, ru.adsrv.frpjump.ssh.SshLogin("root", ru.adsrv.frpjump.ssh.SshAuthMethod.KEY))
        assertNull(exact.automaticLogin())
        assertEquals("root" to "new", exact.automaticLogin("root"))
        assertNull(WbSshLogin("p", "org", "other", "WB-1", memory, passwords).automaticLogin())
        assertNull(WbSshLogin("p", "org", "id", "WB-2", memory, passwords).automaticLogin())
        exact.forgetPassword("root")
        assertNull(exact.password("root"))
        assertNull(exact.automaticLogin())
    }

    @Test fun `legacy promotion requires the same source and does not overwrite or resurrect`() {
        val passwords = SshPasswords(MemoryStorage(), FakeKeystore().box("ssh"))
        val memory = SshLoginMemory(MemoryStorage())
        val legacy = "[\"org\",\"WB-1\"]"
        val exact = WbSshLogin("p", "org", "id", "WB-1", memory, passwords)
        passwords.remember("p", legacy, 0, "root", "legacy")
        val choice = checkNotNull(exact.passwordChoice("root"))
        exact.admittedSaved("root", choice)
        assertEquals("root" to "legacy", exact.automaticLogin())
        exact.forgetPassword("root")
        exact.admittedSaved("root", choice)
        assertNull(exact.automaticLogin())
        passwords.remember("p", legacy, 0, "root", "legacy")
        val old = checkNotNull(exact.passwordChoice("root"))
        exact.admitted("root", "new", true)
        exact.admittedSaved("root", old)
        assertEquals("root" to "new", exact.automaticLogin())
    }

    @Test fun `forgetting profile removes its cloud passwords`() {
        val passwords = SshPasswords(MemoryStorage(), FakeKeystore().box("ssh"))
        val memory = SshLoginMemory(MemoryStorage())
        val first = WbSshLogin("p", "o", "controller", "s", memory, passwords)
        val other = WbSshLogin("q", "o", "controller", "s", memory, passwords)
        first.admitted("root", "one", true)
        other.admitted("root", "two", true)
        passwords.forgetProfile("p")
        assertNull(first.password("root"))
        assertEquals("two", other.password("root"))
    }
    @Test fun `vault binding is exact target and user and survives password changes`() {
        val passwords = SshPasswords(MemoryStorage(), FakeKeystore().box("ssh"))
        val storage = MemoryStorage()
        val memory = SshLoginMemory(storage)
        val target = WbSshLogin("p", "org", "id", "serial", memory, passwords)
        val key = ru.adsrv.frpjump.ssh.SshKeyChoice(ru.adsrv.frpjump.ssh.SshKeySlot.IMPORTED, "synthetic public", "revision")
        target.admittedKey("root", key)
        target.admitted("admin", "password", true)
        assertEquals(key, target.key("root"))
        assertNull(target.key("admin"))
        assertNull(WbSshLogin("p", "org", "other", "serial", memory, passwords).key("root"))
        assertEquals(key, WbSshLogin("p", "org", "id", "serial", SshLoginMemory(storage), passwords).key("root"))
        val stale = target.bindingStamp()
        target.forgetKey("root")
        assertFalse(target.admittedKey("root", key, stale))
        assertNull(target.key("root"))
        assertEquals("password", target.password("admin"))
    }

}
