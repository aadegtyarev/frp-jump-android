package ru.adsrv.frpjump.ui.ssh

import ru.adsrv.frpjump.ui.AppPopup
import android.view.KeyEvent
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.Edit
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.disabled
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.sp
import com.termux.terminal.KeyHandler
import com.termux.view.TerminalView
import kotlinx.coroutines.launch
import ru.adsrv.frpjump.R
import ru.adsrv.frpjump.ui.AppTheme
import ru.adsrv.frpjump.ssh.ClipKind
import ru.adsrv.frpjump.ui.PasteGlyph
import ru.adsrv.frpjump.ui.ImageGlyph

/** Sticky Ctrl / Alt / Shift from the extra rows: apply to the next key, then release. */
@Stable
class Modifiers {
    var ctrl by mutableStateOf(false)
    var alt by mutableStateOf(false)
    var shift by mutableStateOf(false)

    fun takeCtrl() = ctrl.also { ctrl = false }

    fun takeAlt() = alt.also { alt = false }

    fun takeShift() = shift.also { shift = false }

    /** Releases all three, as a ready combo, a paste or a snippet does. */
    fun clear() {
        ctrl = false
        alt = false
        shift = false
    }
}

/**
 * A key of the row or the extra rows: an Android key code, a control byte sent as
 * is ([control]), or else its label typed as a character. [description] is
 * what TalkBack reads instead of a glyph; [repeats] keys fire again while held
 * (see [repeatWhileHeld]).
 */
enum class ExtraKey(
    val label: String,
    val keyCode: Int?,
    @StringRes val description: Int? = null,
    val repeats: Boolean = false,
    val control: Int? = null,
) {
    F1("F1", KeyEvent.KEYCODE_F1),
    F2("F2", KeyEvent.KEYCODE_F2),
    F3("F3", KeyEvent.KEYCODE_F3),
    F4("F4", KeyEvent.KEYCODE_F4),
    F5("F5", KeyEvent.KEYCODE_F5),
    F6("F6", KeyEvent.KEYCODE_F6),
    F7("F7", KeyEvent.KEYCODE_F7),
    F8("F8", KeyEvent.KEYCODE_F8),
    F9("F9", KeyEvent.KEYCODE_F9),
    F10("F10", KeyEvent.KEYCODE_F10),
    F11("F11", KeyEvent.KEYCODE_F11),
    F12("F12", KeyEvent.KEYCODE_F12),
    NUM_0("0", null),
    NUM_1("1", null),
    NUM_2("2", null),
    NUM_3("3", null),
    NUM_4("4", null),
    NUM_5("5", null),
    NUM_6("6", null),
    NUM_7("7", null),
    NUM_8("8", null),
    NUM_9("9", null),
    DOT(".", null),
    ESC("Esc", KeyEvent.KEYCODE_ESCAPE),
    TAB("Tab", KeyEvent.KEYCODE_TAB),
    UP("↑", KeyEvent.KEYCODE_DPAD_UP, R.string.terminal_key_up, repeats = true),
    DOWN("↓", KeyEvent.KEYCODE_DPAD_DOWN, R.string.terminal_key_down, repeats = true),
    LEFT("←", KeyEvent.KEYCODE_DPAD_LEFT, R.string.terminal_key_left, repeats = true),
    RIGHT("→", KeyEvent.KEYCODE_DPAD_RIGHT, R.string.terminal_key_right, repeats = true),
    // The emulator sends DEL (0x7f) for KEYCODE_DEL (Ctrl: BS 0x08, Alt: ESC prefix)
    // and CR for KEYCODE_ENTER (Alt: ESC CR), as a hardware keyboard would.
    DEL("Del", KeyEvent.KEYCODE_FORWARD_DEL, R.string.terminal_key_delete),
    BACKSPACE("⌫", KeyEvent.KEYCODE_DEL, R.string.terminal_key_backspace, repeats = true),
    ENTER("⏎", KeyEvent.KEYCODE_ENTER, R.string.terminal_key_enter),
    CTRL_C("^C", null, R.string.terminal_key_ctrl_c, control = 0x03),
    CTRL_D("^D", null, R.string.terminal_key_ctrl_d, control = 0x04),
    CTRL_Z("^Z", null, R.string.terminal_key_ctrl_z, control = 0x1a),
    CTRL_R("^R", null, R.string.terminal_key_ctrl_r, control = 0x12),
    CTRL_V("^V", null, R.string.terminal_key_ctrl_v, control = 0x16),
    HOME("Home", KeyEvent.KEYCODE_MOVE_HOME),
    END("End", KeyEvent.KEYCODE_MOVE_END),
    PAGE_UP("PgUp", KeyEvent.KEYCODE_PAGE_UP),
    PAGE_DOWN("PgDn", KeyEvent.KEYCODE_PAGE_DOWN),
    PIPE("|", null),
    TILDE("~", null),
    SLASH("/", null),
    DASH("-", null),
}

