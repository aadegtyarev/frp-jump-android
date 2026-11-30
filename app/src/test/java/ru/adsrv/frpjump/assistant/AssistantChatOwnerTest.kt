package ru.adsrv.frpjump.assistant

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import ru.adsrv.frpjump.agent.*
import ru.adsrv.frpjump.assistant.chat.*
import ru.adsrv.frpjump.ops.*
import ru.adsrv.frpjump.ops.ssh.SshExecInput
import ru.adsrv.frpjump.ops.ssh.SshExecOutput
import ru.adsrv.frpjump.profiles.FakeKeystore
import ru.adsrv.frpjump.profiles.SyntheticProfileInformation
import ru.adsrv.frpjump.settings.*
import ru.adsrv.frpjump.ssh.*
import ru.adsrv.frpjump.store.SecretBox
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Р32: the app-lived owner of the chat conversation. The production owner, conversation, tool factory and kernel with a counting fake SSH
 * command owner; "the screen" is [AssistantChatOwner.attach] and [AssistantChatOwner.detach], exactly what the ViewModel does.
 */
class AssistantChatOwnerTest {
    private val live = CopyOnWriteArrayList<AutoCloseable>()
    @After fun cleanup() { live.forEach { it.close() } }

    private class Call(val command: String)
    /** A saved-chat file whose delete can be held while it runs. */
    class HoldableStorage : ru.adsrv.frpjump.store.TextStorage {
        val inner = ru.adsrv.frpjump.ssh.MemoryStorage()
        @Volatile var holdDelete: java.util.concurrent.CountDownLatch? = null
        @Volatile var failDelete = false
        val inDelete = java.util.concurrent.CountDownLatch(1)
        override fun read() = inner.read()
        override fun write(text: String) = inner.write(text)
        override fun delete() { inDelete.countDown(); holdDelete?.await(5, java.util.concurrent.TimeUnit.SECONDS); if (failDelete) throw java.io.IOException("synthetic"); inner.delete() }
    }
    private class Box : SecretBox {
        override fun seal(plain: String) = plain
        override fun open(sealed: String) = sealed
        override fun destroy() = Unit
    }

    private inner class Harness(private val calls: List<Call> = emptyList(), private val holdAt: Int = 0, private val failing: Boolean = false, private val withProfiles: Boolean = false,
        private val withUndo: Boolean = false, val storage: HoldableStorage = HoldableStorage(), private val sshOn: Boolean = true,
        private val script: ((AgentRequest) -> AgentReply)? = null, private val ignoreCancellation: Boolean = false, private val webHttp: AssistantWebHttp? = null) : AutoCloseable {
        val removed = kotlinx.coroutines.flow.MutableStateFlow(false)
        val stopping = kotlinx.coroutines.flow.MutableStateFlow(false)
        val executed = AtomicInteger()
        val requests = CopyOnWriteArrayList<AgentRequest>()
        @Volatile var now = 1_000L
        /** The selected provider reply waits here. */
        val release = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val settings = SettingsStore(ru.adsrv.frpjump.ssh.MemoryStorage()).apply { update { it.copy(assistantEnabled = true, assistantSshCommand = sshOn) } }
        val store = AssistantProviderStore(ru.adsrv.frpjump.ssh.MemoryStorage(), Box(), settings.assistantChat)
            .also { it.save(AssistantProviderDraft(AssistantProviderSettings(model = "m"), null, "synthetic")) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val history = AssistantChatHistory(storage, Box(), scope, Dispatchers.Unconfined)
        /** The shared Undo as the app wires it (Р55); its timer never fires, so only a Send or the test commits. */
        val undo = if (withUndo) ru.adsrv.frpjump.undo.PendingUndo(timer = { _, _ -> {} }, run = { action -> scope.launch { action() }; Unit }, announce = { _, _ -> }) else null
        private val synthetic = SyntheticProfileInformation()
        private val box = FakeKeystore().box("synthetic-ssh")
        private val env = SshEnvironment(SshKeyStore(ru.adsrv.frpjump.ssh.MemoryStorage(), box), SshPasswords(ru.adsrv.frpjump.ssh.MemoryStorage(), box), { "synthetic" },
            TmuxNames(ru.adsrv.frpjump.ssh.MemoryStorage()), clientFactory = { throw AssertionError("must not construct a client") })
        val ssh = object : AssistantSshCommands(SshTargets(synthetic.state, synthetic.hidden, env)) {
            override val exec = object : Operation<SshExecInput, SshExecOutput> {
                override val name = "ssh_exec"
                override val effect = Effect.CHANGE_REMOTE
                override val actionClass = ActionClass.CONNECTION_CHANGE
                override fun target(input: SshExecInput) = GrantTarget(input.profile, input.connection)
                override suspend fun invoke(input: SshExecInput): OpResult<SshExecOutput> {
                    executed.incrementAndGet(); return OpResult.Done(SshExecOutput("ran ${input.command}", "", 0, null))
                }
            }
        }
        /** The app's grants: they belong to no conversation. */
        val world = ru.adsrv.frpjump.settings.SettingsGrantWorld(settings)
        val grants = ru.adsrv.frpjump.settings.SessionGrants(world)
        val module = bindAssistantLifecycle(settings, scope)
        val owner = AssistantChatOwner(scope, settings, store, module, if (withProfiles) synthetic.information else null, ssh, history, undo, TestPrompts.placeholder, {
            AgentProvider { request ->
                requests += request
                script?.let { return@AgentProvider it(request) }
                if (failing) throw IllegalStateException("synthetic failure")
                if (requests.size == holdAt) {
                    entered.complete(Unit)
                    if (ignoreCancellation) withContext(NonCancellable) { release.await() } else release.await()
                }
                val done = request.turns.last().exchanges.size
                if (done < calls.size) AgentReply(calls = listOf(ToolCall("c$done", "ssh_command", buildJsonObject {
                    put("profile_id", "p"); put("connection_id", "c"); put("command", calls[done].command)
                }))) else AgentReply("done")
            }
        }, { now }, stoppingOut = stopping, removed = removed, grants = grants, webHttp = webHttp)
        init { live += this }
        override fun close() { release.complete(Unit); owner.shutdown(); scope.cancel() }
        fun results() = requests.last().turns.last().exchanges.flatMap { it.results }
    }

    private fun <T> eventually(what: String, seconds: Long = 5, check: () -> T?): T {
        val until = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < until) { check()?.let { return it }; Thread.sleep(5) }
        throw AssertionError("Timed out: $what")
    }
    private fun AssistantConversation.card() = eventually("card") { state.value.confirmation }
    private fun Harness.idle() { eventually("idle") { owner.activity.value.takeIf { it == ChatActivity.IDLE } } }
    private fun Harness.grantKey() = GrantKey(ru.adsrv.frpjump.ops.ActionClass.CONNECTION_CHANGE, GrantTarget("p", "c"))
    private fun Harness.granted() = grants.covers(AssistantToolId.SSH_COMMAND, grantKey())
    private fun Harness.send(chat: AssistantConversation, text: String = "go") {
        eventually("history loaded") { chat.state.value.takeIf { !it.loading } }
        chat.edit(text); chat.send()
    }

