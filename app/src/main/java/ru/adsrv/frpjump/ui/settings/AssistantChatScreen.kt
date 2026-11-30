package ru.adsrv.frpjump.ui.settings

import ru.adsrv.frpjump.ui.AppDropdownMenu
import ru.adsrv.frpjump.ui.ShieldCheckGlyph
import ru.adsrv.frpjump.ui.ShieldOffGlyph
import ru.adsrv.frpjump.assistant.chat.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.assistant.*
import ru.adsrv.frpjump.settings.ConfirmationMode
import ru.adsrv.frpjump.ui.AppTheme
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester

@Composable
fun AssistantChatScreen(
    vm: AssistantChatViewModel, onBack: () -> Unit, onSetup: () -> Unit, onOpenTerminal: (Int) -> Unit = {},
    onTerminalReference: (String) -> Unit = {},
    onTunnelReference: (ru.adsrv.frpjump.agent.TunnelReference) -> Unit = {},
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val provider by vm.provider.collectAsStateWithLifecycle()
    val toolsState by vm.tools.state.collectAsStateWithLifecycle()
    var toolsOpen by rememberSaveable { mutableStateOf(false) }
    val attachments by vm.attachments.collectAsStateWithLifecycle()
    var seenAttachments by remember { mutableStateOf(attachments) }
    LaunchedEffect(attachments) {
        if (attachments.any { it !in seenAttachments }) toolsOpen = false
        seenAttachments = attachments
    }
    if (toolsOpen) {
        AssistantToolsRoute(vm.tools, onBack = { toolsOpen = false })
    } else CompositionLocalProvider(LocalChatTextScale provides ru.adsrv.frpjump.settings.ChatTextSize.factor(settings.assistantChatTextSize)) {
        AssistantChatContent(vm.conversation, settings.assistantEnabled, provider, onBack, onSetup, onTools = { toolsOpen = true }, onClear = vm::clearHistory,
            confirmationsOff = settings.assistantConfirmations.global == ConfirmationMode.OFF,
            tools = toolsState.committed, onTurnOn = vm::turnOnRequested, toolsFailed = toolsState.failed,
            attachments = attachments, onRemoveAttachment = vm::removeAttachment,
            onTerminalReference = onTerminalReference, onTunnelReference = onTunnelReference, asks = vm.ownerAsks.collectAsStateWithLifecycle().value, onOpenAsk = { vm.openAsk(it, onOpenTerminal) }, onDismissAsk = vm::dismissAsk)
    }
}

@Composable
private fun attachmentLabel(item: ChatAttachment): String {
    val kind = stringResource(when (item.kind) {
        "device", "wb_device" -> R.string.chat_context_device
        "tunnel", "wb_tunnel" -> R.string.chat_context_tunnel
        "terminal_selection" -> R.string.chat_selected_text
        else -> R.string.chat_context_session
    })
    return if (item.kind == "terminal_selection") kind else "$kind · ${item.label}"
}

@Composable
private fun ChatAttachmentSummary(items: List<ChatAttachment>) {
    items.forEach { Text(it.label, color = AppTheme.colors.muted, modifier = Modifier.testTag("chat_sent_attachment")) }
}

