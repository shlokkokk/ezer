package com.shlok.ezer.task.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.run.record.Receipt
import com.shlok.ezer.core.run.record.Receipt.Kind
import com.shlok.ezer.core.run.record.Receipt.Result
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.PlaceKind
import com.shlok.ezer.i18n.ToolLabels
import com.shlok.ezer.platform.AppLabels
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.task
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Takes back what a task left behind. [can] is asked again for each page, because the thing may be gone or changed by now. */
interface ReceiptUndo {
    fun can(undo: Receipt.Undo): Boolean
    fun run(undo: Receipt.Undo): Boolean

    object None : ReceiptUndo {
        override fun can(undo: Receipt.Undo) = false
        override fun run(undo: Receipt.Undo) = false
    }
}

internal object ReceiptCopy {
    private val labels by lazy { ToolLabels() }

    fun line(l: Receipt.Line): String {
        val text = when (l.result) {
            Result.Failed -> S.task.receiptFailed(what = plain(l))
            Result.Refused -> S.task.receiptRefused(what = plain(l))
            Result.Previewed -> S.task.receiptWould(what = plain(l))
            else -> done(l)
        }
        return if (l.times > 1) S.task.receiptTimes(line = text, times = l.times) else text
    }

    /** The words of a button on the page ("Send", "Post") are kept: they say best what happened in that app. */
    private fun done(l: Receipt.Line): String = when (l.kind) {
        Kind.Sent -> l.to?.let { S.task.receiptSentTo(who = it) } ?: S.task.receiptSent
        Kind.Submitted -> S.task.receiptSubmitted
        Kind.Ordered -> S.task.receiptOrdered
        Kind.Paid -> S.task.receiptPaid
        Kind.Deleted -> S.task.receiptDeleted
        Kind.Outside -> l.tool?.takeIf { l.place == null }?.let(labels::label) ?: S.task.receiptOutside
        Kind.Changed -> l.tool?.let(labels::label).orEmpty()
        Kind.Remembered -> S.task.receiptRemembered
        Kind.Scheduled -> S.task.receiptScheduled
        Kind.ByUser -> S.task.receiptByUser
    }

    private fun plain(l: Receipt.Line): String = when (l.kind) {
        Kind.Sent -> S.task.receiptTrySend
        Kind.Submitted -> S.task.receiptTrySubmit
        Kind.Ordered -> S.task.receiptTryOrder
        Kind.Paid -> S.task.receiptTryPay
        Kind.Deleted -> S.task.receiptTryDelete
        else -> l.tool?.let(labels::label) ?: done(l)
    }

    fun detail(l: Receipt.Line, app: (String) -> String = { it }): String? =
        listOfNotNull(l.place?.let { name(it, app) }, l.what?.takeIf { it != l.tool }, S.task.receiptUnsure.takeIf { l.result == Result.Unsure })
            .joinToString(" · ").ifEmpty { null }

    fun name(p: Place, app: (String) -> String): String = if (p.kind == PlaceKind.App) app(p.name) else p.name

    fun lines(r: Receipt): List<String> = r.lines.map { l -> listOfNotNull(line(l), detail(l)).joinToString(" · ") }
}

@Composable
internal fun ReceiptCard(receipt: Receipt, undo: ReceiptUndo) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // What a tap on Undo led to: true for taken back.
    val undone = remember(receipt) { mutableStateMapOf<Receipt.Undo, Boolean>() }
    fun app(name: String) = AppLabels.label(context, name)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(EzerRadius.Bubble)).background(c.surface).padding(20.dp).testTag("receipt"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(S.task.receiptTitle, style = EzerType.BodyStrong, color = c.ink)
        if (receipt.lines.isEmpty()) Text(S.task.receiptNothing, style = EzerType.Body, color = c.ink2)
        receipt.lines.forEach { l ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val (icon, tint) = when (l.result) {
                    Result.Done -> EzerIcons.Check to c.ok
                    Result.Unsure -> EzerIcons.Info to c.warn
                    Result.Previewed -> EzerIcons.Eye to c.ink2
                    Result.Failed, Result.Refused -> EzerIcons.Close to c.ink3
                }
                Icon(icon, null, Modifier.size(18.dp), tint = tint)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(ReceiptCopy.line(l), style = EzerType.Body, color = c.ink)
                    val note = l.undo?.let(undone::get)?.let { if (it) S.task.receiptUndone else S.task.receiptUndoFailed } ?: ReceiptCopy.detail(l, ::app)
                    if (note != null) Text(note, style = EzerType.Hint, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                l.undo?.takeIf { it !in undone && remember(it) { undo.can(it) } }?.let { back ->
                    EzerButton(S.design.undo, {
                        scope.launch { undone[back] = withContext(Dispatchers.IO) { undo.run(back) } }
                    }, Modifier.testTag("receipt-undo"), kind = ButtonKind.Tonal, size = ButtonSize.Small)
                }
            }
        }
        if (receipt.opened.isNotEmpty()) Text(
            S.task.receiptOpened(places = receipt.opened.map { ReceiptCopy.name(it, ::app) }.distinct().joinToString(", ")),
            style = EzerType.Hint, color = c.ink2, maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}