    /** What the chat's menu does on Clear (AssistantChatViewModel.clearHistory) with the app's shared Undo. */
    private fun Harness.clear(chat: AssistantConversation) {
        assertTrue(chat.hideHistory())
        undo!!.enqueue(AssistantChatOwner.HISTORY_UNDO_KEY, commit = { chat.deleteHistory() }, undo = { chat.reloadHistory() })
    }
    private fun Harness.answered(chat: AssistantConversation, text: String) {
        send(chat, text); eventually("answer") { chat.state.value.takeIf { it.turns.size == 1 && !it.busy } }
        eventually("saved") { storage.inner.text?.takeIf { it.contains(text) } }
        requests.clear()
    }
    /** The owner closes the idle conversation: attaching then gives a new one. */
    private fun Harness.reopened(old: AssistantConversation): AssistantConversation =
        eventually("conversation closed") { owner.attach().let { c -> if (c !== old) c else { owner.detach(); null } } }

    @Test fun `leaving the chat during a pending clear keeps the conversation, the draft and reopening returns it`() {
        val h = Harness(withUndo = true)
        val chat = h.owner.attach(); h.answered(chat, "old question")
        h.clear(chat); chat.edit("typed during clear")
        h.owner.detach()
        val again = h.owner.attach()
        assertSame(chat, again)
        assertTrue(again.state.value.clearing); assertFalse(again.state.value.loading); assertEquals("typed during clear", again.state.value.draft)
        h.owner.detach()
        h.undo!!.commit(AssistantChatOwner.HISTORY_UNDO_KEY)
        eventually("draft saved at close") { h.storage.inner.text?.takeIf { it.contains("typed during clear") } }
        val next = h.reopened(chat)
        eventually("loaded") { next.state.value.takeIf { !it.loading && it.draft == "typed during clear" } }
        assertTrue(next.state.value.turns.isEmpty())
        h.owner.detach()
    }

    @Test fun `Undo after leaving the chat brings back the records and both drafts`() {
        val h = Harness(withUndo = true)
        val chat = h.owner.attach(); h.answered(chat, "old question")
        chat.edit("saved draft")
        h.clear(chat); chat.edit("typed during clear"); h.owner.detach()
        h.undo!!.undoAll()
        eventually("draft saved at close") { h.storage.inner.text?.takeIf { it.contains("typed during clear") } }
        val next = h.reopened(chat)
        eventually("loaded") { next.state.value.takeIf { !it.loading && !it.restoring && it.draft == "saved draft\ntyped during clear" } }
        assertEquals(1, next.state.value.turns.size)
        h.owner.detach()
    }

    @Test fun `a Send waiting for the commit is not lost when the chat is left while the clear runs`() {
        val h = Harness(withUndo = true)
        val chat = h.owner.attach(); h.answered(chat, "old question")
        h.storage.holdDelete = java.util.concurrent.CountDownLatch(1)
        h.clear(chat); chat.edit("new question"); chat.send()
        assertTrue(h.storage.inDelete.await(5, java.util.concurrent.TimeUnit.SECONDS))
        h.owner.detach()
        assertSame(chat, h.owner.attach()); h.owner.detach()
        h.storage.holdDelete!!.countDown()
        eventually("request") { h.requests.singleOrNull() }
        assertEquals(listOf("new question"), h.requests.single().turns.map { it.user })
        eventually("reply saved") { h.storage.inner.text?.takeIf { it.contains("new question") && !it.contains("old question") } }
    }

    @Test fun `with the real Undo wiring a Send during a pending clear commits at once`() {
        val h = Harness(withUndo = true)
        val chat = h.owner.attach(); h.answered(chat, "old question")
        h.clear(chat)
        assertEquals(listOf(AssistantChatOwner.HISTORY_UNDO_KEY), h.undo!!.waitingKeys())
        chat.edit("go"); chat.send()
        eventually("request without waiting for the notice") { h.requests.singleOrNull() }
        assertEquals(listOf("go"), h.requests.single().turns.map { it.user })
        assertTrue(h.undo.waitingKeys().isEmpty())
        h.owner.detach()
    }


    @Test fun `each Send of the app-lived owner reads the Tools switches at that moment`() {
        val h = Harness(withProfiles = true)
        val chat = h.owner.attach()
        h.settings.setAssistantTool(AssistantToolId.PROFILE_INFORMATION, true)
        h.send(chat, "first"); eventually("first request") { h.requests.size.takeIf { it >= 1 } }; eventually("first done") { chat.state.value.takeIf { !it.busy } }
        assertTrue(h.requests.last().tools.any { it.name == "profile_information" })
        val before = h.requests.size
        h.settings.setAssistantTool(AssistantToolId.PROFILE_INFORMATION, false)
        h.send(chat, "second"); eventually("second request") { h.requests.size.takeIf { it > before } }
        assertEquals(before + 1, h.requests.size)
        assertTrue(h.requests.last().tools.none { it.name == "profile_information" })
        h.owner.detach()
    }