/** Synthetic component tests use this same production owner and UI, not an alternative chat model. */
@Composable
internal fun AssistantChatContent(
    conversation: AssistantConversation, enabled: Boolean, provider: AssistantProviderSnapshot,
    onBack: () -> Unit, onSetup: () -> Unit, onTools: (() -> Unit)? = null, onClear: (() -> Unit)? = null,
    /** Picks the shield in the top bar: struck through and muted while confirmation requests are off, a plain check mark otherwise. */
    confirmationsOff: Boolean = false,
    /** The committed tool switches: "Turn on" is shown only for a tool that is off right now. */
    tools: ru.adsrv.frpjump.settings.AssistantTools = ru.adsrv.frpjump.settings.AssistantTools(),
    /** The "Turn on" button: switches the tool on (the Tools path), then sends the fixed message (the second argument). Null: no button. */
    onTurnOn: ((AssistantToolId, String) -> Unit)? = null,
    /** Tool keys whose switch could not be saved (the Tools binding's failures): shown near that tool's buttons. */
    toolsFailed: Set<String> = emptySet(),
    /** What the assistant asked the owner to act on in its own sessions: a card each, with Open (the session as a tab). */
    asks: List<ru.adsrv.frpjump.assistant.OwnerAsk> = emptyList(), onOpenAsk: ((ru.adsrv.frpjump.assistant.OwnerAsk) -> Unit)? = null,
    onDismissAsk: ((ru.adsrv.frpjump.assistant.OwnerAsk) -> Unit)? = null,
    onTerminalReference: (String) -> Unit = {},
    onTunnelReference: (ru.adsrv.frpjump.agent.TunnelReference) -> Unit = {},
    attachments: List<ru.adsrv.frpjump.assistant.chat.ChatAttachment> = emptyList(), onRemoveAttachment: (ru.adsrv.frpjump.assistant.chat.ChatAttachment) -> Unit = {},
) {
    val state by conversation.state.collectAsStateWithLifecycle()
    val historyScroll = rememberLazyListState()
    // The one owner of "follow the bottom". The list shows the end of the conversation (the bottom of the last item, not its top) when it
    // opens and while the content grows (a new call line, streamed text, a card) or the viewport shrinks (the keyboard). A scroll, by the
    // owner or by an accessibility action, ends the following when it leaves the bottom and resumes it when it ends at the bottom; Send
    // resumes it. A scroll is told from growth by the first visible item and its offset in the layout: growth and a smaller viewport leave them as
    // they were and only make the end reachable (canScrollForward).
    var following by remember { mutableStateOf(true) }
    LaunchedEffect(historyScroll) {
        // From the measured layout, as canScrollForward is: the scroll state's own index and offset change at once on a jump, before the
        // layout does, and a jump would then be read together with the old canScrollForward.
        fun position() = historyScroll.layoutInfo.visibleItemsInfo.firstOrNull()?.let { it.index to it.offset }
        var seen = position()
        snapshotFlow { Triple(position(), historyScroll.canScrollForward, following) }.collect { (at, more, follow) ->
            var follows = follow
            // No item is no scroll: an empty list is at its bottom, and the first item to arrive is growth, not a scroll away.
            if (at == null) { seen = null; following = true; follows = true }
            else if (at != seen) { val moved = seen != null; seen = at; if (moved) { following = !more; follows = following } }
            if (follows && more) try {
                // Content that grows while we scroll leaves the same pair, which the flow does not emit again: look again here. Each pass
                // ends at the real bottom, so a pass that does not is the last (the cap only guards a list that never settles).
                var passes = 0
                var expected = at
                while (following && historyScroll.canScrollForward && passes++ < 20) {
                    // The change that woke us can come from a measure pass, and a scroll forces its own measure: start at the next frame's
                    // beginning. Anything that scrolled the list since the decision (an accessibility jump, say) is the owner's, not ours to undo.
                    withFrameNanos { }
                    if (position() != expected) break
                    historyScroll.scrollToBottom()
                    expected = position(); seen = expected
                }
            } catch (e: CancellationException) {
                // A touch took the list over mid-scroll: its position is the owner's, judged by the next emission. Our own cancel passes on.
                currentCoroutineContext().ensureActive()
            }
        }
    }
    // The field keeps its own cursor; a draft changed from outside (loaded or cleared by Send) puts it at the end.
    var field by remember { mutableStateOf(TextFieldValue(state.draft, TextRange(state.draft.length))) }
    LaunchedEffect(state.draft) {
        val live = conversation.state.value.draft
        if (field.text != live) field = TextFieldValue(live, TextRange(live.length))
    }
    // While the run goes on the sent text is already the user's line in the feed, so the field shows empty; the draft stays in the state
    // (a failed run gives it back), and the text returns with the cursor at its end.
    val sentShown = state.pendingText != null && state.draft == state.pendingText
    LaunchedEffect(sentShown) { if (!sentShown) field = TextFieldValue(field.text, TextRange(field.text.length)) }
    BackHandler { onBack() }
    val setup = when {
        !enabled -> R.string.chat_disabled
        provider.problem != null -> R.string.assistant_provider_read_failed
        provider.settings?.model.isNullOrBlank() -> R.string.chat_setup
        else -> null
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(AppTheme.colors.ground).statusBarsPadding().navigationBarsPadding().imePadding()) {
        val compact = maxHeight < 400.dp
        val noticeMax = if (compact) Dp.Infinity else maxHeight * 0.15f
        val cardInView = remember { BringIntoViewRequester() }
        val titleText = stringResource(R.string.chat_title)
        val titleStyle = MaterialTheme.typography.titleLarge
        val density = LocalDensity.current
        // When a question appears in the compact (scrolling) layout, show it from its top: tool, target and command first.
        LaunchedEffect(state.confirmation?.id) { if (compact && state.confirmation != null) cardInView.bringIntoView() }
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("chat_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                }
                Text(titleText, style = titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag("chat_title"))
                // One icon for the Tools screen; its look says whether confirmation requests are on (no colour alarm: off is the usual state).
                onTools?.let { action ->
                    IconButton(onClick = action, modifier = Modifier.testTag("chat_tools")) {
                        Icon(if (confirmationsOff) ShieldOffGlyph else ShieldCheckGlyph,
                            stringResource(if (confirmationsOff) R.string.chat_tools_confirmations_off else R.string.chat_tools_confirmations_on),
                            tint = if (confirmationsOff) AppTheme.colors.muted else AppTheme.colors.ink)
                    }
                }
                onClear?.let { clear ->
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menu = true }, enabled = state.menuEnabled || state.waits.isNotEmpty()) {
                            Icon(Icons.Default.MoreVert, stringResource(R.string.chat_history_actions))
                        }
                        AppDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            // Cancelling every wait is a different action from Stop (which stops only the reply): shown while any wait runs.
                            if (state.waits.isNotEmpty()) DropdownMenuItem(text = { Text(stringResource(R.string.chat_waits_cancel_all, state.waits.size)) },
                                modifier = Modifier.testTag("chat_waits_cancel_all"), onClick = { menu = false; conversation.cancelAllWaits() })
                            DropdownMenuItem(text = { Text(stringResource(R.string.chat_history_clear)) }, enabled = state.menuEnabled, onClick = { menu = false; clear() })
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth().then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier).testTag("chat_body"),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.loading || state.restoring || state.sending) LinearProgressIndicator(Modifier.fillMaxWidth())
                // Plain-text notices above and below the history are capped (and scroll) so that a long one at large font cannot squeeze the
                // history away; buttons (setup, retry) stay outside the cap and always visible.
                if (setup != null) {
                    Text(stringResource(setup))
                    TextButton(onClick = onSetup, modifier = Modifier.testTag("chat_setup")) {
                        Text(stringResource(if (!enabled) R.string.chat_assistant_settings else R.string.assistant_provider_title))
                    }
                }
                state.historyProblem?.let { problem ->
                    Text(stringResource(when (problem) {
                        ChatHistoryProblem.READ -> R.string.chat_history_read_failed
                        ChatHistoryProblem.WRITE -> R.string.chat_history_write_failed
                        ChatHistoryProblem.CLEAR -> R.string.chat_history_clear_failed
                    }), color = AppTheme.colors.error)
                    TextButton(onClick = conversation::retryHistory, enabled = state.retryEnabled) { Text(stringResource(R.string.chat_history_retry)) }
                }
                if (state.compaction != null || state.contextChanged || state.omitted) CappedNotices(noticeMax, "chat_notices_above") {
                    state.compaction?.let { Text(stringResource(when (it) {
                        Compaction.TOOL_OUTPUT -> R.string.chat_compacted_tools
                        Compaction.MODEL -> R.string.chat_compacted_model
                        Compaction.NO_MODEL -> R.string.chat_compacted_digest
                    }), color = AppTheme.colors.muted, modifier = Modifier.testTag("chat_compacted")) }
                    if (state.contextChanged) Text(stringResource(R.string.chat_context_changed), color = AppTheme.colors.muted)
                    if (state.omitted) Text(stringResource(R.string.chat_omitted), color = AppTheme.colors.muted)
                }
                // While a question is open the message field (disabled during a run anyway) is hidden; Stop stays at the bottom.
                val asking = state.asking
                val history: @Composable (Modifier) -> Unit = { modifier -> ChatFeedScale { LazyColumn(modifier.fillMaxWidth().testTag("chat_history"), state = historyScroll, verticalArrangement = Arrangement.spacedBy(TURN_GAP)) {
                    itemsIndexed(state.turns) { index, turn ->
                        Column(verticalArrangement = Arrangement.spacedBy(PART_GAP)) {
                            // Events of waits are muted lines of their own; a turn they started has no message of the owner's.
                            ChatEventLines(turn.events)
                            if (!turn.eventOnly) { ChatUserMessage(turn.user); ChatAttachmentSummary(turn.attachments) }
                            // The role is not drawn (Р61); the marker keeps it for TalkBack.
                            Box {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (turn.unanswered) Text(stringResource(R.string.chat_unanswered), color = AppTheme.colors.muted, modifier = Modifier.testTag("chat_unanswered"))
                                    else if (turn.interrupted) Text(stringResource(R.string.chat_interrupted), color = AppTheme.colors.muted)
                                    ChatWorkSteps(remember(turn.receipts) { workSteps(turn.receipts) }, collapsed = true, identity = turn)
                                    val answer = remember(turn.answer, turn.receipts, turn.attachments) { referenceAnswer(turn.answer, turn.receipts, turn.attachments) }
                                    SelectionContainer { AssistantAnswerMarkdown(answer.text) }
                                    answer.references.forEach { reference ->
                                        val tunnel = reference.tunnel
                                        TextButton(onClick = {
                                            if (tunnel == null) onTerminalReference(reference.token) else onTunnelReference(tunnel)
                                        }) {
                                            Text(stringResource(if (tunnel == null) R.string.chat_open_terminal else R.string.chat_open_tunnel, reference.label))
                                        }
                                    }
                                    ChatSources(turn.sources)
                                    // Only under the latest reply; see requestedTools for when it shows.
                                    if (onTurnOn != null && index == state.turns.lastIndex) requestedTools(state, enabled, tools).forEach { id ->
                                        val title = stringResource(id.title())
                                        val message = stringResource(R.string.chat_request_turned_on_message, title)
                                        ChatToolRequest(id, turn.readWeb, failed = id.wire in toolsFailed, onTurnOn = { onTurnOn(id, message) }, onDecline = { conversation.declineTool(id) })
                                    }
                                }
                                RoleMarker(stringResource(R.string.chat_assistant_says))
                            }
                        }
                    }
                    state.pendingText?.let { text -> item {
                        Column(verticalArrangement = Arrangement.spacedBy(PART_GAP)) {
                            ChatEventLines(state.pendingEvents)
                            if (!state.pendingEventOnly) { ChatUserMessage(text); ChatAttachmentSummary(state.pendingAttachments) }
                            ChatWorkSteps(remember(state.receipts) { workSteps(state.receipts) }, collapsed = false)
                            val waiting = state.confirmation != null
                            val progress = (state.toolProgress as? ChatToolProgress.Tool)?.id?.workProgress()
                            ChatRunStatus(if (state.stopping) R.string.chat_stopping else if (waiting) R.string.confirm_waiting else progress ?: R.string.chat_waiting, spinning = !waiting)
                            ChatSources(state.currentSources)
                        }
                    } }
                    // The waits that run, and the line that says event replies stopped at the owner's limit.
                    if (state.waits.isNotEmpty() || state.eventCap != null) item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            state.eventCap?.let { ChatEventCap(it) }
                            ChatWaitLines(state.waits, onCancel = conversation::cancelWait)
                        }
                    }
                    if (state.pendingText == null && state.currentSources.isNotEmpty()) item {
                        ChatSources(state.currentSources)
                    }
                } } }
                // The question sits under the history, outside the list. It and Stop are measured first and the history takes what is left
                // (weight), shrinking to nothing only when the question needs the room. A fresh question gets a fresh card (key), so its scroll
                // state starts at the top.
                val question: @Composable () -> Unit = {
                    asks.forEach { ask -> key("ask${ask.id}") { OwnerAskCard(ask, onOpen = { onOpenAsk?.invoke(ask) }, onDismiss = { onDismissAsk?.invoke(ask) }) } }
                    state.confirmation?.let { pending ->
                        if (!state.stopping) key(pending.id) {
                            Box(Modifier.bringIntoViewRequester(cardInView)) {
                                ChatConfirmationCard(pending, onAnswer = { conversation.answer(pending.id, it) }, wide = compact)
                            }
                        }
                    }
                }
                if (compact) { history(Modifier.height(160.dp)); question() }
                else Box(Modifier.weight(1f).fillMaxWidth()) { Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) { history(Modifier.weight(1f)); question() } }
                if (state.confirmationNotSaved || state.problem != null) CappedNotices(noticeMax, "chat_notices_below") {
                    // Stays until the next Send, not only while the run is shown: the owner must learn that "Always" was not saved.
                    if (state.confirmationNotSaved) Text(stringResource(R.string.confirm_not_saved), color = AppTheme.colors.error, modifier = Modifier.testTag("chat_confirm_not_saved"))
                    state.problem?.let { problem -> Text(stringResource(when (problem) {
                        ChatProblem.SETUP -> R.string.chat_setup
                        ChatProblem.READ -> R.string.assistant_provider_read_failed
                        ChatProblem.KEY -> R.string.chat_key
                        ChatProblem.TIMEOUT -> R.string.chat_timeout
                        ChatProblem.CONTEXT_FULL -> R.string.chat_context_full
                        ChatProblem.INVALID_REPLY -> R.string.chat_invalid_reply
                        ChatProblem.PROVIDER -> R.string.chat_provider_failed
                        ChatProblem.TOO_LONG -> R.string.chat_too_long
                        ChatProblem.SUMMARY -> R.string.chat_summary_failed
                        ChatProblem.HISTORY_FULL -> R.string.chat_history_full
                    }), color = AppTheme.colors.error, modifier = Modifier.testTag("chat_error")) }
                }
                if (setup == null && state.problem in setOf(ChatProblem.SETUP, ChatProblem.READ, ChatProblem.KEY, ChatProblem.CONTEXT_FULL, ChatProblem.SUMMARY)) {
                    TextButton(onClick = onSetup) { Text(stringResource(R.string.assistant_provider_title)) }
                }
                var contextOpen by remember { mutableStateOf(false) }
                LaunchedEffect(attachments.isEmpty()) { if (attachments.isEmpty()) contextOpen = false }
                if (attachments.isEmpty()) Spacer(Modifier.fillMaxWidth().height(48.dp).testTag("chat_attachment_slot_empty"))
                else {
                    Row(Modifier.fillMaxWidth().height(48.dp).background(AppTheme.colors.card, RoundedCornerShape(12.dp)).testTag("chat_attachments"), verticalAlignment = Alignment.CenterVertically) {
                        val item = attachments.singleOrNull()
                        val title = if (item == null) pluralStringResource(R.plurals.chat_context_count, attachments.size, attachments.size) else attachmentLabel(item)
                        Text(title, modifier = Modifier.weight(1f).fillMaxHeight().clickable { contextOpen = true }.wrapContentHeight(Alignment.CenterVertically).padding(start = 12.dp).testTag("chat_attachment_details"),
                            color = AppTheme.colors.accent, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        if (item != null) IconButton(onClick = { onRemoveAttachment(item) }, modifier = Modifier.testTag("chat_attachment_remove_0")) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.chat_attachment_remove), tint = AppTheme.colors.accent)
                        }
                    }
                }
                if (contextOpen && attachments.isNotEmpty()) ru.adsrv.frpjump.ui.AppSheet(title = stringResource(R.string.chat_context_title), onDismiss = { contextOpen = false }) {
                    attachments.forEachIndexed { index, attachment ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Column(Modifier.weight(1f)) {
                                Text(attachmentLabel(attachment), style = MaterialTheme.typography.titleSmall)
                                if (attachment.quote.isNotEmpty()) SelectionContainer { Text(attachment.quote, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("chat_attachment_quote_$index")) }
                            }
                            IconButton(onClick = { onRemoveAttachment(attachment) }, modifier = Modifier.testTag("chat_attachment_sheet_remove_$index")) {
                                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.chat_attachment_remove))
                            }
                        }
                    }
                }
                ChatComposer(if (sentShown) TextFieldValue("") else field, onValueChange = { value ->
                    if (sentShown) return@ChatComposer
                    if (value.text != field.text) conversation.edit(value.text)
                    // The draft the conversation holds now: a refused edit (too long, a run) shows as it was.
                    val live = conversation.state.value.draft
                    field = if (value.text == live) value else TextFieldValue(live, TextRange(live.length))
                }, state = state, asking = asking, canSend = state.sendEnabled(setup == null), enabled = enabled, onSend = { following = true; conversation.send() }, onStop = conversation::stop,
                    // In the compact (short, scrolling-body) layout a tall field would reach beyond the visible part with the keyboard up and take
                    // Send, which sits in the middle of it, out of view: two lines there, the rest scrolls inside the field.
                    maxLines = if (compact) 2 else if (density.fontScale > 1.3f) 3 else 5)
            }
        }
    }
}

