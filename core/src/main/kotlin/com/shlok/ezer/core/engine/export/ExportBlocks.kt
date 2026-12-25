package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.export.ExportAsset
import com.shlok.ezer.core.export.ExportBlock
import com.shlok.ezer.core.export.ExportDocument
import com.shlok.ezer.core.export.ExportMeta
import com.shlok.ezer.core.export.ExportTurnRecord
import com.shlok.ezer.core.export.ExportWarning
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One conversation as a writer needs it: files first, then block by block, so the whole text is never held at once. */
interface ExportBlocks {
    val meta: ExportMeta
    val assets: List<ExportAsset>
    val total: Int

    /** Hands over every block once and returns what was found missing on the way. */
    suspend fun forEach(action: suspend (ExportBlock) -> Unit): List<ExportWarning>
}

internal class DocumentBlocks(private val document: ExportDocument) : ExportBlocks {
    override val meta get() = document.meta
    override val assets get() = document.assets
    override val total get() = document.blocks.size

    override suspend fun forEach(action: suspend (ExportBlock) -> Unit): List<ExportWarning> {
        document.blocks.forEach {
            currentCoroutineContext().ensureActive()
            action(it)
        }
        return document.warnings
    }
}

internal class TurnBlocks(
    override val meta: ExportMeta,
    private val turns: List<ExportTurnRecord>,
    private val reader: TurnReader,
) : ExportBlocks {
    override val assets get() = reader.assets
    override val total = turns.sumOf(reader::count)

    override suspend fun forEach(action: suspend (ExportBlock) -> Unit): List<ExportWarning> {
        val warnings = linkedSetOf<ExportWarning>()
        for (turn in turns) {
            currentCoroutineContext().ensureActive()
            reader.read(turn, warnings, action)
        }
        return warnings.toList()
    }
}
