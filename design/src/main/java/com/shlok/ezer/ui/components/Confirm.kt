package com.shlok.ezer.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

/**
 * What is asked before something is lost. [title] names the thing, [body] says what is lost, and [confirm] is what the
 * button does, such as "Delete", never "OK".
 */
class Question(val title: String, val body: String?, val confirm: String, val tag: String = "confirm-yes", val danger: Boolean = true)

@Composable
fun ConfirmDialog(question: Question, onConfirm: () -> Unit, onDismiss: () -> Unit, stay: String = S.design.cancel) = EzerDialog(
    onDismissRequest = onDismiss,
    modifier = Modifier.testTag("confirm-dialog"),
    title = { Text(question.title) },
    text = question.body?.let { { Text(it) } },
    confirmButton = { TextButton(onConfirm, Modifier.testTag(question.tag)) { Text(question.confirm) } },
    dismissButton = { TextButton(onDismiss, Modifier.testTag("confirm-no")) { Text(stay) } },
    danger = question.danger,
)

/** Asks first, then acts: `ask(Question(...)) { delete() }`. */
@Stable
class Ask internal constructor() {
    internal var open by mutableStateOf<Pair<Question, () -> Unit>?>(null)
    operator fun invoke(question: Question, onYes: () -> Unit) { open = question to onYes }
}

@Composable
fun rememberAsk(): Ask {
    val ask = remember { Ask() }
    ask.open?.let { (question, yes) ->
        ConfirmDialog(question, onConfirm = { ask.open = null; yes() }, onDismiss = { ask.open = null })
    }
    return ask
}

/**
 * The way out of an editor. While [dirty], leaving asks first; also for the Back button when [back] is set, which a page
 * needs and a dialog does not, because a dialog hands Back to its own dismiss.
 */
@Composable
fun rememberLeave(dirty: Boolean, back: Boolean = false, onLeave: () -> Unit): () -> Unit {
    var asking by remember { mutableStateOf(false) }
    val unsaved by rememberUpdatedState(dirty)
    val leave by rememberUpdatedState(onLeave)
    val go = remember { { if (unsaved) asking = true else leave() } }
    BackHandler(enabled = back && dirty) { go() }
    if (asking) ConfirmDialog(
        Question(S.design.discardTitle, S.design.discardBody, S.design.discard, tag = "discard-yes"),
        onConfirm = { asking = false; leave() }, onDismiss = { asking = false }, stay = S.design.keepEditing,
    )
    return go
}

/** A name short enough for the title of a question. */
fun String.named(max: Int = 40): String {
    val line = trim().replace(Regex("\\s+"), " ")
    return if (line.codePointCount(0, line.length) <= max) line else line.substring(0, line.offsetByCodePoints(0, max)).trimEnd() + "…"
}