    @Test fun `a Send outlives its screen and the reply is in the saved history on return`() {
        val h = Harness(holdAt = 1)
        val first = h.owner.attach(); h.send(first); runBlocking { withTimeout(5000) { h.entered.await() } }
        h.owner.detach()
        assertEquals(ChatActivity.WORKING, h.owner.activity.value)
        h.release.complete(Unit); h.idle()
        val again = h.owner.attach()
        assertNotSame("the first conversation closed once the attempt ended with no screen", first, again)
        val turn = eventually("restored") { again.state.value.turns.singleOrNull() }
        assertEquals("go", turn.user); assertEquals("done", turn.answer)
        assertEquals("done", runBlocking { h.history.load()!!.records.single().exchanges.single().reply.text })
    }

    @Test fun `reopening while the attempt runs gets the same conversation and Stop stops that attempt`() {
        val h = Harness(listOf(Call("uptime")), holdAt = 1)
        val first = h.owner.attach(); h.send(first); runBlocking { withTimeout(5000) { h.entered.await() } }
        h.owner.detach()
        val again = h.owner.attach()
        assertSame(first, again); assertTrue(again.state.value.busy)
        again.stop(); h.idle()
        assertEquals(0, h.executed.get())
        h.owner.detach()
        val restored = h.owner.attach()
        eventually("interrupted turn restored") { restored.state.value.turns.singleOrNull()?.takeIf { it.interrupted } }
    }

    @Test fun `the conversation closes only when no screen and no attempt remain, and the grants stay because they are the app's`() {
        val h = Harness(listOf(Call("uptime")))
        val first = h.owner.attach(); h.send(first)
        first.answer(first.card().id, ConfirmationDecision.SESSION); h.idle()
        assertTrue("the attempt ended, the screen stays: the session lasts", h.granted())
        assertSame(first, h.owner.attach())
        h.owner.detach()
        assertTrue("one screen is still attached", h.granted())
        h.owner.detach()
        assertTrue("screen gone and no attempt: the conversation closes, the grant is the tunnel's, not the chat's", h.granted())
        assertNull(h.owner.confirmations)
        assertNotSame(first, h.owner.attach())
    }

    @Test fun `a session grant survives leaving while the attempt runs and after it ends`() {
        val h = Harness(listOf(Call("a"), Call("b")), holdAt = 2)
        val chat = h.owner.attach(); h.send(chat)
        chat.answer(chat.card().id, ConfirmationDecision.SESSION)
        runBlocking { withTimeout(5000) { h.entered.await() } }
        h.owner.detach()
        assertTrue("no screen, the attempt still runs: the grant stays", h.granted())
        h.release.complete(Unit); h.idle()
        assertEquals("the grant covered the second call: only one question", 2, h.executed.get())
        assertTrue("both ended: the grant stays until the tunnel closes or a guard ends it", h.granted())
    }

    @Test fun `a card raised after leaving waits, is shown on return and can be answered`() {
        val h = Harness(listOf(Call("uptime")), holdAt = 1)
        val chat = h.owner.attach(); h.send(chat); runBlocking { withTimeout(5000) { h.entered.await() } }
        h.owner.detach()
        h.release.complete(Unit)
        eventually("waiting") { h.owner.activity.value.takeIf { it == ChatActivity.WAITING } }
        Thread.sleep(100); assertEquals(0, h.executed.get())
        val back = h.owner.attach(); assertSame(chat, back)
        val card = back.state.value.confirmation!!
        back.answer(card.id, ConfirmationDecision.ONCE); h.idle()
        assertEquals(1, h.executed.get())
    }

    @Test fun `an answer after five real minutes is ignored and nothing runs`() {
        val h = Harness(listOf(Call("uptime")))
        val chat = h.owner.attach(); h.send(chat)
        val card = chat.card()
        h.now += 300_000
        chat.answer(card.id, ConfirmationDecision.ONCE); h.idle()
        assertEquals(0, h.executed.get())
        val result = h.results().single()
        assertEquals(ToolOutcome.DECLINED, result.outcome); assertEquals(ConfirmationTexts.NO_ANSWER, result.text)
    }

    @Test fun `just under five real minutes the answer still runs`() {
        val h = Harness(listOf(Call("uptime")))
        val chat = h.owner.attach(); h.send(chat)
        val card = chat.card()
        h.now += 299_999
        chat.answer(card.id, ConfirmationDecision.ONCE)
        eventually("attempt complete") { chat.state.value.takeIf { !it.busy } }
        assertEquals(1, h.executed.get())
    }

    @Test fun `a card that runs out with no screen attached ends the whole attempt, the second call is never asked, and the conversation closes`() {
        val h = Harness(listOf(Call("a"), Call("b")))
        val chat = h.owner.attach(); h.send(chat)
        chat.card()
        h.owner.detach()
        h.now += 300_001
        eventually("attempt ended", 15) { h.owner.activity.value.takeIf { it == ChatActivity.IDLE } }
        assertEquals("nothing ran", 0, h.executed.get())
        assertEquals("the second call was never proposed, so never asked", 1, h.requests.size)
        assertNull("no screen and no attempt: the conversation closed", h.owner.confirmations)
        assertEquals(ChatEnd.UNANSWERED, h.owner.lastEnd.value)
        val saved = runBlocking { h.history.load()!!.records.single() }
        assertEquals(SavedTurnState.INTERRUPTED, saved.status)
        val result = saved.exchanges.last().results.single()
        assertEquals(ToolOutcome.DECLINED.name, result.outcome); assertEquals(ConfirmationTexts.NO_ANSWER, result.text)
        val back = h.owner.attach()
        val turn = eventually("restored") { back.state.value.turns.singleOrNull() }
        assertTrue("its own note, not the interrupted one", turn.unanswered)
        assertEquals("seeing the chat again clears the end", ChatEnd.NONE, h.owner.lastEnd.value)
    }

