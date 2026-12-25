package com.shlok.ezer.core.engine.export.json

import com.shlok.ezer.core.engine.export.ExportBlocks
import com.shlok.ezer.core.engine.export.StreamingBackend
import com.shlok.ezer.core.export.AnswerOutcome
import com.shlok.ezer.core.export.ExportAsset
import com.shlok.ezer.core.export.ExportBlock
import com.shlok.ezer.core.export.ExportWarning
import com.shlok.ezer.core.export.ToolStep
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The same text a pretty printed tree would give, but only one block is a tree at a time. */
class JsonExportBackend : StreamingBackend() {
    override val extension = "json"

    override fun writer(out: Appendable, lost: Set<String>): Writer = JsonWriter(out, lost)

    private class JsonWriter(private val out: Appendable, private val lost: Set<String>) : Writer {
        private var first = true

        override fun begin(blocks: ExportBlocks) {
            val meta = blocks.meta
            out.append('{')
            field("format", JsonPrimitive("ezer.conversation-export"), comma = false)
            field("version", JsonPrimitive(1))
            field("appVersion", JsonPrimitive(meta.appVersion))
            field("exportedAt", JsonPrimitive(meta.exportedAtMs))
            field("language", JsonPrimitive(meta.language))
            field("conversation", buildJsonObject { put("id", meta.conversationId); put("title", meta.title) })
            open("assets")
            blocks.assets.forEach { item(asset(it)) }
            close()
            open("blocks")
        }

        override fun block(block: ExportBlock) = item(
            buildJsonObject {
                put("id", block.id.value)
                when (block) {
                    is ExportBlock.UserMessage -> user(block)
                    is ExportBlock.SteerMessage -> steer(block)
                    is ExportBlock.Answer -> answer(block)
                }
            },
        )

        override fun end(warnings: List<ExportWarning>) {
            close()
            open("warnings")
            warnings.forEach { item(buildJsonObject { put("code", it.code.wire); put("detail", it.detail) }) }
            close()
            out.append("\n}")
        }

        private fun JsonObjectBuilder.user(block: ExportBlock.UserMessage) {
            put("type", "user")
            put("atMs", block.atMs)
            put("text", block.text)
            block.quote?.let { quote -> putJsonObject("quote") { put("from", quote.from.name.lowercase()); put("text", quote.text) } }
            block.page?.let { page -> putJsonObject("page") { put("url", page.url); put("title", page.title); put("selection", page.selection) } }
            put("attachments", assets(block.attachments))
            put("screens", assets(block.screens))
        }

        private fun JsonObjectBuilder.steer(block: ExportBlock.SteerMessage) {
            put("type", "steer")
            put("text", block.text)
            put("interrupted", block.interruptedText)
            put("finished", block.finishedText)
            put("assets", assets(block.assets))
        }

        private fun JsonObjectBuilder.answer(block: ExportBlock.Answer) {
            put("type", "answer")
            put("atMs", block.atMs)
            put("model", block.model)
            put("markdown", block.markdown)
            put("outcome", outcome(block.outcome))
            put("toolSteps", buildJsonArray { block.toolSteps.forEach { add(step(it)) } })
            put("files", assets(block.files))
        }

        private fun outcome(outcome: AnswerOutcome) = buildJsonObject {
            when (outcome) {
                AnswerOutcome.Succeeded -> put("status", "succeeded")
                is AnswerOutcome.Unverified -> {
                    put("status", "unverified")
                    put("note", outcome.note)
                    put("unconfirmed", buildJsonArray { outcome.unconfirmed.forEach { add(it) } })
                }
                is AnswerOutcome.Failed -> {
                    put("status", "failed")
                    put("reason", outcome.reason)
                }
                is AnswerOutcome.Cancelled -> {
                    put("status", "cancelled")
                    put("summary", outcome.summary)
                }
            }
        }

        private fun step(step: ToolStep) = buildJsonObject {
            put("step", step.step)
            put("tool", step.tool)
            put("argsJson", step.argsJson)
            put("result", step.result)
            put("error", step.isError)
            put("durationMs", step.durationMs)
            put("model", step.model)
            put("note", step.note)
        }

        private fun assets(assets: List<ExportAsset>) = buildJsonArray { assets.forEach { add(asset(it)) } }

        /** A file that is not in the package has no path. */
        private fun asset(asset: ExportAsset): JsonObject = buildJsonObject {
            put("id", asset.id)
            put("kind", asset.kind.name.lowercase())
            put("path", "assets/${asset.fileName}".takeIf { asset.fileName !in lost })
            put("mime", asset.mime)
            put("bytes", asset.sizeBytes)
        }

        private fun field(name: String, value: JsonElement, comma: Boolean = true) {
            if (comma) out.append(',')
            out.append("\n    \"").append(name).append("\": ").append(pretty(value, "    "))
        }

        private fun open(name: String) {
            out.append(",\n    \"").append(name).append("\": [")
            first = true
        }

        private fun item(value: JsonElement) {
            if (!first) out.append(',')
            first = false
            out.append("\n        ").append(pretty(value, "        "))
        }

        private fun close() {
            out.append(if (first) "]" else "\n    ]")
        }

        /** Line breaks inside of strings are escaped, so every real one belongs to the layout. */
        private fun pretty(value: JsonElement, indent: String) = PRETTY.encodeToString(JsonElement.serializer(), value).replace("\n", "\n$indent")
    }

    private companion object {
        val PRETTY = Json { prettyPrint = true }
    }
}
