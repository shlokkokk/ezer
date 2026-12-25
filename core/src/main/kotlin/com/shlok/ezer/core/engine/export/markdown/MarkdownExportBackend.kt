package com.shlok.ezer.core.engine.export.markdown

import com.shlok.ezer.core.engine.export.ExportBlocks
import com.shlok.ezer.core.engine.export.StreamingBackend
import com.shlok.ezer.core.export.AnswerOutcome
import com.shlok.ezer.core.export.AssetKind
import com.shlok.ezer.core.export.ExportAsset
import com.shlok.ezer.core.export.ExportBlock
import com.shlok.ezer.core.export.ExportLabels
import com.shlok.ezer.core.export.ExportWarning
import com.shlok.ezer.core.export.PageRef
import com.shlok.ezer.core.export.QuoteSource
import com.shlok.ezer.core.export.QuotedText
import com.shlok.ezer.core.export.ToolStep

class MarkdownExportBackend(private val labels: ExportLabels = ExportLabels.English) : StreamingBackend() {
    override val extension = "md"

    override fun writer(out: Appendable, lost: Set<String>): Writer = MarkdownWriter(out, lost, labels)

    private class MarkdownWriter(private val out: Appendable, private val lost: Set<String>, private val labels: ExportLabels) : Writer {
        override fun begin(blocks: ExportBlocks) {
            part("# ${MarkdownText.oneLine(blocks.meta.title)}")
            part("*${labels.exportedAt}: ${labels.time(blocks.meta.exportedAtMs)}*")
        }

        override fun block(block: ExportBlock) = when (block) {
            is ExportBlock.UserMessage -> user(block)
            is ExportBlock.SteerMessage -> steer(block)
            is ExportBlock.Answer -> answer(block)
        }

        override fun end(warnings: List<ExportWarning>) {
            // Several turns can give the same line, as the text does not name the turn.
            val lines = warnings.map(labels::line).distinct()
            if (lines.isNotEmpty()) part((listOf("> ${labels.warnings}:") + lines.map { "> - ${MarkdownText.oneLine(it)}" }).joinToString("\n"))
        }

        private fun user(block: ExportBlock.UserMessage) {
            val empty = block.text.isBlank() && block.quote == null && block.page == null && block.screens.isEmpty() && block.attachments.isEmpty()
            // Reports and notifications have no message in front.
            if (empty) return
            part("## ${labels.user}${time(block.atMs)}")
            block.quote?.let(::quote)
            block.page?.let(::page)
            text(block.text)
            files(block.screens) { true }
            if (block.attachments.isEmpty()) return
            part("### ${labels.attachments}")
            files(block.attachments) { it.kind == AssetKind.Image }
        }

        private fun quote(quote: QuotedText) {
            val from = if (quote.from == QuoteSource.User) labels.user else labels.ezer
            part("> **${labels.quote} ($from):**\n" + quoted(quote.text))
        }

        private fun page(page: PageRef) {
            val title = MarkdownText.oneLine(page.title.ifBlank { page.url })
            val address = MarkdownText.webAddress(page.url)
            part("> ${labels.page}: " + if (address == null) title else "[$title]($address)")
            page.selection?.takeIf { it.isNotBlank() }?.let { selection ->
                part(MarkdownText.plain(selection).split('\n').joinToString("\n") { "> | $it" })
            }
        }

        private fun steer(block: ExportBlock.SteerMessage) {
            part("### ${labels.steer}")
            block.interruptedText?.takeIf { it.isNotBlank() }?.let { part(quoted(it)) }
            block.finishedText?.takeIf { it.isNotBlank() }?.let { part(quoted(it)) }
            text(block.text)
            files(block.assets) { it.kind != AssetKind.File }
        }

        private fun answer(block: ExportBlock.Answer) {
            part("## ${labels.ezer}${time(block.atMs)}")
            block.model?.takeIf { it.isNotBlank() }?.let { part("*${labels.model}: ${MarkdownText.oneLine(it)}*") }
            outcome(block.outcome)
            block.markdown.takeIf { it.isNotBlank() }?.let { part(MarkdownAnswer.safe(it)) }
            if (block.toolSteps.isNotEmpty()) {
                part("### ${labels.toolSteps}")
                block.toolSteps.forEach(::step)
            }
            if (block.files.isNotEmpty()) {
                part("### ${labels.files}")
                files(block.files) { false }
            }
        }

        private fun outcome(outcome: AnswerOutcome) = when (outcome) {
            AnswerOutcome.Succeeded -> Unit
            is AnswerOutcome.Unverified -> {
                val points = outcome.unconfirmed.map { "> - " + MarkdownText.lines(MarkdownText.plain(it)).joinToString("\n>   ") }
                part((listOf(quoted(labels.unverified(outcome.note.orEmpty()))) + points).joinToString("\n"))
            }
            is AnswerOutcome.Failed -> part(quoted(labels.notDone(outcome.reason)))
            is AnswerOutcome.Cancelled -> part(listOfNotNull("> ${labels.cancelled}", outcome.summary?.let(::quoted)).joinToString("\n"))
        }

        private fun step(step: ToolStep) {
            val tool = step.tool?.takeIf { it.isNotBlank() }?.let { " " + MarkdownText.codeSpan(it) }.orEmpty()
            val duration = if (step.durationMs > 0) " (${step.durationMs} ms)" else ""
            val error = if (step.isError) " · ${labels.toolError}" else ""
            part("**${labels.step(step.step)}**$tool$duration$error")
            step.note?.let(::text)
            step.argsJson?.takeIf { it.isNotBlank() }?.let { part(MarkdownText.codeBlock(it, "json")) }
            step.result?.takeIf { it.isNotBlank() }?.let { part(MarkdownText.codeBlock(it, "text")) }
        }

        /** Names in a row are one list. A lost file is only named, and the warnings at the end tell why. */
        private fun files(files: List<ExportAsset>, shown: (ExportAsset) -> Boolean) {
            val list = mutableListOf<String>()
            fun endList() {
                if (list.isNotEmpty()) part(list.joinToString("\n"))
                list.clear()
            }
            for (file in files) {
                if (file.fileName in lost) {
                    list += "- ${MarkdownText.oneLine(file.fileName)}"
                } else if (shown(file)) {
                    endList()
                    part("!" + link(file))
                } else {
                    list += "- " + link(file)
                }
            }
            endList()
        }

        private fun link(asset: ExportAsset) = "[${MarkdownText.oneLine(asset.fileName)}](${MarkdownText.assetPath(asset.fileName)})"

        private fun text(text: String) {
            if (text.isNotBlank()) part(MarkdownText.plain(text))
        }

        private fun quoted(text: String) = MarkdownText.quoted(MarkdownText.plain(text))

        private fun time(atMs: Long?) = atMs?.let { " · ${labels.time(it)}" }.orEmpty()

        /** Parts are apart by an empty line, so none runs into the next. */
        private fun part(markdown: String) {
            out.append(markdown).append("\n\n")
        }
    }
}