    @Test fun `lastEnd tells a reply from the owner's Stop, and a new Send clears it`() {
        val h = Harness(holdAt = 1)
        val first = h.owner.attach(); h.send(first); runBlocking { withTimeout(5000) { h.entered.await() } }
        h.owner.detach()
        h.release.complete(Unit); h.idle()
        assertEquals(ChatEnd.COMPLETED, h.owner.lastEnd.value)
        val again = h.owner.attach()
        assertEquals("a screen attaching clears the end", ChatEnd.NONE, h.owner.lastEnd.value)
        eventually("restored") { again.state.value.turns.singleOrNull() }
        h.owner.detach(); h.idle()

        val stopped = Harness(holdAt = 1)
        val chat = stopped.owner.attach(); stopped.send(chat); runBlocking { withTimeout(5000) { stopped.entered.await() } }
        stopped.owner.detach()
        stopped.owner.stop(); stopped.idle()
        assertEquals("the owner's Stop reports no end", ChatEnd.NONE, stopped.owner.lastEnd.value)
    }

    @Test fun `a new Send clears the end of the previous attempt while the screen stays attached`() {
        val h = Harness(holdAt = 2)
        val chat = h.owner.attach(); h.send(chat)
        eventually("the end is told") { h.owner.lastEnd.value.takeIf { it != ChatEnd.NONE } }
        h.idle()
        assertEquals(ChatEnd.COMPLETED, h.owner.lastEnd.value)
        h.send(chat, "again"); runBlocking { withTimeout(5000) { h.entered.await() } }
        eventually("the new attempt runs") { h.owner.activity.value.takeIf { it != ChatActivity.IDLE } }
        assertEquals("the end of the first attempt is gone while the second runs", ChatEnd.NONE, h.owner.lastEnd.value)
        h.release.complete(Unit)
        eventually("the second end is told") { h.owner.lastEnd.value.takeIf { it == ChatEnd.COMPLETED } }
    }

    @Test fun `a Stop that the provider ignores leaves no end, even when its late reply arrives`() {
        val h = Harness(holdAt = 1, ignoreCancellation = true)
        val chat = h.owner.attach(); h.send(chat); runBlocking { withTimeout(5000) { h.entered.await() } }
        h.owner.stop()
        eventually("stopping") { h.stopping.value.takeIf { it } }
        h.release.complete(Unit)
        eventually("attempt complete") { chat.state.value.takeIf { !it.busy } }
        eventually("stopping cleared") { true.takeIf { !h.stopping.value } }
        assertEquals(ChatEnd.NONE, h.owner.lastEnd.value)
        assertFalse("stopping is cleared when the attempt is over", h.stopping.value)
    }

    @Test fun `a failed attempt reports FAILED`() {
        val h = Harness(failing = true)
        val chat = h.owner.attach(); h.send(chat)
        eventually("the end is told") { h.owner.lastEnd.value.takeIf { it != ChatEnd.NONE } }
        h.idle()
        assertEquals(ChatEnd.FAILED, h.owner.lastEnd.value)
    }

    @Test fun `with the screen attached the same expiry only declines that call and the second card is raised`() {
        val h = Harness(listOf(Call("a"), Call("b")))
        val chat = h.owner.attach(); h.send(chat)
        val first = chat.card()
        h.now += 300_001
        val second = eventually("second card", 15) { chat.state.value.confirmation?.takeIf { it.id != first.id } }
        assertEquals("b", second.command); assertEquals(0, h.executed.get())
        assertEquals(ChatEnd.NONE, h.owner.lastEnd.value)
        chat.answer(second.id, ConfirmationDecision.DENY); h.idle()
        val results = h.results()
        assertEquals(ConfirmationTexts.NO_ANSWER, results.first().text); assertEquals(ConfirmationTexts.DECLINED, results.last().text)
        assertEquals("done", chat.state.value.turns.singleOrNull()?.answer ?: "done")
    }

    @Test fun `a screen back before the expiry keeps the card waiting, and the expiry with it attached only declines`() {
        val h = Harness(listOf(Call("a"), Call("b")))
        val chat = h.owner.attach(); h.send(chat)
        val first = chat.card()
        h.owner.detach()
        h.now += 100_000
        assertSame(chat, h.owner.attach())
        Thread.sleep(200)
        assertEquals(first.id, chat.state.value.confirmation?.id); assertEquals(ChatActivity.WAITING, h.owner.activity.value)
        h.now += 200_001
        val second = eventually("second card", 15) { chat.state.value.confirmation?.takeIf { it.id != first.id } }
        assertEquals("b", second.command); assertEquals(0, h.executed.get())
        chat.answer(second.id, ConfirmationDecision.DENY); h.idle()
    }

    @Test fun `a card that ran out while away and is noticed after the return still ended the attempt`() {
        val h = Harness(listOf(Call("a"), Call("b")))
        val chat = h.owner.attach(); h.send(chat)
        chat.card()
        h.owner.detach()
        h.now += 300_001
        h.owner.attach()
        eventually("attempt ended", 15) { chat.state.value.takeIf { !it.busy } }
        assertEquals(0, h.executed.get()); assertEquals(1, h.requests.size)
    }

    @Test fun `disable acts with no screen, stops the attempt and nothing runs`() {
        val h = Harness(listOf(Call("uptime")))
        val chat = h.owner.attach(); h.send(chat); chat.card()
        h.owner.detach()
        h.settings.update { it.copy(assistantEnabled = false) }
        h.idle()
        assertEquals(0, h.executed.get()); assertNull(h.owner.confirmations)
    }

    @Test fun `a provider change acts with no screen, stops the attempt and nothing runs`() {
        val h = Harness(listOf(Call("uptime")))
        val chat = h.owner.attach(); h.send(chat); chat.card()
        h.owner.detach()
        h.store.save(AssistantProviderDraft(AssistantProviderSettings(model = "new"), h.store.state.value.revision))
        h.idle()
        assertEquals(0, h.executed.get())
    }

