package ru.adsrv.frpjump.ssh

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import ru.adsrv.frpjump.FrpJumpApp
import ru.adsrv.frpjump.store.SecretBox
import ru.adsrv.frpjump.store.TextStorage
import ru.adsrv.frpjump.wbcloud.WbTerminalTarget

@RunWith(AndroidJUnit4::class)
class MixedTerminalRegistryTest {
    private class Memory : TextStorage {
        private var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
        override fun delete() { text = null }
    }
    private val box = object : SecretBox {
        override fun seal(plain: String): String = error("No credentials")
        override fun open(sealed: String): String = error("No credentials")
        override fun destroy() = Unit
    }

    @Test fun mixedTabsShareIdsAndDraftsButOnlyFrpHasTunnelAndAssistantVisibility() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val app = ApplicationProvider.getApplicationContext<FrpJumpApp>()
            val job = SupervisorJob().apply { cancel() }
            val scope = CoroutineScope(job + Dispatchers.Main)
            val env = SshEnvironment(SshKeyStore(Memory(), box), SshPasswords(Memory(), box), { "test" }, TmuxNames(Memory()))
            val sessions = SshSessions(app, app.notices, env, flowOf(emptySet()), scope)
            val first = sessions.open("p", HostKeyStore(Memory()), "device", 22, 9, "u", SshAuth.Key)
            val wb = sessions.openWb(WbTerminalTarget("p", "org", "controller", "serial", "WB"), "u", opener = { error("Not started") })
            val second = sessions.open("p", HostKeyStore(Memory()), "device", 22, 9, "u", SshAuth.Key)

            assertEquals(listOf(first.id, wb.id, second.id), sessions.ownerTabs.value.map { it.id })
            assertEquals(listOf(first, second), sessions.sessions.value)
            assertEquals(listOf(first, second), sessions.allNow())
            assertNull(sessions.find(wb.id))
            assertEquals(listOf(first.id, wb.id, second.id), sessions.throughNow().map { it.id })
            assertNull(sessions.throughNow()[1].tunnel)
            assertEquals(setOf(first.id, wb.id, second.id), sessions.drafts.state.value.keys)
            sessions.close(wb.id)
            assertEquals(listOf(first, second), sessions.ownerTabs.value)
            assertNull(sessions.drafts.state.value[wb.id])
            sessions.closeAll()
            assertEquals(emptyList<TerminalTab>(), sessions.ownerTabs.value)
        }
    }
}
