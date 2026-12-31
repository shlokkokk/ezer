package com.shlok.ezer.core.engine.channels

import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.screen.visual.Shots
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolIndex
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelOwnerEngineTest {

    private fun testContext(port: ChannelOwnerPort?): ToolContext {
        val ctx = ToolContext(
            config = ToolConfig(
                visionEnabled = false,
                skills = null,
                recordFrames = false,
                vision = null,
                inlineScreen = false,
                adaptiveVision = false,
                memory = null,
                profile = null,
                utterances = null,
                conversationId = "c1",
                imageOps = null,
            ),
            evidence = EvidenceLog(),
            tools = ToolIndex(channelOwnerAgentTools),
            scripts = null,
            shots = Shots(),
        )
        if (port != null) ctx[ChannelOwnerCapability.KEY] = port
        return ctx
    }

    @Test
    fun allFourStatusesReturnExpectedOkAndStatusFields() = runBlocking {
        for (status in ChannelOwnerResult.Status.entries) {
            val port = object : ChannelOwnerPort {
                override fun channels() = listOf("telegram")
                override suspend fun send(text: String, channel: String?) = ChannelOwnerResult(status, "note-$status")
            }
            val ctx = testContext(port)
            val args = Args(ChannelSendOwnerTool.def, buildJsonObject { put("text", "done") })
            val res = ChannelSendOwnerTool.execute(args, ctx).content
            assertEquals(status == ChannelOwnerResult.Status.Delivered, res["ok"]!!.jsonPrimitive.boolean)
            assertEquals(status.name.lowercase(), res["status"]!!.jsonPrimitive.content)
            assertEquals("note-$status", res["text"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun missingPortReturnsUnavailableRefusal() = runBlocking {
        val ctx = testContext(null)
        val args = Args(ChannelSendOwnerTool.def, buildJsonObject { put("text", "hi") })
        val res = ChannelSendOwnerTool.execute(args, ctx).content
        assertFalse(res["ok"]!!.jsonPrimitive.boolean)
        assertEquals("channel_owner_unavailable", res["error"]!!.jsonPrimitive.content)
        assertFalse(res["recoverable"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun capabilitySectionsNameBoundChannelsOrReportNone() {
        val emptyCap = ChannelOwnerCapability(object : ChannelOwnerPort {
            override fun channels() = emptyList<String>()
            override suspend fun send(text: String, channel: String?) = ChannelOwnerResult(ChannelOwnerResult.Status.Unavailable)
        })
        assertTrue(emptyCap.sections(PromptEnv(setOf(ChannelOwnerCapability.SEND_OWNER), false)).first().contains("No messaging channels"))

        val boundCap = ChannelOwnerCapability(object : ChannelOwnerPort {
            override fun channels() = listOf("discord", "slack")
            override suspend fun send(text: String, channel: String?) = ChannelOwnerResult(ChannelOwnerResult.Status.Delivered)
        })
        val text = boundCap.sections(PromptEnv(setOf(ChannelOwnerCapability.SEND_OWNER), false)).first()
        assertTrue(text.contains("discord, slack"))
        assertTrue(text.contains("default: discord"))
    }
}