    @Test fun `a tool switched off ends its grant with no screen`() {
        val h = Harness(listOf(Call("a"), Call("b")), holdAt = 2)
        val chat = h.owner.attach(); h.send(chat)
        chat.answer(chat.card().id, ConfirmationDecision.SESSION)
        runBlocking { withTimeout(5000) { h.entered.await() } }
        h.owner.detach()
        assertTrue(h.granted())
        h.settings.setAssistantTool(AssistantToolId.SSH_COMMAND, false)
        assertFalse("the grant no longer covers it", h.granted())
        // The second call, which the grant would have covered, now asks.
        h.release.complete(Unit)
        assertEquals("b", chat.card().command)
        assertEquals(1, h.executed.get())
        chat.stop(); h.idle()
    }

    @Test fun `the profile's removal stops the attempt through the owner and nothing runs`() {
        val h = Harness(listOf(Call("uptime")))
        val chat = h.owner.attach(); h.send(chat); chat.card()
        h.owner.detach()
        h.owner.stop()
        h.idle()
        assertEquals(0, h.executed.get())
    }

    @Test fun `the indicator follows working, waiting and the end`() {
        val h = Harness(listOf(Call("uptime")), holdAt = 1)
        assertEquals(ChatActivity.IDLE, h.owner.activity.value)
        val chat = h.owner.attach(); h.send(chat); runBlocking { withTimeout(5000) { h.entered.await() } }
        eventually("working") { h.owner.activity.value.takeIf { it == ChatActivity.WORKING } }
        h.release.complete(Unit)
        val card = chat.card()
        eventually("waiting") { h.owner.activity.value.takeIf { it == ChatActivity.WAITING } }
        chat.answer(card.id, ConfirmationDecision.ONCE)
        eventually("idle after the end") { chat.state.value.takeIf { !it.busy } }
        h.owner.detach(); h.idle()
    }

    @Test fun `the draft is saved when the screen is left`() {
        val h = Harness()
        val chat = h.owner.attach()
        eventually("history loaded") { chat.state.value.takeIf { !it.loading } }
        chat.edit("a half written question")
        h.owner.detach()
        val back = h.owner.attach()
        assertNotSame(chat, back)
        eventually("draft restored") { back.state.value.draft.takeIf { it == "a half written question" } }
    }

    @Test fun `no conversation is built before the first attach`() {
        val h = Harness()
        assertNull(h.owner.confirmations); assertEquals(ChatActivity.IDLE, h.owner.activity.value)
        h.owner.stop(); h.owner.detach()
        assertNull(h.owner.confirmations)
    }

    @Test fun `the removal of the profile stops the attempt with no screen and nothing runs`() {
        val h = Harness(listOf(Call("uptime")))
        val chat = h.owner.attach(); h.send(chat); chat.card()
        h.owner.detach()
        h.removed.value = true
        h.idle()
        assertEquals(0, h.executed.get())
    }

    @Test fun `a conversation that is no longer live cannot write the indicator`() {
        val h = Harness()
        val first = h.owner.attach()
        h.owner.detach()
        assertNull(h.owner.confirmations)
        h.owner.publish(first, ChatActivity.WORKING)
        assertEquals(ChatActivity.IDLE, h.owner.activity.value)
        val second = h.owner.attach()
        h.owner.publish(first, ChatActivity.WAITING)
        assertEquals(ChatActivity.IDLE, h.owner.activity.value)
        h.owner.publish(second, ChatActivity.WORKING)
        assertEquals(ChatActivity.WORKING, h.owner.activity.value)
        h.owner.detach()
    }

    @Test fun `the indicator is idle once the attempt ends while a screen stays attached`() {
        val h = Harness(listOf(Call("uptime")))
        val chat = h.owner.attach(); h.send(chat)
        chat.answer(chat.card().id, ConfirmationDecision.ONCE)
        eventually("not busy") { chat.state.value.takeIf { !it.busy } }
        eventually("idle") { h.owner.activity.value.takeIf { it == ChatActivity.IDLE } }
        assertSame(chat, h.owner.attach())
        h.owner.detach(); h.owner.detach()
    }

    @Test fun `a lease keeps a running attempt through recreation and entry loss, and gone is idempotent`() {
        val h = Harness(holdAt = 1)
        val lease = AssistantChatLease(h.owner)
        val chat = lease.conversation; h.send(chat); runBlocking { withTimeout(5000) { h.entered.await() } }
        // Recreation: the same model, nothing happens to the lease.
        assertSame(chat, lease.conversation)
        // The entry is saved and popped (the model may stay), then restored while the attempt still runs.
        lease.gone(); lease.gone()
        assertSame(chat, lease.back()); assertSame(chat, lease.back())
        lease.gone()
        h.release.complete(Unit); h.idle()
        assertNull("both ended with one hold given up (a second gone did not count twice)", h.owner.confirmations)
        assertNotSame("an idle conversation was closed; coming back builds a new one", chat, lease.back())
        lease.gone()
    }

    @Test fun `detaching against completion and attaching during a close never hands out a closed conversation`() {
        repeat(60) { round ->
            val h = Harness()
            try {
                val chat = h.owner.attach(); h.send(chat)
                val back = java.util.concurrent.atomic.AtomicReference<AssistantConversation>()
                val a = Thread { h.owner.detach() }
                val b = Thread { Thread.sleep((round % 4).toLong()); back.set(h.owner.attach()) }
                a.start(); b.start(); a.join(); b.join()
                val taken = back.get()
                // A closed conversation ignores edits; a live one takes them as soon as its history is read.
                eventually("live conversation") { taken.edit("x"); taken.state.value.takeIf { it.draft == "x" } }
                h.owner.detach()
                h.idle()
                assertNull(h.owner.confirmations)
            } finally { h.close() }
        }
    }

    // ---- Р56: the decline and the "Turn on" follow-up through the real owner wiring ----

