package com.shlok.ezer.ui.terminal

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.tools.R
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun ExtraKeys(
    modifiers: TerminalModifiers,
    moreExpanded: Boolean,
    onKey: (TerminalKey) -> Unit,
    onChar: (Char) -> Unit,
    onCombo: (TerminalCombo) -> Unit,
    onTapCtrl: () -> Unit,
    onLongPressCtrl: () -> Unit,
    onTapAlt: () -> Unit,
    onLongPressAlt: () -> Unit,
    onToggleMore: () -> Unit,
) {
    val c = EzerTheme.colors
    Column(Modifier.fillMaxWidth().background(c.surface).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
        if (moreExpanded) {
            MorePanel(onKey = onKey, onChar = onChar, onCombo = onCombo)
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            BoxWithConstraints(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp).testTag("terminal-extra-keys"),
            ) {
                val compact = maxWidth < 360.dp || LocalDensity.current.fontScale > 1.15f
                val slot: RowScope.() -> Modifier = {
                    if (compact) Modifier.width(CompactKeyWidth) else Modifier.weight(1f)
                }
                val rowModifier = if (compact) Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(rowModifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Key("Esc", "terminal-key-esc", onClick = { onKey(TerminalKey.Esc) }, modifier = slot())
                        Key("Tab", "terminal-key-tab", onClick = { onKey(TerminalKey.Tab) }, modifier = slot())
                        ModifierKey("Ctrl", modifiers.ctrl, "terminal-key-ctrl", onTapCtrl, onLongPressCtrl, slot())
                        ModifierKey("Alt", modifiers.alt, "terminal-key-alt", onTapAlt, onLongPressAlt, slot())
                        Key("Home", "terminal-key-home", onClick = { onKey(TerminalKey.Home) }, modifier = slot())
                        RepeatableKey("↑", tr(R.string.terminal_key_up), "terminal-key-up", { onKey(TerminalKey.Up) }, slot())
                        Key("End", "terminal-key-end", onClick = { onKey(TerminalKey.End) }, modifier = slot())
                    }
                    val secondRowModifier = if (compact) Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()
                    Row(secondRowModifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Key("/", "terminal-key-slash", onClick = { onChar('/') }, modifier = slot())
                        Key("-", "terminal-key-dash", onClick = { onChar('-') }, modifier = slot())
                        Key(
                            "^C",
                            "terminal-key-ctrl-c",
                            onClick = { onCombo(TerminalCombo.CtrlC) },
                            modifier = slot(),
                            contentDescription = "Ctrl+C, ${tr(R.string.terminal_combo_interrupt)}",
                        )
                        Key(
                            tr(R.string.terminal_key_more),
                            "terminal-key-more",
                            onClick = onToggleMore,
                            modifier = slot(),
                            active = moreExpanded,
                        )
                        RepeatableKey("←", tr(R.string.terminal_key_left), "terminal-key-left", { onKey(TerminalKey.Left) }, slot())
                        RepeatableKey("↓", tr(R.string.terminal_key_down), "terminal-key-down", { onKey(TerminalKey.Down) }, slot())
                        RepeatableKey("→", tr(R.string.terminal_key_right), "terminal-key-right", { onKey(TerminalKey.Right) }, slot())
                    }
                }
            }
        }
    }
}

