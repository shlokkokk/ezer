package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.export.ExportBlock
import com.shlok.ezer.core.export.ExportContent
import com.shlok.ezer.core.export.ExportDocument
import com.shlok.ezer.core.export.ExportLabels
import com.shlok.ezer.core.export.ExportMeta
import com.shlok.ezer.core.export.ExportSelection
import com.shlok.ezer.core.export.ExportSource
import com.shlok.ezer.core.export.ExportTurnRecord
import com.shlok.ezer.core.export.RedactionLevel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Reads a stored conversation for export. Keeps no state between calls. */
class ExportDocumentBuilder(
    private val source: ExportSource,
    private val labels: ExportLabels,
    private val appVersion: String,
    private val language: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** The whole conversation at once. [open] needs less memory. */
    suspend fun build(conversationId: String, title: String, selection: ExportSelection, content: ExportContent): ExportDocument {
        val open = prepare(conversationId, title, selection, content)
        val blocks = mutableListOf<ExportBlock>()
        val warnings = open.forEach { blocks += it }
        return ExportDocument(open.meta, blocks, open.assets, warnings)
    }

    /** Looks up the files now and makes each block only when a writer asks for it. */
    suspend fun open(conversationId: String, title: String, selection: ExportSelection, content: ExportContent): ExportBlocks =
        prepare(conversationId, title, selection, content)

    private suspend fun prepare(conversationId: String, title: String, selection: ExportSelection, content: ExportContent): ExportBlocks {
        val turns = source.turns(conversationId)
        val reader = TurnReader(source, labels, selection, content)
        for (turn in turns) {
            currentCoroutineContext().ensureActive()
            reader.findAssets(turn)
        }
        val meta = ExportMeta(
            conversationId = ExportRedactor.apply(conversationId, RedactionLevel.Secrets),
            title = title(title, turns, content.redaction),
            exportedAtMs = now(),
            appVersion = appVersion,
            language = language,
        )
        return TurnBlocks(meta, turns, reader)
    }

    /** A chat without a name is called by its first message, and a caller may hand over that message as it is stored. */
    private fun title(given: String, turns: List<ExportTurnRecord>, level: RedactionLevel): String {
        val own = if (given.trimStart().startsWith(AttachedPage.HEADER.take(20)) && !AttachedPage.has(given)) "" else words(given, level)
        if (own.isNotEmpty()) return own
        return words(turns.firstOrNull()?.userText.orEmpty(), level).takeWhole(MAX_TITLE).trim().ifEmpty { "Ezer" }
    }

    private fun words(stored: String, level: RedactionLevel) = ExportRedactor.apply(MessageParts.of(stored).words, level).trim()

    private companion object {
        const val MAX_TITLE = 80
    }
}
