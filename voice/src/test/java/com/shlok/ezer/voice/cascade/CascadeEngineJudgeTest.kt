package com.shlok.ezer.voice.cascade

import android.content.ContextWrapper
import com.shlok.ezer.core.engine.frontdesk.DeskTools
import com.shlok.ezer.core.engine.frontdesk.LlmBrain
import com.shlok.ezer.core.engine.frontdesk.ReplyContext
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.voice.model.MemoryVoiceCatalogBackend
import com.shlok.ezer.voice.model.VoiceCatalogStore
import com.shlok.ezer.voice.model.voiceTestEnvironment
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class CascadeEngineJudgeTest {
    private val engine = CascadeEngine(
        ContextWrapper(null),
        voiceTestEnvironment(VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)),
    )
    private val deskTools = listOf(ToolSpec(DeskTools.DISPATCH, "start work", "{}"))
    private val promise = listOf(Part.Text("OK, I will open it and handle it now."))
    private val dispatch = listOf(Part.ToolCall("c1", DeskTools.DISPATCH, """{"words":"open it","title":"handle"}"""))

    @Test fun promiseWithoutStartingIsJudgedByTheLightModel() = runBlocking {
        val think = Scripted(promise, dispatch, listOf(Part.Text("")))
        val light = Judge("STARTED_NOTHING")
        engine.standardBrain(think, "rules", deskTools, background = null, judge = light, recordRequest = true)
            .reply("open it and do the thing above", ToolRecorder())
        assertEquals(1, light.asked)
        assertEquals(3, think.seen.size)
        assertEquals(LlmBrain.NOT_STARTED_NOTE, think.seen[1].last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
    }

    @Test fun withoutALightModelTheThinkModelJudgesItself() = runBlocking {
        val think = Scripted(promise, listOf(Part.Text("STARTED_NOTHING")), dispatch, listOf(Part.Text("")))
        val ctx = ToolRecorder()
        engine.standardBrain(think, "rules", deskTools, background = null, judge = null, recordRequest = true)
            .reply("open it and do the thing above", ctx)
        assertEquals(4, think.seen.size)
        assertEquals(LlmBrain.NOT_STARTED_NOTE, think.seen[2].last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
        assertEquals(listOf(DeskTools.DISPATCH), ctx.calls)
    }

    
    private class Scripted(vararg val replies: List<Part>) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8000, reasoning = false)
        val seen = mutableListOf<List<Message>>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            seen += messages
            return ModelReply(replies[minOf(seen.size - 1, replies.size - 1)], StopReason.EndTurn, null)
        }
    }

    
    private class Judge(val verdict: String) : ChatModel {
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8000, reasoning = false)
        var asked = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            asked++
            return ModelReply(listOf(Part.Text(verdict)), StopReason.EndTurn, null)
        }
    }

    private class ToolRecorder : ReplyContext {
        val calls = mutableListOf<String>()
        override suspend fun say(delta: String) {}
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            calls += name
            return buildJsonObject { put("status", "started"); put("task_id", "t1") }
        }
    }
}