/** The row under the terminal after ^C and Paste: the keys used all the time, then ⌨. */
private val ROW_KEYS = listOf(
    ExtraKey.LEFT, ExtraKey.UP, ExtraKey.DOWN, ExtraKey.RIGHT,
    ExtraKey.BACKSPACE, ExtraKey.ENTER,
)

/** A place in the extra rows: a key to send or a local switch. */
private sealed interface Slot {
    data class Send(val key: ExtraKey) : Slot
    data object Ctrl : Slot
    data object Alt : Slot
    data object Shift : Slot
    data object Fn : Slot
    data object Numbers : Slot
}

private fun slots(vararg keys: ExtraKey): List<Slot> = keys.map(Slot::Send)

private val COMBO_SLOTS: List<Slot> = listOf(Slot.Send(ExtraKey.ESC), Slot.Ctrl, Slot.Alt, Slot.Shift) +
    slots(ExtraKey.CTRL_D, ExtraKey.CTRL_R, ExtraKey.PAGE_UP, ExtraKey.PAGE_DOWN)
private val NAV_SLOTS: List<Slot> = slots(ExtraKey.HOME, ExtraKey.END, ExtraKey.PIPE, ExtraKey.TILDE,
    ExtraKey.SLASH, ExtraKey.DASH, ExtraKey.TAB) + Slot.Fn
private val FN_COMBO_SLOTS: List<Slot> = listOf(Slot.Send(ExtraKey.ESC), Slot.Ctrl, Slot.Alt, Slot.Shift) +
    slots(ExtraKey.CTRL_D, ExtraKey.CTRL_Z, ExtraKey.CTRL_R, ExtraKey.CTRL_V)
private val FUNCTION_MIDDLE = slots(ExtraKey.F1, ExtraKey.F2, ExtraKey.F3, ExtraKey.F4,
    ExtraKey.F5, ExtraKey.F6, ExtraKey.F7, ExtraKey.F8)
private val FUNCTION_BOTTOM = slots(ExtraKey.F9, ExtraKey.F10, ExtraKey.F11, ExtraKey.F12,
    ExtraKey.TAB, ExtraKey.DEL) + listOf(Slot.Numbers, Slot.Fn)
private val NUMBER_MIDDLE = slots(ExtraKey.NUM_1, ExtraKey.NUM_2, ExtraKey.NUM_3, ExtraKey.NUM_4,
    ExtraKey.NUM_5, ExtraKey.NUM_6, ExtraKey.NUM_7, ExtraKey.NUM_8)
private val NUMBER_BOTTOM = slots(ExtraKey.NUM_9, ExtraKey.NUM_0, ExtraKey.DASH, ExtraKey.DOT,
    ExtraKey.SLASH, ExtraKey.TAB) + listOf(Slot.Numbers, Slot.Fn)