/**
 * Plain-text notices in a region that never takes more than [max]: the cap is snapped to whole body lines (at least one), so a line is
 * never cut in half, and while more is below, a short mark says so (the same string as the confirmation card's section).
 */
@Composable
private fun CappedNotices(max: Dp, tag: String, content: @Composable ColumnScope.() -> Unit) {
    // No cap (the compact body scrolls, and a scroller must not be nested in it): the notices just show in full.
    if (max == Dp.Infinity) { Column(Modifier.testTag(tag), content = content); return }
    val scroll = rememberScrollState()
    // One line of the text style the notices use, measured (a theme's line height can differ from the nominal one at large font).
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current
    val line = with(LocalDensity.current) { measurer.measure(androidx.compose.ui.text.AnnotatedString("A"), style).size.height.toDp() }
    val capped = if (max == Dp.Infinity) max else line * maxOf(1, (max / line).toInt())
    Column {
        Column(Modifier.heightIn(max = capped).verticalScroll(scroll).testTag(tag), content = content)
        if (scroll.canScrollForward) Text(stringResource(R.string.confirm_more),
            style = MaterialTheme.typography.labelMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
            color = AppTheme.colors.accent, modifier = Modifier.testTag("${tag}_more"))
    }
}

/** The user's own line: muted and a little smaller than the answer, after a faint "›"; no label, no plate (Р61). */
@Composable
private fun ChatUserMessage(text: String) {
    Box {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("›", style = USER_STYLE, color = AppTheme.colors.faint, modifier = Modifier.clearAndSetSemantics { })
            SelectionContainer { Text(text, style = USER_STYLE, color = AppTheme.colors.muted, modifier = Modifier.weight(1f, fill = false)) }
        }
        RoleMarker(stringResource(R.string.chat_you_says))
    }
}