    @Test fun `a decline of a tool that is on is dropped when the history loads, and a live switch-on drops one too`() {
        val h = Harness()
        h.storage.inner.text = """{"version":1,"records":[],"draft":"","omitted":false,"contextStart":0,"declinedTools":["ssh_command","read_page","web_search"]}"""
        val chat = h.owner.attach()
        eventually("restored") { chat.state.value.takeIf { !it.loading && it.declinedTools.isNotEmpty() } }
        assertEquals("ssh_command is on, the others are off", setOf("read_page", "web_search"), chat.state.value.declinedTools)
        h.settings.setAssistantTool(AssistantToolId.READ_PAGE, true)
        eventually("live") { chat.state.value.takeIf { it.declinedTools == setOf("web_search") } }
        h.owner.detach()
    }

    @Test fun `a changing ssh_command call still asks after Turn on`() {
        val ask = ToolCall("a", "request_tool", buildJsonObject { put("name", "ssh_command"); put("why", "synthetic") })
        val run = ToolCall("c0", "ssh_command", buildJsonObject { put("profile_id", "p"); put("connection_id", "c"); put("command", "uptime") })
        val h = Harness(sshOn = false, script = { request ->
            val done = request.turns.last().exchanges.size
            when {
                request.turns.size == 1 -> if (done == 0) AgentReply(calls = listOf(ask)) else AgentReply("Ask the owner")
                done == 0 -> AgentReply(calls = listOf(run))
                else -> AgentReply("done")
            }
        })
        val chat = h.owner.attach()
        h.send(chat, "first")
        eventually("first answer") { chat.state.value.takeIf { it.turns.size == 1 && !it.busy } }
        assertEquals(listOf("ssh_command"), chat.state.value.turns.single().askedTools)
        h.settings.setAssistantTool(AssistantToolId.SSH_COMMAND, true)
        chat.sendOwnerMessage("Turned on")
        val card = chat.card()
        assertEquals("nothing ran before the owner answered", 0, h.executed.get())
        chat.answer(card.id, ConfirmationDecision.ONCE)
        eventually("ran once") { h.executed.get().takeIf { it == 1 } }
        h.idle()
        h.owner.detach()
    }
    @Test fun `attachments survive failed admission and are consumed only by a manual send`() {
        val h = Harness(script = { request -> AgentReply(if (request.turns.last().user.contains("[tunnel:synthetic]")) "Answer\n\n[tunnel:synthetic]" else "Answer") })
        val chat = h.owner.attach()
        eventually("loaded") { chat.state.value.takeIf { !it.loading } }
        val item = ru.adsrv.frpjump.assistant.chat.ChatAttachment("tunnel", "Work · panel", profileId = "p1", device = "router", port = 443,
            connectionId = "c1", reference = "[tunnel:synthetic]", tunnelKind = "WEB", https = true)
        assertTrue(h.owner.attach(item))
        chat.send() // empty draft is rejected
        assertEquals(listOf(item), h.owner.attachments.value)
        chat.edit("check")
        chat.sendOwnerMessage("fixed follow-up")
        eventually("fixed reply") { chat.state.value.takeIf { it.turns.size == 1 && !it.busy } }
        assertEquals(listOf(item), h.owner.attachments.value)
        assertFalse(h.requests.last().turns.last().user.contains("[tunnel:synthetic]"))
        chat.send()
        eventually("manual reply") { chat.state.value.takeIf { it.turns.size == 2 && !it.busy } }
        assertTrue(h.owner.attachments.value.isEmpty())
        assertTrue(h.requests.last().turns.last().user.contains("[tunnel:synthetic]"))
        val turn = chat.state.value.turns.last()
        assertEquals(listOf(item), turn.attachments)
        assertEquals(listOf("[tunnel:synthetic]"), ru.adsrv.frpjump.ui.settings.referenceAnswer(turn.answer, turn.receipts, turn.attachments).references.map { it.token })
    }

    @Test fun `identity dedup preserves different profiles and rejects an oversized selection atomically`() {
        val h = Harness()
        val a = ru.adsrv.frpjump.assistant.chat.ChatAttachment("device", "Same · device", profileId = "p1", device = "device")
        val b = a.copy(profileId = "p2")
        assertTrue(h.owner.attachAll(listOf(a, b, a)))
        assertEquals(listOf(a, b), h.owner.attachments.value)
        assertFalse(h.owner.attachAll((3..10).map { a.copy(profileId = "p$it") }))
        assertEquals(listOf(a, b), h.owner.attachments.value)
        h.owner.removeAttachment(a)
        assertEquals(listOf(b), h.owner.attachments.value)
        h.settings.update { it.copy(assistantEnabled = false) }
        assertFalse(h.owner.attach(a))
        assertEquals(listOf(b), h.owner.attachments.value)
    }

    @Test fun `WB device context deduplicates exact controller and grants no reference`() {
        val h = Harness()
        val item = ru.adsrv.frpjump.assistant.chat.ChatAttachment("wb_device", "Boiler · WB-1 · Workshop",
            profileId = "cloud", device = "Boiler", organizationId = "org", controllerId = "controller", serial = "WB-1", organization = "Workshop")
        assertTrue(item.valid())
        assertEquals(null, item.toolReference())
        val renamed = item.copy(label = "New name", device = "New name")
        val replaced = item.copy(controllerId = "other")
        assertTrue(h.owner.attachAll(listOf(item, renamed, replaced)))
        assertEquals(listOf(renamed, replaced), h.owner.attachments.value)
        assertFalse(item.copy(serial = "").valid())
        assertFalse(item.copy(organizationId = "").valid())
        assertFalse(item.copy(controllerId = "").valid())
    }

    @Test fun `same terminal number in a new incarnation remains distinct and saved entry refreshes`() {
        val h = Harness()
        val a = ru.adsrv.frpjump.assistant.chat.ChatAttachment("ssh_session", "same", profileId = "p", device = "d", sessionId = 1, reference = "[terminal:first]")
        val b = a.copy(reference = "[terminal:second]")
        assertTrue(h.owner.attachAll(listOf(a, b)))
        assertEquals(listOf(a, b), h.owner.attachments.value)
        val saved = a.copy(kind = "saved_ssh_session", sessionKey = "tmux")
        val updated = saved.copy(reference = "[terminal:new]")
        assertTrue(h.owner.attachAll(listOf(saved, updated)))
        assertEquals(listOf(a, b, updated), h.owner.attachments.value)
    }