internal fun comboSlotNames(): List<String> = COMBO_SLOTS.map {
    when (it) {
        is Slot.Send -> it.key.name
        Slot.Ctrl -> "Ctrl"
        Slot.Alt -> "Alt"
        Slot.Shift -> "Shift"
        Slot.Fn -> "Fn"
        Slot.Numbers -> "123"
    }
}

/** The narrowest an extra key gets before its group wraps onto another line. */
private val EXTRA_KEY_MIN = 36.dp
private val ROW_GAP = 3.dp

/** The side padding of the key panel; the keys and the disclosure target are measured inside it. */
internal val PANEL_SIDE_PADDING = 8.dp

/** The shared tracks of the main row and where the disclosure target sits, for a panel [innerWidth] wide (inside its side padding). */
internal class DisclosureGeometry(val cell: Dp, val targetWidth: Dp, val idealOffset: Dp, val targetOffset: Dp)

internal fun disclosureGeometry(innerWidth: Dp): DisclosureGeometry {
    // Nine main cells define the shared tracks.
    val cell = (innerWidth - ROW_GAP * 8) / 9
    // At narrow widths use all the available space up to the window edge, rather than allowing part of the target to protrude off-screen.
    val targetWidth = minOf(48.dp, cell + ROW_GAP + 8.dp)
    val idealOffset = (targetWidth - cell) / 2
    // Keep the complete disclosure target outside the preceding key.
    val targetOffset = maxOf(idealOffset, targetWidth - cell - ROW_GAP)
    return DisclosureGeometry(cell, targetWidth, idealOffset, targetOffset)
}

/**
 * How far from the panel's end its disclosure target reaches: the popup is aligned to the end of the padded panel and
 * shifted by the target's offset (negative on wide cells, where the target is centred over the last cell), so the target's
 * left edge is this far from the end of a full-width row above it. Anything placed there (the image bar's Cancel) keeps
 * its own end padding at least this large, in every orientation and font scale.
 */
internal fun disclosureEndReserve(innerWidth: Dp): Dp {
    val g = disclosureGeometry(innerWidth)
    return PANEL_SIDE_PADDING - g.targetOffset + g.targetWidth
}

/** The main row's keys; the extra rows' are lower, so all of it stays small above the keyboard. */
private val KEY_HEIGHT = 44.dp
/** Paste's mark: the glyph (18 dp, bottom-start) and the long-press hint (top-end) side by side, not overlapping. */
/** Material's disabled emphasis: the unavailable hint is clearly weaker than the available one, yet still visible. */
private const val HINT_DISABLED_ALPHA = 0.38f
private val PASTE_HINT_SIZE = 12.dp
private val PASTE_MARK_SIZE = 30.dp
private val EXTRA_KEY_HEIGHT = 36.dp

/**
 * [count] keys in lines of at most [perLine], as even as possible: 7 by 6
 * gives 4 + 3 rather than 6 + 1. The sizes of the lines, in order.
 */
fun balancedLines(count: Int, perLine: Int): List<Int> {
    if (count <= 0) return emptyList()
    val per = perLine.coerceAtLeast(1)
    val lines = (count + per - 1) / per
    val base = count / lines
    val longer = count % lines
    return List(lines) { if (it < longer) base + 1 else base }
}

