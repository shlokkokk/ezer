package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.export.ExportAsset
import com.shlok.ezer.core.export.ExportAssetReader
import com.shlok.ezer.core.export.ExportBackend
import com.shlok.ezer.core.export.ExportBlock
import com.shlok.ezer.core.export.ExportDocument
import com.shlok.ezer.core.export.ExportPhase
import com.shlok.ezer.core.export.ExportProgress
import com.shlok.ezer.core.export.ExportSink
import com.shlok.ezer.core.export.ExportWarning
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Writes `document.<extension>` block by block. Stops when cancelled, and any write error goes to the caller. */
abstract class StreamingBackend : ExportBackend {
    /** Lives for one document. */
    protected interface Writer {
        fun begin(blocks: ExportBlocks)
        fun block(block: ExportBlock)
        fun end(warnings: List<ExportWarning>)
    }

    /** [lost]: names of files that were found but not copied, so nothing may point to them. */
    protected abstract fun writer(out: Appendable, lost: Set<String>): Writer

    final override suspend fun render(document: ExportDocument, assets: ExportAssetReader, sink: ExportSink, progress: (ExportProgress) -> Unit) =
        write(DocumentBlocks(document), emptyList(), lost(document.assets, document.warnings), sink, progress)

    /** [copyWarnings] come from copying the files and are told in the document as well. */
    suspend fun write(blocks: ExportBlocks, copyWarnings: List<ExportWarning>, sink: ExportSink, progress: (ExportProgress) -> Unit) =
        write(blocks, copyWarnings, lost(blocks.assets, copyWarnings), sink, progress)

    private suspend fun write(blocks: ExportBlocks, added: List<ExportWarning>, lost: Set<String>, sink: ExportSink, progress: (ExportProgress) -> Unit) {
        val total = blocks.total
        progress(ExportProgress(ExportPhase.Rendering, 0, total))
        var done = 0
        sink.open("document.$extension").bufferedWriter(Charsets.UTF_8).use { out ->
            val writer = writer(out, lost)
            writer.begin(blocks)
            val warnings = blocks.forEach {
                writer.block(it)
                currentCoroutineContext().ensureActive()
                // The last block is only done when the file is closed.
                if (++done < total) progress(ExportProgress(ExportPhase.Rendering, done, total))
            }
            writer.end(warnings + added)
        }
        if (total > 0) progress(ExportProgress(ExportPhase.Rendering, total, total))
    }

    private fun lost(assets: List<ExportAsset>, warnings: List<ExportWarning>): Set<String> {
        val names = warnings.filter { it.code in LOST }.mapTo(HashSet()) { it.detail }
        return assets.map { it.fileName }.filterTo(HashSet()) { it in names }
    }

    private companion object {
        val LOST = setOf(
            ExportWarning.Code.AssetMissing, ExportWarning.Code.AssetUnreadable, ExportWarning.Code.AssetTooLarge, ExportWarning.Code.AssetTotalTooLarge,
        )
    }
}