    @Test fun `pending context survives idle chat closure and sent metadata survives history reload`() {
        val h = Harness()
        val chat = h.owner.attach()
        eventually("history loaded") { chat.state.value.takeIf { !it.loading } }
        val item = ru.adsrv.frpjump.assistant.chat.ChatAttachment("device", "Work · router", profileId = "p1", device = "router")
        assertTrue(h.owner.attach(item))
        h.owner.detach()
        val reopened = h.reopened(chat)
        eventually("reloaded") { reopened.state.value.takeIf { !it.loading } }
        assertEquals(listOf(item), h.owner.attachments.value)
        h.send(reopened, "status")
        eventually("answer") { reopened.state.value.takeIf { it.turns.size == 1 && !it.busy } }
        eventually("stored context") { h.storage.inner.text?.takeIf { it.contains("router") } }
        h.owner.detach()
        val restored = h.reopened(reopened)
        eventually("history restored") { restored.state.value.takeIf { !it.loading && it.turns.size == 1 } }
        assertEquals(listOf(item), restored.state.value.turns.single().attachments)
        assertTrue(h.owner.attachments.value.isEmpty())
    }

    private fun fileScript(request: AgentRequest): AgentReply {
        val current = request.turns.last(); val step = current.exchanges.size
        if (step > 0) return AgentReply("done")
        val create = current.user.startsWith("create")
        val args = if (create) buildJsonObject { put("name", "note.txt"); put("text", "private sample") } else buildJsonObject { }
        return AgentReply(calls = listOf(ToolCall("file", if (create) "temp_file_create" else "temp_file_list", args)))
    }
    private fun Harness.fileCall(chat: AssistantConversation, question: String): ToolResult {
        val before = requests.size
        send(chat, question)
        eventually("workspace reply") { chat.state.value.takeIf { !it.busy && requests.size > before && it.turns.isNotEmpty() } }
        return requests.last().turns.last().exchanges.flatMap { it.results }.last()
    }

    @Test fun `workspace end to end create list and explicit read through the real owner`() {
        val h = Harness(script = { request ->
            val exchanges = request.turns.last().exchanges
            when (exchanges.size) {
                0 -> AgentReply(calls = listOf(ToolCall("create", "temp_file_create", buildJsonObject { put("name", "note.txt"); put("text", "private sample") })))
                1 -> AgentReply(calls = listOf(ToolCall("list", "temp_file_list", buildJsonObject { })))
                2 -> {
                    val id = Json.parseToJsonElement(exchanges[0].results.single().text).jsonObject.getValue("file").jsonObject.getValue("id").jsonPrimitive.content
                    AgentReply(calls = listOf(ToolCall("read", "temp_file_read", buildJsonObject { put("id", id) })))
                }
                else -> AgentReply("done")
            }
        })
        h.settings.update { it.copy(assistantTempFiles = true) }
        val chat = h.owner.attach(); h.send(chat)
        eventually("workspace chain") { chat.state.value.takeIf { !it.busy && it.turns.size == 1 } }
        val results = h.requests.last().turns.last().exchanges.flatMap { it.results }
        assertEquals(listOf("temp_file_create", "temp_file_list", "temp_file_read"), results.map { it.name })
        assertTrue(results.all { it.outcome == ToolOutcome.SUCCESS })
        assertFalse(results[0].text.contains("private sample")); assertFalse(results[1].text.contains("private sample"))
        assertTrue(results[2].text.contains("private sample"))
    }

    @Test fun `workspace survives idle close and Undo but committed Clear erases it`() {
        val h = Harness(withUndo = true, script = ::fileScript)
        h.settings.update { it.copy(assistantTempFiles = true) }
        val chat = h.owner.attach(); assertEquals(ToolOutcome.SUCCESS, h.fileCall(chat, "create").outcome)
        h.owner.detach(); val reopened = h.reopened(chat)
        assertTrue(h.fileCall(reopened, "list").text.contains("note.txt"))
        h.clear(reopened); h.undo!!.undoAll()
        eventually("undo") { reopened.state.value.takeIf { !it.clearing && !it.restoring && !it.loading } }
        assertTrue(h.fileCall(reopened, "list").text.contains("note.txt"))
        h.clear(reopened); h.undo!!.commit(AssistantChatOwner.HISTORY_UNDO_KEY)
        eventually("clear") { reopened.state.value.takeIf { !it.clearing && !it.loading } }
        assertFalse(h.fileCall(reopened, "list").text.contains("note.txt"))
    }

    @Test fun `failed Clear leaves workspace intact`() {
        val h = Harness(withUndo = true, script = ::fileScript)
        h.settings.update { it.copy(assistantTempFiles = true) }
        val chat = h.owner.attach(); h.fileCall(chat, "create")
        h.storage.failDelete = true; h.clear(chat); h.undo!!.commit(AssistantChatOwner.HISTORY_UNDO_KEY)
        eventually("failed clear restored") { chat.state.value.takeIf { !it.clearing && !it.loading && !it.restoring && it.historyProblem == ChatHistoryProblem.CLEAR } }
        assertTrue(h.fileCall(chat, "list").text.contains("note.txt"))
    }

    @Test fun `provider revision and assistant disable erase workspace while chat is idle`() {
        for (reason in listOf("provider", "disable")) {
            val h = Harness(script = ::fileScript); h.settings.update { it.copy(assistantTempFiles = true) }
            val chat = h.owner.attach(); h.fileCall(chat, "create"); h.owner.detach(); val reopened = h.reopened(chat); h.owner.detach()
            if (reason == "provider") h.store.save(AssistantProviderDraft(AssistantProviderSettings(model = "m2"), h.store.currentSnapshot.revision, "synthetic"))
            else { h.settings.update { it.copy(assistantEnabled = false) }; h.settings.update { it.copy(assistantEnabled = true) } }
            val next = h.reopened(reopened)
            assertFalse(reason, h.fileCall(next, "list").text.contains("note.txt"))
        }
    }