/**
 * Keep the familiar main row. Additional keys open only by the independent ⋯
 * disclosure. Short ⌨ toggles the IME; long ⌨ opens the local text editor.
 * Text mode contains the editor only, without any terminal key rows.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun ExtraKeys(
    modifiers: Modifiers,
    onKeyboard: (show: Boolean) -> Unit,
    onPaste: () -> Unit,
    onKey: (ExtraKey) -> Unit,
    textMode: Boolean,
    onTextMode: (Boolean) -> Unit,
    textEditor: @Composable () -> Unit,
    /** The tab is open and not sending an image: Paste may offer the clipboard's picture. */
    canOfferImage: Boolean = false,
    /** Long press on Paste: the same photo picker as the menu's Insert image; reachable only while [canOfferImage]. */
    onInsertImage: () -> Unit = {},
    offerTextMode: Boolean = true,
    showImageHint: Boolean = true,
) {
    val colors = AppTheme.colors
    val keyboard = WindowInsets.isImeVisible
    var expanded by remember { mutableStateOf(false) }
    var fn by remember { mutableStateOf(false) }
    var numbers by remember { mutableStateOf(false) }
    LaunchedEffect(textMode) { if (textMode) expanded = false }
    if (textMode) {
        Box(Modifier.fillMaxWidth().background(colors.termBar).padding(horizontal = 8.dp, vertical = 4.dp)) { textEditor() }
        return
    }
    val disclosureLabel = stringResource(if (expanded) R.string.terminal_extra_keys_hide else R.string.terminal_extra_keys_show)
    val textLabel = stringResource(R.string.terminal_text_input)
    BoxWithConstraints(
        Modifier.fillMaxWidth().background(colors.termBar).padding(horizontal = PANEL_SIDE_PADDING, vertical = 4.dp),
    ) {
        // Nine main cells define the shared tracks. Extra rows use full cells,
        // half-cells on wide screens, or whole-cell multiples when wrapping.
        val geometry = disclosureGeometry(maxWidth)
        val cell = geometry.cell
        val targetWidth = geometry.targetWidth
        val idealOffset = geometry.idealOffset
        val targetOffset = geometry.targetOffset
        val disclosureOffset = with(LocalDensity.current) { IntOffset(targetOffset.roundToPx(), -48.dp.roundToPx()) }
        Column {
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(expandFrom = Alignment.Bottom) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut(),
            ) {
                // Reserve the last visual cell for the independent disclosure.
                ExtraRows(modifiers, onKey, fn, { fn = it }, numbers, { numbers = it }, Modifier.padding(end = cell + ROW_GAP, bottom = ROW_GAP).testTag("terminal_extra_rows"))
            }
            Box(Modifier.fillMaxWidth()) {
                Row(Modifier.testTag("terminal_main_keys"), horizontalArrangement = Arrangement.spacedBy(ROW_GAP)) {
                    Key(ExtraKey.CTRL_C, modifiers, onKey)
                    PasteKey(onPaste, canOfferImage, onInsertImage, showImageHint)
                    ROW_KEYS.forEach { key -> Key(key, modifiers, onKey) }
                    val label = stringResource(R.string.terminal_keyboard)
                    KeyBox(
                        Modifier.testTag("terminal_keyboard").semantics { contentDescription = label }
                            .combinedClickable(
                                role = Role.Button,
                                onClick = { onKeyboard(!keyboard) },
                                onLongClickLabel = textLabel.takeIf { offerTextMode },
                                onLongClick = if (offerTextMode) ({ expanded = false; onTextMode(true) }) else null,
                            ),
                        if (keyboard) colors.accent else colors.termKey,
                    ) {
                        val tint = if (keyboard) colors.onAccent else colors.onTerm
                        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
                            Canvas(Modifier.size(20.dp).align(Alignment.BottomStart)) {
                                val u = size.width / 24f
                                drawRoundRect(tint, Offset(u, 4*u), Size(22*u, 16*u), CornerRadius(2*u), style = Stroke(1.5f*u))
                                for (row in 0..1) for (column in 0..4) {
                                    drawRect(tint, Offset((4+3.5f*column)*u, (8+3.5f*row)*u), Size(1.6f*u, 1.6f*u))
                                }
                                drawLine(tint, Offset(8*u, 16*u), Offset(16*u, 16*u), 1.5f*u)
                            }
                            if (offerTextMode) Icon(Icons.Filled.Edit, contentDescription = null,
                                modifier = Modifier.size(10.dp).align(Alignment.TopEnd), tint = tint)
                        }
                    }
                }
                // The independent popup target ends above the main row. Its
                // symbol, not the larger touch rectangle, follows the grid.
                AppPopup(
                    alignment = Alignment.TopEnd,
                    offset = disclosureOffset,
                    properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false, clippingEnabled = false),
                ) {
                    IconButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.size(width = targetWidth, height = 48.dp).testTag("terminal_more_keys").semantics { contentDescription = disclosureLabel },
                    ) {
                        Box(
                            Modifier.offset(x = idealOffset - targetOffset, y = 24.dp - EXTRA_KEY_HEIGHT / 2 - ROW_GAP)
                                .size(width = 32.dp, height = 24.dp).testTag("terminal_more_keys_symbol")
                                .clip(RoundedCornerShape(8.dp)).background(if (expanded) colors.accent else colors.termKey),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.MoreVert, contentDescription = null, tint = if (expanded) colors.onAccent else colors.onTerm, modifier = Modifier.size(20.dp).rotate(90f)) }
                    }
                }
            }
        }
    }
}