@Composable
private fun MorePanel(
    onKey: (TerminalKey) -> Unit,
    onChar: (Char) -> Unit,
    onCombo: (TerminalCombo) -> Unit,
) {
    val c = EzerTheme.colors
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 360.dp || LocalDensity.current.fontScale > 1.15f
        val symbolColumns = if (compact) 6 else 8
        val comboColumns = if (compact) 2 else 3
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 6.dp)
                .testTag("terminal-more-panel"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PanelSectionLabel(tr(R.string.terminal_group_symbols))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TerminalShellSymbols.chunked(symbolColumns).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEach { sym ->
                                Key(
                                    text = sym.text,
                                    tag = "terminal-sym-${sym.tag}",
                                    onClick = { onChar(sym.text[0]) },
                                    modifier = Modifier.weight(1f),
                                    height = PanelKeyHeight,
                                )
                            }
                        }
                    }
                }
            }

            PanelSectionLabel(tr(R.string.terminal_group_nav), Modifier.padding(top = 4.dp))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                val navSlot: RowScope.() -> Modifier = {
                    if (compact) Modifier.width(CompactKeyWidth) else Modifier.weight(1f)
                }
                val navModifier = if (compact) Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()
                Row(navModifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Key("PgUp", "terminal-key-pgup", onClick = { onKey(TerminalKey.PgUp) }, modifier = navSlot(), height = PanelKeyHeight)
                    Key("PgDn", "terminal-key-pgdn", onClick = { onKey(TerminalKey.PgDn) }, modifier = navSlot(), height = PanelKeyHeight)
                    Key("Ins", "terminal-key-ins", onClick = { onKey(TerminalKey.Ins) }, modifier = navSlot(), height = PanelKeyHeight)
                    RepeatableKey("Del", "Del", "terminal-key-del", { onKey(TerminalKey.Del) }, navSlot(), height = PanelKeyHeight)
                    val bksp = tr(R.string.terminal_key_backspace)
                    RepeatableKey(bksp, bksp, "terminal-key-backspace", { onKey(TerminalKey.Backspace) }, navSlot(), height = PanelKeyHeight)
                    Key(tr(R.string.terminal_key_enter), "terminal-key-enter", onClick = { onKey(TerminalKey.Enter) }, modifier = navSlot(), height = PanelKeyHeight)
                }
            }

            PanelSectionLabel(tr(R.string.terminal_group_combos), Modifier.padding(top = 4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TerminalCombo.entries.chunked(comboColumns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { combo ->
                            val label = tr(comboLabelRes(combo))
                            Box(
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = ComboKeyHeight)
                                    .clip(KeyShape)
                                    .background(c.fill, KeyShape)
                                    .clickable(role = Role.Button, onClickLabel = label, onClick = { onCombo(combo) })
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = "${combo.badge}, $label"
                                    }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("terminal-combo-${combo.tag}"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        combo.badge,
                                        style = EzerType.Hint.copy(fontWeight = FontWeight.Medium),
                                        color = c.ink,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    Text(
                                        label,
                                        style = EzerType.Micro,
                                        color = c.ink2,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(horizontal = 2.dp),
        style = EzerType.Micro,
        color = EzerTheme.colors.ink3,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Key(
    text: String,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = MainKeyHeight,
    active: Boolean? = null,
    contentDescription: String? = null,
) {
    val c = EzerTheme.colors
    val isActive = active == true
    Box(
        modifier
            .heightIn(min = height)
            .clip(KeyShape)
            .background(if (isActive) c.accentSoft else c.fill, KeyShape)
            .then(if (isActive) Modifier.border(1.dp, c.accent, KeyShape) else Modifier)
            .clickable(role = Role.Button, onClickLabel = contentDescription ?: text, onClick = onClick)
            .semantics(mergeDescendants = true) {
                if (contentDescription != null) this.contentDescription = contentDescription
                if (active != null) selected = active
            }
            .padding(horizontal = 2.dp, vertical = 2.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = if (isActive) EzerType.Caption.copy(fontWeight = FontWeight.Medium) else EzerType.Caption,
            color = if (isActive) c.accent else c.ink,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ModifierKey(
    label: String,
    state: ModifierState,
    tag: String,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = EzerTheme.colors
    val bg = when (state) {
        ModifierState.Off -> c.fill
        ModifierState.OneShot -> c.accentSoft
        ModifierState.Locked -> c.accent
    }
    val fg = when (state) {
        ModifierState.Off -> c.ink
        ModifierState.OneShot -> c.accent
        ModifierState.Locked -> c.onAccent
    }
    val stateDesc = when (state) {
        ModifierState.Off -> null
        ModifierState.OneShot -> tr(R.string.terminal_mod_armed)
        ModifierState.Locked -> tr(R.string.terminal_mod_locked)
    }
    val holdLabel = tr(if (state == ModifierState.Locked) R.string.terminal_mod_hold_unlock else R.string.terminal_mod_hold_lock)
    Box(
        modifier
            .heightIn(min = MainKeyHeight)
            .clip(KeyShape)
            .background(bg, KeyShape)
            .then(if (state == ModifierState.OneShot) Modifier.border(1.dp, c.accent, KeyShape) else Modifier)
            .combinedClickable(
                role = Role.Button,
                onClickLabel = tr(R.string.terminal_mod_tap),
                onLongClickLabel = holdLabel,
                onClick = onTap,
                onLongClick = onLongPress,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = label
                selected = state.active
                if (stateDesc != null) stateDescription = stateDesc
            }
            .padding(horizontal = 2.dp, vertical = 2.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = if (state == ModifierState.Off) EzerType.Caption else EzerType.Caption.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RepeatableKey(
    label: String,
    contentDescription: String,
    tag: String,
    onTrigger: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = MainKeyHeight,
) {
    val c = EzerTheme.colors
    val currentTrigger by rememberUpdatedState(onTrigger)
    var pressed by remember { mutableStateOf(false) }
    val repeatLabel = tr(R.string.terminal_key_repeat)
    Box(
        modifier
            .heightIn(min = height)
            .clip(KeyShape)
            .background(if (pressed) c.greySoft else c.fill, KeyShape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.contentDescription = contentDescription
                onClick(label = contentDescription) {
                    currentTrigger()
                    true
                }
                onLongClick(label = repeatLabel) {
                    currentTrigger()
                    true
                }
            }
            .pointerInput(Unit) {
                coroutineScope {
                    this@pointerInput.awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        pressed = true
                        var repeated = false
                        var inside = true
                        val repeatJob = launch {
                            delay(REPEAT_INITIAL_DELAY_MS)
                            while (inside) {
                                repeated = true
                                currentTrigger()
                                delay(REPEAT_INTERVAL_MS)
                            }
                        }
                        try {
                            val id = down.id
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == id } ?: break
                                if (!change.pressed) {
                                    if (inside && !repeated) {
                                        change.consume()
                                        currentTrigger()
                                    }
                                    break
                                }
                                val x = change.position.x
                                val y = change.position.y
                                if (x < 0f || y < 0f || x >= size.width || y >= size.height) {
                                    inside = false
                                    pressed = false
                                    repeatJob.cancel()
                                    break
                                }
                            }
                        } finally {
                            repeatJob.cancel()
                            pressed = false
                        }
                    }
                }
            }
            .padding(horizontal = 2.dp, vertical = 2.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = EzerType.Caption,
            color = c.ink,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun comboLabelRes(combo: TerminalCombo): Int = when (combo) {
    TerminalCombo.CtrlC -> R.string.terminal_combo_interrupt
    TerminalCombo.CtrlD -> R.string.terminal_combo_eof
    TerminalCombo.CtrlZ -> R.string.terminal_combo_suspend
    TerminalCombo.CtrlL -> R.string.terminal_combo_clear
    TerminalCombo.CtrlR -> R.string.terminal_combo_search
    TerminalCombo.CtrlU -> R.string.terminal_combo_kill_line
    TerminalCombo.CtrlW -> R.string.terminal_combo_kill_word
    TerminalCombo.CtrlA -> R.string.terminal_combo_line_start
    TerminalCombo.CtrlE -> R.string.terminal_combo_line_end
}

private val KeyShape = RoundedCornerShape(EzerRadius.BubbleTail)
private val MainKeyHeight = 36.dp
private val CompactKeyWidth = 52.dp
private val PanelKeyHeight = 32.dp
private val ComboKeyHeight = 34.dp
private const val REPEAT_INITIAL_DELAY_MS = 400L
private const val REPEAT_INTERVAL_MS = 55L