    @Test fun `switch off and on or Stop at the commit probe cannot revive a stale write`() {
        for (reason in listOf("switch", "stop")) {
            val h = Harness(script = ::fileScript); h.settings.update { it.copy(assistantTempFiles = true) }
            val entered = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
            val first = java.util.concurrent.atomic.AtomicBoolean(true)
            h.settings.assistantChat.probes = ChatProbes(before = { category -> if (category == "temp-file" && first.compareAndSet(true, false)) { entered.countDown(); release.await(5, java.util.concurrent.TimeUnit.SECONDS) } })
            val chat = h.owner.attach(); h.send(chat, "create")
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            if (reason == "switch") { h.settings.update { it.copy(assistantTempFiles = false) }; h.settings.update { it.copy(assistantTempFiles = true) } }
            else chat.stop()
            release.countDown(); eventually("attempt stopped") { chat.state.value.takeIf { !it.busy } }
            h.settings.assistantChat.probes = ChatProbes.None
            assertFalse(reason, h.fileCall(chat, "list").text.contains("note.txt"))
        }
    }

    @Test fun `download dispatch and commit reject revoked switches and changed target through real owner`() {
        for (phase in listOf(1, 3)) for (reason in listOf("web", "temp", "target")) {
            java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
                val worker = kotlin.concurrent.thread(isDaemon = true) {
                    runCatching { server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        input.readLine(); while (!input.readLine().isNullOrEmpty()) { }
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nConnection: close\r\n\r\nhello".toByteArray())
                    } }
                }
                val period = java.util.concurrent.atomic.AtomicInteger(1)
                val web = AssistantWebHttp { WebHttpTarget(server.localPort, false, null, "identity", period.get()) }
                val h = Harness(webHttp = web, script = { request ->
                    if (request.turns.last().user == "list") fileScript(request)
                    else if (request.turns.last().exchanges.isEmpty()) AgentReply(calls = listOf(ToolCall("download", "http_get", buildJsonObject {
                        put("profile_id", "p"); put("connection_id", "c"); put("path", "/file"); put("save_as", "file.bin")
                    }))) else AgentReply("done")
                })
                h.settings.update { it.copy(assistantTempFiles = true, assistantHttpGet = true) }
                val entered = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
                val checks = java.util.concurrent.atomic.AtomicInteger()
                h.settings.assistantChat.probes = ChatProbes(before = { category ->
                    if (category == "temp-file" && checks.incrementAndGet() == phase) { entered.countDown(); release.await(5, java.util.concurrent.TimeUnit.SECONDS) }
                })
                val chat = h.owner.attach(); h.send(chat, "download")
                assertTrue(reason, entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                when (reason) {
                    "web" -> { h.settings.update { it.copy(assistantHttpGet = false) }; h.settings.update { it.copy(assistantHttpGet = true) } }
                    "temp" -> { h.settings.update { it.copy(assistantTempFiles = false) }; h.settings.update { it.copy(assistantTempFiles = true) } }
                    else -> period.incrementAndGet()
                }
                release.countDown(); eventually("download ended") { chat.state.value.takeIf { !it.busy } }
                assertEquals(reason, ToolOutcome.FAILED, h.results().single().outcome)
                h.settings.assistantChat.probes = ChatProbes.None
                assertFalse(reason, h.fileCall(chat, "list").text.contains("file.bin"))
                worker.join(50)
            }
        }
    }

    @Test fun `upload card prevents send after switch target provider or workspace changes`() {
        for (reason in listOf("post", "temp", "target", "deny", "provider", "clear")) {
            java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 1000
                val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
                val seen = worker.submit<Boolean> { try { server.accept().close(); true } catch (_: java.net.SocketTimeoutException) { false } }
                val period = java.util.concurrent.atomic.AtomicInteger(1)
                val http = AssistantWebHttp { WebHttpTarget(server.localPort, false, null, "identity", period.get(), "Profile", "Panel", "device", 8080) }
                val h = Harness(webHttp = http, script = { request ->
                    val exchanges = request.turns.last().exchanges
                    when (exchanges.size) {
                        0 -> AgentReply(calls = listOf(ToolCall("create", "temp_file_create", buildJsonObject { put("name", "note.txt"); put("text", "private") })))
                        1 -> {
                            val id = Json.parseToJsonElement(exchanges[0].results.single().text).jsonObject.getValue("file").jsonObject.getValue("id").jsonPrimitive.content
                            AgentReply(calls = listOf(ToolCall("upload", "http_upload", buildJsonObject { put("profile_id", "p"); put("connection_id", "c"); put("path", "/file"); put("file_id", id) })))
                        }
                        else -> AgentReply("done")
                    }
                })
                h.settings.update { it.copy(assistantHttpPost = true, assistantTempFiles = true) }
                val chat = h.owner.attach(); h.send(chat)
                val card = chat.card()
                assertEquals("note.txt", card.http!!.fileName); assertEquals(7, card.http!!.fileBytes)
                when (reason) {
                    "post" -> { h.settings.update { it.copy(assistantHttpPost = false) }; h.settings.update { it.copy(assistantHttpPost = true) } }
                    "temp" -> { h.settings.update { it.copy(assistantTempFiles = false) }; h.settings.update { it.copy(assistantTempFiles = true) } }
                    "target" -> period.incrementAndGet()
                    "provider" -> h.store.save(AssistantProviderDraft(AssistantProviderSettings(model = "other"), h.store.currentSnapshot.revision, "synthetic"))
                    "clear" -> runBlocking { chat.deleteHistory() }
                }
                if (reason != "provider" && reason != "clear") chat.answer(card.id, if (reason == "deny") ConfirmationDecision.DENY else ConfirmationDecision.ONCE)
                eventually("upload ended") { chat.state.value.takeIf { !it.busy } }
                if (reason != "provider" && reason != "clear") assertEquals(if (reason == "deny") ToolOutcome.DECLINED else ToolOutcome.FAILED, h.results().last().outcome)
                assertFalse(reason, seen.get(3, java.util.concurrent.TimeUnit.SECONDS)); worker.shutdownNow()
            }
        }
    }

}