/**
 * The rows shown with the keyboard: on one line when all fit (landscape), else
 * each group on its own, wrapped into even lines when narrow.
 */
@Composable
private fun ExtraRows(modifiers: Modifiers, onKey: (ExtraKey) -> Unit, fn: Boolean, onFn: (Boolean) -> Unit,
    numbers: Boolean, onNumbers: (Boolean) -> Unit, modifier: Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val minWidth = EXTRA_KEY_MIN * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val fit = ((maxWidth + ROW_GAP) / (minWidth + ROW_GAP)).toInt()
        val perLine = listOf(8, 4, 2, 1).first { it <= fit.coerceAtLeast(1) }
        val groups = if (!fn) listOf(COMBO_SLOTS, NAV_SLOTS) else listOf(FN_COMBO_SLOTS,
            if (numbers) NUMBER_MIDDLE else FUNCTION_MIDDLE, if (numbers) NUMBER_BOTTOM else FUNCTION_BOTTOM)
        Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            groups.forEach { group ->
                var from = 0
                balancedLines(group.size, perLine).forEach { size ->
                    Row(horizontalArrangement = Arrangement.spacedBy(ROW_GAP)) {
                        group.subList(from, from + size).forEach { slot ->
                            when (slot) {
                                is Slot.Send -> Key(slot.key, modifiers, onKey, small = true)
                                Slot.Ctrl -> Toggle("Ctrl", modifiers.ctrl, small = true) { modifiers.ctrl = it }
                                Slot.Alt -> Toggle("Alt", modifiers.alt, small = true) { modifiers.alt = it }
                                Slot.Shift -> Toggle("Shift", modifiers.shift, small = true) { modifiers.shift = it }
                                Slot.Fn -> Toggle("Fn", fn, Modifier.testTag("terminal_fn"), small = true) { onFn(it); if (!it) onNumbers(false) }
                                Slot.Numbers -> Toggle("123", numbers, Modifier.testTag("terminal_numbers"), small = true, onChange = onNumbers)
                            }
                        }
                    }
                    from += size
                }
            }
        }
    }
}

