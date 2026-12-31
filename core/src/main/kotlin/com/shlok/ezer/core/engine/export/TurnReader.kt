package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.engine.agent.context.Conversation
import com.shlok.ezer.core.engine.agent.talk.DeskTurn
import com.shlok.ezer.core.engine.agent.talk.NoticeTurn
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.export.AnswerOutcome
import com.shlok.ezer.core.export.AssetRequest
import com.shlok.ezer.core.export.ExportAsset
import com.shlok.ezer.core.export.ExportBlock
import com.shlok.ezer.core.export.ExportBlockId
import com.shlok.ezer.core.export.ExportContent
import com.shlok.ezer.core.export.ExportIds
import com.shlok.ezer.core.export.ExportLabels
import com.shlok.ezer.core.export.ExportRunRecord
import com.shlok.ezer.core.export.ExportSelection
import com.shlok.ezer.core.export.ExportSource
import com.shlok.ezer.core.export.ExportTurnRecord
import com.shlok.ezer.core.export.ExportWarning
import com.shlok.ezer.core.export.PageRef
import com.shlok.ezer.core.export.QuoteSource
import com.shlok.ezer.core.export.QuotedText
import com.shlok.ezer.core.export.ToolStep
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Makes the blocks of one turn. Holds nothing of a turn after it is done, apart from the files in the catalog. */
internal class TurnReader(
    private val source: ExportSource,
    private val labels: ExportLabels,
    private val selection: ExportSelection,
    private val content: ExportContent,
) {
    private val catalog = AssetCatalog(source, content.redaction)
    val assets: List<ExportAsset> get() = catalog.assets

    fun count(turn: ExportTurnRecord): Int = ids(turn).count(::selected)

    /** Looks up the files only, in the same order as [read]. */
    suspend fun findAssets(turn: ExportTurnRecord) {
        val ignored = mutableSetOf<ExportWarning>()
        if (selected(ExportIds.user(turn.index))) userFiles(MessageParts.of(turn.userText), ignored)
        turn.steers.forEachIndexed { i, text -> if (selected(ExportIds.steer(turn.index, i))) steerFiles(MessageParts.of(text), ignored) }
        if (selected(ExportIds.answer(turn.index))) answerFiles(turn, ignored)
    }

    suspend fun read(turn: ExportTurnRecord, warnings: MutableSet<ExportWarning>, emit: suspend (ExportBlock) -> Unit) {
        val user = ExportIds.user(turn.index)
        if (selected(user)) emit(user(user, turn, warnings))
        turn.steers.forEachIndexed { i, text ->
            currentCoroutineContext().ensureActive()
            val id = ExportIds.steer(turn.index, i)
            if (selected(id)) emit(steer(id, text, turn.interruptedReplies.getOrNull(i), turn.finishedReplies.getOrNull(i), warnings))
        }
        val answer = ExportIds.answer(turn.index)
        if (selected(answer)) emit(answer(answer, turn, warnings))
    }

    private fun ids(turn: ExportTurnRecord): List<ExportBlockId> =
        listOf(ExportIds.user(turn.index)) + turn.steers.indices.map { ExportIds.steer(turn.index, it) } + ExportIds.answer(turn.index)

    private fun selected(id: ExportBlockId) = selection.allSelected || id in selection.blocks

    private suspend fun user(id: ExportBlockId, turn: ExportTurnRecord, warnings: MutableSet<ExportWarning>): ExportBlock {
        val parts = MessageParts.of(turn.userText)
        val (attachments, screens) = userFiles(parts, warnings)
        return ExportBlock.UserMessage(
            id = id,
            text = safe(parts.words),
            quote = parts.quote?.let { QuotedText(if (it.from == QuoteMessage.From.You) QuoteSource.User else QuoteSource.Ezer, safe(it.text)) },
            page = parts.page?.let { PageRef(ExportRedactor.url(it.url, content.redaction), safe(it.title), it.selection?.let(::safe)) },
            attachments = attachments,
            screens = screens,
            atMs = turn.atMs.takeIf { content.includeTimestamps },
        )
    }

    private suspend fun steer(id: ExportBlockId, stored: String, cutOff: String?, finished: String?, warnings: MutableSet<ExportWarning>): ExportBlock {
        val parts = MessageParts.of(stored)
        // The block has no place for a quote or a page, so they are told in words.
        val quote = parts.quote?.let { "${labels.quote}: ${safe(it.text)}" }
        val page = parts.page?.let { page ->
            val address = ExportRedactor.url(page.url, content.redaction)
            val name = safe(page.title).let { if (it.isBlank()) address else "$it ($address)" }
            listOfNotNull("${labels.page}: $name", page.selection?.let(::safe)).joinToString("\n")
        }
        return ExportBlock.SteerMessage(
            id = id,
            text = listOfNotNull(page, quote, safe(parts.words).takeIf { it.isNotEmpty() }).joinToString("\n\n"),
            interruptedText = cutOff?.takeIf { it.isNotEmpty() }?.let(::safe),
            finishedText = finished?.takeIf { it.isNotEmpty() }?.let(::safe),
            assets = steerFiles(parts, warnings),
        )
    }

    private suspend fun answer(id: ExportBlockId, turn: ExportTurnRecord, warnings: MutableSet<ExportWarning>): ExportBlock {
        val run = run(turn, warnings)
        val at = turn.atMs ?: run?.startedAtMs
        if (content.includeTimestamps && at == null) warnings += ExportWarning(ExportWarning.Code.TimestampUnknown, "turn ${turn.index}")
        val outcome = outcome(turn)
        // Where the outcome tells the stored text, the answer would say it twice.
        val told = outcome is AnswerOutcome.Cancelled || (outcome is AnswerOutcome.Failed && turn.status != DeskTurn.STATUS)
        return ExportBlock.Answer(
            id = id,
            markdown = if (told) "" else safe(turn.outcome),
            outcome = outcome,
            atMs = at.takeIf { content.includeTimestamps },
            model = run?.model?.let(::safe).takeIf { content.includeModel },
            toolSteps = if (!content.includeToolSteps) emptyList() else run?.steps.orEmpty().map {
                currentCoroutineContext().ensureActive()
                step(it)
            },
            files = answerFiles(turn, warnings),
        )
    }

    /** Asked only if something from it is needed: a run record can be large. */
    private suspend fun run(turn: ExportTurnRecord, warnings: MutableSet<ExportWarning>): ExportRunRecord? {
        val needed = content.includeToolSteps || content.includeModel || (content.includeTimestamps && turn.atMs == null)
        val id = turn.runId
        if (!needed || id == null || NO_RECORD.any { id.startsWith(it) }) return null
        val run = source.run(id)
        if (run == null && content.includeToolSteps) warnings += ExportWarning(ExportWarning.Code.RunRecordMissing, "turn ${turn.index}")
        return run
    }

    private fun outcome(turn: ExportTurnRecord): AnswerOutcome = when (turn.status) {
        "succeeded", DeskTurn.REPORT_STATUS -> AnswerOutcome.Succeeded
        // A front desk turn keeps the reason of a failure in the note.
        DeskTurn.STATUS -> turn.note?.let { AnswerOutcome.Failed(safe(it)) } ?: AnswerOutcome.Succeeded
        "unverified" -> AnswerOutcome.Unverified(turn.note?.let(::safe), turn.unconfirmed.map(::safe))
        "cancelled" -> AnswerOutcome.Cancelled(turn.outcome.takeIf { it.isNotBlank() && it != Conversation.CANCELLED_OUTCOME }?.let(::safe))
        else -> AnswerOutcome.Failed(safe(turn.outcome))
    }

    private fun step(step: ToolStep) = step.copy(
        note = step.note?.let(::safe),
        tool = step.tool?.let(::safe),
        argsJson = step.argsJson?.let(::clipped),
        result = step.result?.let(::clipped),
        model = step.model?.let(::safe).takeIf { content.includeModel },
    )

    private fun clipped(text: String): String {
        val safe = safe(text)
        return if (safe.length <= MAX_TOOL_TEXT) safe else "${safe.takeWhole(MAX_TOOL_TEXT)} …(${labels.truncated(safe.length)})"
    }

    private suspend fun userFiles(parts: MessageParts, warnings: MutableSet<ExportWarning>): Pair<List<ExportAsset>, List<ExportAsset>> =
        attachments(parts, warnings).let { it to screens(parts, warnings) }

    private suspend fun steerFiles(parts: MessageParts, warnings: MutableSet<ExportWarning>): List<ExportAsset> =
        screens(parts, warnings).let { it + attachments(parts, warnings) }

    private suspend fun screens(parts: MessageParts, warnings: MutableSet<ExportWarning>): List<ExportAsset> =
        if (!content.includeScreens) emptyList() else parts.screens.mapNotNull { catalog.find(AssetRequest.UserScreen(it), "screen-$it.jpg", warnings) }

    private suspend fun attachments(parts: MessageParts, warnings: MutableSet<ExportWarning>): List<ExportAsset> =
        if (!content.includeAttachments) emptyList() else parts.files.mapNotNull {
            catalog.find(AssetRequest.Workspace(it), it.trimEnd('/').substringAfterLast('/'), warnings)
        }

    private suspend fun answerFiles(turn: ExportTurnRecord, warnings: MutableSet<ExportWarning>): List<ExportAsset> =
        if (!content.includeAttachments) emptyList() else turn.files.mapNotNull { catalog.find(it.request, it.name, warnings) }

    private fun safe(text: String) = ExportRedactor.apply(text, content.redaction)

    private companion object {
        const val MAX_TOOL_TEXT = 2000
        val NO_RECORD = listOf(NoticeTurn.RUN_PREFIX, DeskTurn.RUN_PREFIX)
    }
}