private val USER_STYLE @Composable get() = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp)

/** Between turns, and between the parts of one turn (the user's line, the tool block, the answer). */
private val TURN_GAP = 28.dp
private val PART_GAP = 10.dp

/**
 * Who wrote a message, for TalkBack only: a one-dp heading that sits over the corner of the message and reads "You:" / "Assistant:"
 * before it. It takes no room in the layout and does not touch the text, so selection works as before.
 */
@Composable
private fun BoxScope.RoleMarker(who: String) {
    Box(Modifier.size(1.dp).align(Alignment.TopStart).semantics { contentDescription = who; heading() })
}

/**
 * "Turn on" and "No thanks" under the reply that asked for a tool that is off (Р56): the same disclosure warning as under that tool's
 * switch in Tools, and, when the attempt read the internet, a mark that foreign text may have suggested the request. The model's own
 * reason is never shown here. Stacked, so that the labels stay whole at large font.
 */
@Composable
private fun ChatToolRequest(id: AssistantToolId, readWeb: Boolean, failed: Boolean, onTurnOn: () -> Unit, onDecline: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("chat_tool_request_${id.wire}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(id.hint()), style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.muted, modifier = Modifier.testTag("chat_tool_request_warning_${id.wire}"))
        if (readWeb) Text(stringResource(R.string.chat_request_web), style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.muted,
            modifier = Modifier.testTag("chat_tool_request_web_${id.wire}"))
        if (failed) Text(stringResource(R.string.assistant_tool_save_failed), color = AppTheme.colors.error, modifier = Modifier.testTag("chat_tool_request_failed_${id.wire}"))
        Button(onClick = onTurnOn, modifier = Modifier.fillMaxWidth().testTag("chat_tool_request_on_${id.wire}")) {
            Text(stringResource(R.string.chat_request_turn_on, stringResource(id.title())))
        }
        val decline = stringResource(R.string.chat_request_decline_for, stringResource(id.title()))
        OutlinedButton(onClick = onDecline, modifier = Modifier.fillMaxWidth().testTag("chat_tool_request_no_${id.wire}").semantics { contentDescription = decline }) {
            Text(stringResource(R.string.chat_request_decline))
        }
    }
}

@Composable
private fun ChatSources(sources: List<ChatSource>) {
    if (sources.isNotEmpty()) Column(Modifier.testTag("chat_sources"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.chat_sources), style = MaterialTheme.typography.labelMedium, color = AppTheme.colors.muted)
        sources.forEach { source -> SelectionContainer { Text("${source.title}\n${source.url}") } }
    }
}

/** Scrolls so that the bottom of the last item is at the bottom of the list (scrollToItem alone aligns that item's top). */
private suspend fun LazyListState.scrollToBottom() {
    val last = layoutInfo.totalItemsCount - 1
    if (last < 0) return
    scrollToItem(last)
    val info = layoutInfo
    val item = info.visibleItemsInfo.lastOrNull { it.index == last } ?: return
    val hidden = item.offset + item.size - (info.viewportEndOffset - info.afterContentPadding)
    if (hidden > 0) scrollBy(hidden.toFloat())
}