/**
 * Pastes the clipboard's text, or (a picture and no text, [canOfferImage]) offers to send the picture; dimmed, saying why,
 * while there is neither. A long press opens the photo picker ([onInsertImage]) while [canOfferImage], also with an empty
 * clipboard: then the tap does nothing and the key says so by its state description.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.PasteKey(onPaste: () -> Unit, canOfferImage: Boolean, onInsertImage: () -> Unit, showImageHint: Boolean) {
    val colors = AppTheme.colors
    val kind = clipboardKind()
    val canPaste = kind == ClipKind.TEXT || (kind == ClipKind.IMAGE && canOfferImage)
    val label = stringResource(R.string.terminal_paste)
    val empty = stringResource(R.string.terminal_clipboard_empty)
    val image = stringResource(R.string.terminal_image_clipboard_has_image)
    val insertImage = stringResource(R.string.terminal_image_insert)
    val emptyOffer = stringResource(R.string.terminal_image_clipboard_empty_offer)
    // On offer, combinedClickable (its long press, label and haptics; `enabled` would switch the long press off with the tap).
    // Otherwise a plain tap detector: no long-click action, label or haptics, and a long hold is not a tap, so it never pastes.
    val action = if (canOfferImage) {
        Modifier.combinedClickable(
            role = Role.Button,
            onClick = { if (canPaste) onPaste() },
            onLongClickLabel = insertImage,
            onLongClick = onInsertImage,
        )
    } else {
        Modifier.pointerInput(canPaste) { detectTapGestures(onLongPress = { }, onTap = { if (canPaste) onPaste() }) }
    }
    KeyBox(
        Modifier
            .semantics {
                contentDescription = label
                if (!canPaste) stateDescription = if (canOfferImage) emptyOffer else empty
                else if (kind == ClipKind.IMAGE) stateDescription = image
                if (!canOfferImage) {
                    role = Role.Button
                    if (canPaste) onClick { onPaste(); true } else disabled()
                }
            }
            .then(action),
        colors.termKey,
    ) {
        // The small picture in the top-end corner hints at the long press (decorative, like the pencil on the keyboard key):
        // always shown, at Material's disabled emphasis (38% alpha) while the long press is not on offer. The paste glyph stays the main mark.
        Box(Modifier.size(PASTE_MARK_SIZE), contentAlignment = Alignment.Center) {
            Icon(PasteGlyph, contentDescription = null, tint = if (canPaste) colors.onTerm else colors.termMuted,
                modifier = Modifier.size(18.dp).align(Alignment.BottomStart).testTag("terminal_paste_glyph"))
            if (showImageHint) Icon(ImageGlyph, contentDescription = null, tint = if (canOfferImage) colors.onTerm else colors.onTerm.copy(alpha = HINT_DISABLED_ALPHA),
                modifier = Modifier.size(PASTE_HINT_SIZE).align(Alignment.TopEnd).testTag("terminal_paste_hint"))
        }
    }
}

/** [key] as a button: a tap, or for [ExtraKey.repeats] keys a hold that repeats. */
@Composable
private fun RowScope.Key(key: ExtraKey, modifiers: Modifiers, onKey: (ExtraKey) -> Unit, small: Boolean = false) {
    val description = key.description?.let { stringResource(it) }
    val tagged = Modifier.testTag("terminal_key_${key.name}")
    val described = if (description != null) tagged.semantics { contentDescription = description } else tagged
    if (key.repeats) {
        RepeatKey(key.label, described, small) {
            // Ctrl / Alt / Shift held when the key went down apply to every repeat of it.
            val ctrl = modifiers.ctrl
            val alt = modifiers.alt
            val shift = modifiers.shift
            return@RepeatKey {
                modifiers.ctrl = ctrl
                modifiers.alt = alt
                modifiers.shift = shift
                onKey(key)
            }
        }
    } else {
        val colors = AppTheme.colors
        KeyBox(described.clickable(role = Role.Button) { onKey(key) }, colors.termKey, small) {
            KeyLabel(key.label, small)
        }
    }
}

/**
 * A key that fires while held: at once, then after a pause about 15 times a
 * second, until the finger lifts, the touch is cancelled or slides off the
 * key. Lit while held. [press] runs at touch-down and returns what each fire
 * does. TalkBack activates it once, like a tap.
 */
@Composable
private fun RowScope.RepeatKey(label: String, modifier: Modifier, small: Boolean, press: () -> () -> Unit) {
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()
    var held by remember { mutableStateOf(false) }
    val currentPress by rememberUpdatedState(press)
    val action = modifier
        .semantics(mergeDescendants = true) {
            role = Role.Button
            onClick { currentPress()(); true }
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                held = true
                val repeat = scope.launch { repeatWhileHeld(currentPress()) }
                try {
                    // Null when the touch is cancelled or slides off the key.
                    waitForUpOrCancellation()
                } finally {
                    repeat.cancel()
                    held = false
                }
            }
        }
    KeyBox(action, if (held) colors.termLine else colors.termKey, small) {
        KeyLabel(label, small)
    }
}

