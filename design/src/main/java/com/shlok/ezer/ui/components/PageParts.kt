package com.shlok.ezer.ui.components

import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

@Composable
fun SubPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    right: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    PageBackground {
        Column(Modifier.fillMaxSize()) {
            val scroll = rememberScrollState()
            val collapse = rememberTitleCollapse(scroll)
            TopBar(title, EzerIcons.Back, onBack, S.design.back, right = right, collapse = collapse)
            PageColumn(modifier.weight(1f).verticalScroll(scroll).navigationBarsPadding()) {
                PageTitle(title, collapse)
                content()
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RowActions(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

/** [modifier] is for the text itself. The room around the field is [space]. */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSubmit: (() -> Unit)? = null,
    onClear: (() -> Unit)? = null,
    clearTag: String? = null,
    space: PaddingValues = PaddingValues(0.dp),
) {
    val c = EzerTheme.colors
    Row(
        Modifier.padding(space).fillMaxWidth().heightIn(min = 48.dp).keepsKeyboard().fieldBox().padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(EzerIcons.Search, null, Modifier.size(18.dp), tint = c.ink3)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(placeholder, style = EzerType.Body, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value, onValueChange, modifier.fillMaxWidth().nameWhenEmpty(value, placeholder), singleLine = true,
                textStyle = EzerType.Body.copy(color = c.ink, textDirection = androidx.compose.ui.text.style.TextDirection.Content), cursorBrush = SolidColor(c.accent),
                keyboardOptions = if (onSubmit != null) KeyboardOptions(imeAction = ImeAction.Go) else KeyboardOptions.Default,
                keyboardActions = KeyboardActions(onGo = { onSubmit?.invoke() }),
            )
        }
        if (onClear != null && value.isNotEmpty()) {
            // IconButton keeps the 48dp touch target even though the field itself is only 40dp tall.
            IconButton(onClick = onClear, modifier = if (clearTag != null) Modifier.testTag(clearTag) else Modifier) {
                Icon(EzerIcons.Close, S.design.clear, Modifier.size(18.dp), tint = c.ink3)
            }
        }
    }
}

@Composable
fun EmptyNote(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val c = EzerTheme.colors
    Column(modifier.noteBox(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (icon != null) NoteIcon(icon, TileTone.Neutral)
        Text(tapPaths(text), style = EzerType.Body, color = c.ink3, textAlign = TextAlign.Center)
    }
}

@Composable
private fun NoteIcon(icon: ImageVector, tone: TileTone) {
    val c = EzerTheme.colors
    val (back, front) = if (tone == TileTone.Neutral) c.fill to c.ink3 else tone.colors(c)
    Box(Modifier.size(56.dp).background(back, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(24.dp), tint = front)
    }
}

/** A read that is done before this many milliseconds shows no loader at all. */
const val LOADER_DELAY_MS = 150L

@Composable
fun LoadingNote(text: String = S.design.loading, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(LOADER_DELAY_MS); late = true }
    // The place is kept from the start, so nothing jumps when the loader appears.
    Column(
        modifier.noteBox().alpha(if (late) 1f else 0f).semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(Modifier.size(22.dp), color = c.accent, trackColor = c.hair, strokeWidth = 2.dp)
        Text(tapPaths(text), style = EzerType.Body, color = c.ink3, textAlign = TextAlign.Center)
    }
}

@Composable
fun ErrorNote(
    text: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    retryLabel: String = S.design.retry,
) {
    val c = EzerTheme.colors
    Column(
        modifier.noteBox(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        NoteIcon(EzerIcons.Exclaim, TileTone.Bad)
        Text(tapPaths(text), style = EzerType.Body, color = c.ink2, textAlign = TextAlign.Center)
        if (onRetry != null) EzerButton(retryLabel, onRetry, size = ButtonSize.Small, kind = ButtonKind.Tonal)
    }
}

private fun Modifier.noteBox(): Modifier = fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp)
