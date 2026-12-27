package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.ConnectionWatch
import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.RemoteToolError
import kotlinx.coroutines.Deferred
import kotlinx.serialization.json.JsonObject

/** One tool call: who calls, and how it can end early. */
internal class ToolCall(val caller: ExternalDesk.Caller, val owner: String, val watch: ConnectionWatch?, val cancelled: Deferred<String>)

/** What a tool gives back. [text] says everything that [structured] says, because clients read one or the other. */
internal class ToolAnswer(val structured: JsonObject?, val text: String, val picture: Picture? = null) {
    class Picture(val mime: String, val base64: String)
}

/** The four tools. They only carry words and files between the other AI and the desk, which decides everything. */
internal class DeskTools(
    private val files: FileTool, private val waiting: Waiting,
) {
    fun call(desk: ExternalDesk, name: String, given: JsonObject, call: ToolCall): ToolAnswer {
        val args = ToolArgs(name, given).apply { allowOnly(ToolCatalog.argumentsOf(name)) }
        return when (name) {
            ToolCatalog.SEND -> send(desk, args, call)
            ToolCatalog.READ -> read(desk, args, call)
            ToolCatalog.FILE -> files.call(desk, args, call.owner, maxPicture(call))
            ToolCatalog.TAKE_OVER -> takeOver(desk, args, call)
            else -> throw RemoteToolError("Unknown tool: ${quoted(name)}")
        }
    }

    private fun send(desk: ExternalDesk, args: ToolArgs, call: ToolCall): ToolAnswer {
        val text = args.text("text").orEmpty()
        val conversation = args.id("conversation")
        val new = args.flag("new")
        val attachments = args.texts("attachments").onEach { files.checkOwner(it, call.owner) }
        return held(desk, call) { desk.send(call.caller, text, conversation, new, attachments, it) }
    }

    private fun read(desk: ExternalDesk, args: ToolArgs, call: ToolCall): ToolAnswer {
        val conversation = args.id("conversation")
            ?: return Answers.list(desk.list(call.caller))
        val cursor = args.id("cursor")
        return held(desk, call) { desk.read(call.caller, conversation, cursor, it) }
    }

    private fun takeOver(desk: ExternalDesk, args: ToolArgs, call: ToolCall): ToolAnswer {
        val conversation = args.id("conversation")
        val done = args.id("done") ?: return held(desk, call) { desk.takeOver(call.caller, conversation, it) }
        if (conversation == null) throw RemoteToolError("conversation is required to hand it back")
        return held(desk, call) { desk.giveBack(call.caller, conversation, done, it) }
    }

    /** The desk learns from every end how long this AI waits, and decides itself what to make of it. */
    private fun held(desk: ExternalDesk, call: ToolCall, work: suspend (Long) -> ExternalDesk.Reply): ToolAnswer {
        val holdMs = desk.holdMs(call.caller)
        return Answers.reply(waiting.run(call.watch, call.cancelled, { end, afterMs ->
            // A failure to note it must not cost the answer.
            runCatching { if (end == null) desk.waited(call.caller, afterMs) else desk.gaveUp(call.caller, afterMs) }
        }) { work(holdMs) })
    }

    // Only the relay comes without a watch, and only the relay has a limit.
    private fun maxPicture(call: ToolCall) = if (call.watch == null) RELAY_PICTURE else PICTURE

    private companion object {
        const val RELAY_PICTURE = 750 * 1024
        const val PICTURE = 10 * 1024 * 1024
    }
}
