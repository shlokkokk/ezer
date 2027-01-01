package com.shlok.ezer.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerSheet
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import java.text.BreakIterator

internal object QuotePart {
    /** One word has no parts. */
    fun offered(text: String): Boolean = text.trim().any(Char::isWhitespace)

    /** The sentence around [at]. A line always ends one, and blanks around it do not count. Nothing for a place without words. */
    fun sentenceAt(text: String, at: Int): TextRange {
        val place = at.coerceIn(0, text.length)
        val from = text.lastIndexOf('\n', place - 1) + 1
        val line = text.substring(from, text.indexOf('\n', place).let { if (it < 0) text.length else it })
        if (line.isBlank()) return TextRange(place)
        // Behind the last word still means the last sentence.
        val inLine = (place - from).coerceAtMost(line.trimEnd().length - 1)
        val sentences = BreakIterator.getSentenceInstance().apply { setText(line) }
        val end = sentences.following(inLine)
        return within(line, sentences.previous(), end, from)
    }

    /** What is chosen after a change from [before] to [now]. The text field lets go of the choice when it loses the focus, and then sits at its end. */
    fun next(text: String, before: TextRange, now: TextRange): TextRange = when {
        !now.collapsed -> now
        !before.collapsed && now.start == before.max -> before
        else -> sentenceAt(text, now.start)
    }

    private fun within(line: String, start: Int, end: Int, from: Int): TextRange {
        val piece = line.substring(start, end)
        val lead = piece.length - piece.trimStart().length
        return TextRange(from + start + lead, from + start + piece.trimEnd().length)
    }

    /** What is chosen, or null when it is only blanks. */
    fun chosen(text: String, range: TextRange): String? = text.substring(range.min, range.max.coerceAtMost(text.length)).trim().ifEmpty { null }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuotePartSheet(text: String, onQuote: (String) -> Unit, onDismiss: () -> Unit) =
    EzerSheet(onDismissRequest = onDismiss) { QuotePartContent(text, onQuote) }

/** A tap takes the whole sentence. Holding a word and dragging takes exactly what the user wants. */
@Composable
internal fun QuotePartContent(text: String, onQuote: (String) -> Unit, selected: TextRange = TextRange.Zero) {
    val c = EzerTheme.colors
    var field by rememberSaveable(text, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(text, selected)) }
    val part = remember(field) { QuotePart.chosen(text, field.selection) }
    val name = S.chat.quotePart
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = EzerTheme.rowInset).padding(bottom = 16.dp).testTag("quote-part"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(name, Modifier.semantics { heading() }, style = EzerType.Heading, color = c.ink)
        Text(S.chat.quotePartHint, style = EzerType.Body, color = c.ink2)
        CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(c.accent, c.accent.copy(alpha = 0.3f))) {
            BasicTextField(
                field,
                { now -> field = now.copy(selection = QuotePart.next(text, field.selection, now.selection)) },
                Modifier.weight(1f, fill = false).fillMaxWidth().clip(EzerShapes.Card).background(c.fill).padding(16.dp)
                    .semantics { contentDescription = name }.testTag("quote-part-text"),
                readOnly = true,
                textStyle = EzerType.Body.copy(color = c.ink),
                cursorBrush = SolidColor(Color.Transparent),
            )
        }
        EzerButton(S.chat.quote, { part?.let(onQuote) }, Modifier.fillMaxWidth().testTag("quote-part-done"), enabled = part != null)
    }
}