@Composable
private fun KeyLabel(label: String, small: Boolean) {
    Text(label, fontSize = if (small) 12.sp else 13.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.colors.onTerm, maxLines = 1)
}

/** A held key: lit in the accent while on. */
@Composable
private fun RowScope.Toggle(label: String, on: Boolean, modifier: Modifier = Modifier, small: Boolean = false, onChange: (Boolean) -> Unit) {
    val colors = AppTheme.colors
    KeyBox(modifier.toggleable(value = on, role = Role.Switch, onValueChange = onChange), if (on) colors.accent else colors.termKey, small) {
        Text(label, fontSize = if (small) 12.sp else 13.sp, fontWeight = FontWeight.SemiBold, color = if (on) colors.onAccent else colors.onTerm, maxLines = 1)
    }
}

@Composable
private fun RowScope.KeyBox(action: Modifier, background: Color, small: Boolean = false, content: @Composable () -> Unit) {
    Box(
        Modifier
            .weight(1f)
            .height(if (small) EXTRA_KEY_HEIGHT else KEY_HEIGHT)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .then(action),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** What an extra key does to the terminal, worked out before it is sent. */
sealed interface KeyPress {
    /** A control byte (^C ...) written as is. */
    data class Control(val byte: Int) : KeyPress

    /** A key code with its Ctrl / Alt / Shift ([KeyHandler] KEYMOD_*), turned into bytes by the emulator. */
    data class Code(val keyCode: Int, val keyMod: Int) : KeyPress

    /** A character typed as is (Shift is released unused); the view applies a held Ctrl / Alt itself. */
    data class Typed(val codePoint: Int) : KeyPress
}

/**
 * The press for [key], taking up the held Ctrl / Alt / Shift where it applies them
 * (key codes) or drops them (ready combos, like a snippet). A character key
 * leaves Ctrl / Alt for the view, which reads them as it types, and releases Shift.
 */
fun pressFor(key: ExtraKey, modifiers: Modifiers): KeyPress {
    val control = key.control
    val keyCode = key.keyCode
    return when {
        control != null -> {
            modifiers.clear()
            KeyPress.Control(control)
        }
        keyCode != null -> {
            var mod = 0
            if (modifiers.takeCtrl()) mod = mod or KeyHandler.KEYMOD_CTRL
            if (modifiers.takeAlt()) mod = mod or KeyHandler.KEYMOD_ALT
            // Termux turns Shift + PgUp / PgDn into a local scroll, or, on the alternate screen,
            // into a screenful of arrow keys (or wheel events with mouse tracking): Shift is used up, not sent.
            val shift = modifiers.takeShift()
            if (shift && keyCode != KeyEvent.KEYCODE_PAGE_UP && keyCode != KeyEvent.KEYCODE_PAGE_DOWN) {
                mod = mod or KeyHandler.KEYMOD_SHIFT
            }
            KeyPress.Code(keyCode, mod)
        }
        else -> {
            // A symbol is typed as is; Shift would change nothing, so it is released here.
            // (Soft-keyboard text meets Shift in Termux itself: readShiftKey, then toUpperCase.)
            modifiers.takeShift()
            KeyPress.Typed(key.label.codePointAt(0))
        }
    }
}

/** Sends [key] to the terminal, with Ctrl / Alt / Shift if held (and releases them); see [pressFor]. */
fun sendExtraKey(view: TerminalView, key: ExtraKey, modifiers: Modifiers) {
    val session = view.currentSession ?: return
    when (val press = pressFor(key, modifiers)) {
        is KeyPress.Control -> session.writeCodePoint(false, press.byte)
        is KeyPress.Code -> view.handleKeyCode(press.keyCode, press.keyMod)
        // inputCodePoint reads (and releases) the sticky Ctrl / Alt itself.
        is KeyPress.Typed -> view.inputCodePoint(press.codePoint, false, false)
    }
}
