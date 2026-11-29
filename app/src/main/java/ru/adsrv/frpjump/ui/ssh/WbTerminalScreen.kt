package ru.adsrv.frpjump.ui.ssh

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.adsrv.frpjump.FrpJumpApp
import com.termux.terminal.RemoteClipboardClient
import com.termux.terminal.RemoteTerminal
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import kotlinx.coroutines.*
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.ssh.PastePlan
import ru.adsrv.frpjump.ssh.SshLogin
import ru.adsrv.frpjump.ssh.planPaste
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ui.AppAlertDialog
import ru.adsrv.frpjump.ui.CompactTopBar
import ru.adsrv.frpjump.ssh.clipKind
import ru.adsrv.frpjump.ssh.ClipKind
import ru.adsrv.frpjump.ui.LocalAppLocked
import ru.adsrv.frpjump.wbcloud.WbTerminalSession
import ru.adsrv.frpjump.wbcloud.WbTerminalTarget

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WbTerminalScreen(target: WbTerminalTarget, onBack: () -> Unit,
    opener: suspend (WbTerminalTarget, String, String) -> WbTerminalSession) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = remember(target) { CloudTerminalOwner(target, scope, opener) }
    val tabs = owner.tabs
    var selectedId by remember { mutableIntStateOf(-1) }
    var login by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<Int?>(null) }
    var loginUser by remember { mutableStateOf(SshLogin.DEFAULT_USER) }
    var leaving by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Triple<CloudTab, RemoteTerminal.InputTarget, PastePlan.Ask>?>(null) }
    val locked = LocalAppLocked.current
    val modifiers = remember { Modifiers() }
    val selected = tabs.firstOrNull { it.id == selectedId }
    val current by rememberUpdatedState(selected)
    val isLocked by rememberUpdatedState(locked)
    val input = remember {
        TerminalInput(context, TerminalView(context, null).apply { isFocusable = true; isFocusableInTouchMode = true })
    }
    val view = input.terminal
    fun select(tab: CloudTab?) {
        input.finishComposition()
        pending = null
        if (tab != null) {
            view.attachSession(tab.terminal.session)
            view.onScreenUpdated()
            runCatching { tab.connection?.resize(tab.terminal.columns, tab.terminal.rows) }
        }
        selectedId = tab?.id ?: -1
    }
    val app = context.applicationContext as FrpJumpApp
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val fontSp by app.ssh.fontSize.collectAsStateWithLifecycle()
    SideEffect { input.directInput = settings.terminalDirectInput; input.keyboardOnTap = settings.terminalKeyboardOnTap }
    fun paste(tab: CloudTab, text: String) {
        if (locked || tab.closed) return
        val destination = tab.terminal.captureInputTarget() ?: return
        when (val plan = planPaste(text, false)) {
            null -> Unit
            is PastePlan.Paste -> tab.terminal.paste(plan.text, destination, false)
            is PastePlan.Ask -> pending = Triple(tab, destination, plan)
        }
    }
    val pasteClipboard by rememberUpdatedState<(TerminalSession?) -> Unit> { session ->
        val tab = selected
        if (!locked && tab != null && !tab.closed && session === tab.terminal.session && view.currentSession === session) {
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            if (runCatching { clipKind(clipboard.primaryClipDescription) }.getOrNull() == ClipKind.TEXT) {
                val clip = runCatching { clipboard.primaryClip }.getOrNull()
                if (clip != null) paste(tab, (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).text?.toString() }.joinToString(""))
            }
        }
    }
    val client = remember {
        object : TerminalSessionClient, RemoteClipboardClient {
            override fun onTextChanged(changedSession: TerminalSession) { if (view.currentSession === changedSession) view.onScreenUpdated() }
            override fun onTitleChanged(changedSession: TerminalSession) = Unit
            override fun onSessionFinished(finishedSession: TerminalSession) = Unit
            override fun onRemoteCopy(session: TerminalSession, text: String?) = Unit
            override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
                if (!isLocked && !text.isNullOrEmpty()) context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(context.getString(R.string.terminal), text.take(100_000)))
            }
            override fun onPasteTextFromClipboard(session: TerminalSession?) { pasteClipboard(session) }
            override fun onBell(session: TerminalSession) = Unit
            override fun onColorsChanged(session: TerminalSession) { if (view.currentSession === session) view.onScreenUpdated() }
            override fun onTerminalCursorStateChange(state: Boolean) = Unit
            override fun getTerminalCursorStyle(): Int? = null
            override fun logError(tag: String?, message: String?) = Unit
            override fun logWarn(tag: String?, message: String?) = Unit
            override fun logInfo(tag: String?, message: String?) = Unit
            override fun logDebug(tag: String?, message: String?) = Unit
            override fun logVerbose(tag: String?, message: String?) = Unit
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) = Unit
            override fun logStackTrace(tag: String?, e: Exception?) = Unit
        }
    }
    DisposableEffect(owner) { onDispose { owner.close() } }
    DisposableEffect(view) {
        view.setTerminalViewClient(ViewClient(input, modifiers, onScaleStep = { step -> app.ssh.fontSize.value = (app.ssh.fontSize.value + step).coerceIn(MIN_FONT_SP, MAX_FONT_SP) }, onTyped = {},
            onResize = { current?.let { tab -> if (view.currentSession === tab.terminal.session) runCatching { tab.connection?.resize(tab.terminal.columns, tab.terminal.rows) } } },
            locked = { isLocked }, logMessages = false))

        onDispose { input.hideKeyboard() }
    }
    LaunchedEffect(fontSp) { view.setTextSize(spToPx(context, fontSp)) }
    LaunchedEffect(selected) { pending = null }
    LaunchedEffect(locked) { if (locked) { view.stopTextSelectionMode(); input.hideKeyboard(); input.clearFocus() } }
    fun leave() { if (tabs.isEmpty()) onBack() else leaving = true }
    BackHandler { leave() }
    val colors = AppTheme.colors
    Scaffold(containerColor = colors.termBar, topBar = { CompactTopBar(target.title, onBack = ::leave) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            if (tabs.isNotEmpty()) Row(Modifier.fillMaxWidth()) {
                Row(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState())) {
                    tabs.forEach { tab ->
                        TextButton(onClick = { select(tab) }) {
                            Text(
                                "${if (selectedId == tab.id) "● " else ""}${tab.user} · ${tab.id + 1}",
                                modifier = Modifier.widthIn(max = 160.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = {
                            val index = tabs.indexOf(tab)
                            if (selectedId == tab.id) input.finishComposition()
                            owner.close(tab)
                            if (selectedId == tab.id) select(tabs.getOrNull(index.coerceAtMost(tabs.lastIndex)))
                            if (tabs.isEmpty()) onBack()
                        }) { Icon(Icons.Filled.Close, stringResource(R.string.terminal_close_session), tint = colors.onTerm) }
                    }
                }
                IconButton(onClick = { login = true; error = null }) {
                    Icon(Icons.Filled.Add, stringResource(R.string.terminal_new_session), tint = colors.onTerm)
                }
            }
            if (selected != null) {
                if (selected.status != CloudStatus.OPEN) Text(stringResource(if (selected.status == CloudStatus.CONNECTING) R.string.wb_terminal_connecting else R.string.ssh_closed), color = AppTheme.colors.onTerm, modifier = Modifier.padding(horizontal = 12.dp))
                SettledSizeBox(Modifier.weight(1f).fillMaxWidth()) { AndroidView(factory = { input }, modifier = Modifier.fillMaxSize()) }
                ExtraKeys(modifiers = modifiers, textMode = false, onTextMode = {}, textEditor = {}, offerTextMode = false, showImageHint = false,
                    onKeyboard = { show -> if (!locked) { if (show) input.showKeyboard(true) else input.hideKeyboard() } },
                    onPaste = { pasteClipboard(selected.terminal.session) },
                    onKey = { if (!locked && view.currentSession === selected.terminal.session) sendExtraKey(view, it, modifiers) })
            } else Spacer(Modifier.weight(1f))
        }
    }
    if (leaving) AppAlertDialog(onDismissRequest = { leaving = false },
        title = { Text(stringResource(R.string.wb_terminal_leave_title)) },
        text = { Text(stringResource(R.string.wb_terminal_leave_text)) },
        confirmButton = { TextButton(onClick = { leaving = false; onBack() }) { Text(stringResource(R.string.close)) } },
        dismissButton = { TextButton(onClick = { leaving = false }) { Text(stringResource(R.string.cancel)) } })
    if (login) SshLoginDialog(target.title, SshLogin(user = loginUser), { false }, onDismiss = { login = false; if (tabs.isEmpty()) onBack() }, passwordOnly = true, ephemeral = true,
        problem = error?.let { stringResource(it) },
        confirmLabel = stringResource(R.string.wb_sign_in),
        onConnect = { user, _, password, _ ->
            login = false
            loginUser = user
            owner.open(user, password, client, settings.terminalHistoryRows, onCreated = ::select) { failed, signInFailed ->
                if (selectedId == failed.id && !login && !leaving) {
                    loginUser = failed.user
                    owner.close(failed)
                    select(tabs.lastOrNull())
                    error = if (signInFailed) R.string.wb_terminal_sign_in_failed else R.string.wb_terminal_failed
                    login = true
                }
            }
        })
    pending?.let { (tab, destination, ask) ->
        PasteSheet(ask, onDismiss = { pending = null }, onPaste = { text -> pending = null; if (!locked && !tab.closed && selected === tab) tab.terminal.paste(text, destination, false) })
    }
}
