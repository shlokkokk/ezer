package com.shlok.ezer.core.cap.channel

import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.screen.visual.Shots
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolIndex
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelOwnerToolTest {
    private class FakePort(var result: ChannelOwnerResult) : ChannelOwnerPort {
        val sent = mutableListOf<String>()
        val targets = mutableListOf<String?>()
        override fun channels() = listOf("telegram", "whatsapp")
        override suspend fun send(text: String, channel: String?): ChannelOwnerResult {
            sent += text
            targets += channel
            return result
        }
    }

    private fun ctx(capability: ChannelOwnerCapability): ToolContext {
        val ctx = ToolContext(
            ToolConfig(false, null, false, null, false, false, null, null, null, null, null),
            EvidenceLog(), ToolIndex(capability.tools()), null, Shots(),
        )
        capability.onTaskStart(ctx)
        return ctx
    }

    private fun args(tool: AgentTool, text: String, channel: String? = null) =
        Args(tool.def, buildJsonObject { put("text", text); channel?.let { put("channel", it) } })

    @Test fun noPortOffersNothing() {
        val capability = ChannelOwnerCapability(null)
        assertTrue(capability.tools().isEmpty())
        assertTrue(capability.sections(PromptEnv(offered = setOf("channel_send_owner"), inlineScreen = false)).isEmpty())
    }

    @Test fun toolAndSectionOfferedWithPort() {
        val capability = ChannelOwnerCapability(FakePort(ChannelOwnerResult(ChannelOwnerResult.Status.Delivered)))
        val tool = capability.tools().single()
        assertEquals("channel_send_owner", tool.name)
        assertEquals(Risk.Write, tool.risk)
        assertTrue(tool.offScreen)
        assertTrue(tool.logged)
        assertTrue(tool.available(ctx(capability)))
        assertFalse(capability.sections(PromptEnv(offered = setOf("channel_send_owner"), inlineScreen = false)).isEmpty())
        assertTrue(capability.sections(PromptEnv(offered = emptySet(), inlineScreen = false)).isEmpty())
    }

    @Test fun overlongTextRejected() {
        val port = FakePort(ChannelOwnerResult(ChannelOwnerResult.Status.Delivered))
        val capability = ChannelOwnerCapability(port)
        val tool = capability.tools().single()
        val ctx = ctx(capability)
        assertThrows(ArgError::class.java) {
            runBlocking { tool.execute(args(tool, "x".repeat(4001)), ctx) }
        }
        assertTrue(port.sent.isEmpty())
    }

    @Test fun unavailableReportedHonestly() = runTest {
        val port = FakePort(ChannelOwnerResult(ChannelOwnerResult.Status.Unavailable, "Binding expired"))
        val capability = ChannelOwnerCapability(port)
        val result = capability.tools().single().execute(args(capability.tools().single(), "Result body"), ctx(capability)).content
        assertEquals(false, result.getValue("ok").jsonPrimitive.content.toBoolean())
        assertEquals("unavailable", result.getValue("status").jsonPrimitive.content)
        assertEquals("Binding expired", result.getValue("text").jsonPrimitive.content)
        assertEquals(listOf("Result body"), port.sent)
    }

    @Test fun deliveredMapsToOk() = runTest {
        val port = FakePort(ChannelOwnerResult(ChannelOwnerResult.Status.Delivered))
        val capability = ChannelOwnerCapability(port)
        val result = capability.tools().single().execute(args(capability.tools().single(), "Result body"), ctx(capability)).content
        assertEquals(true, result.getValue("ok").jsonPrimitive.content.toBoolean())
        assertEquals("delivered", result.getValue("status").jsonPrimitive.content)
    }

    @Test fun namedChannelPassedThroughAndDefaultListedInSection() = runTest {
        val port = FakePort(ChannelOwnerResult(ChannelOwnerResult.Status.Delivered))
        val capability = ChannelOwnerCapability(port)
        val tool = capability.tools().single()
        tool.execute(args(tool, "a"), ctx(capability))
        tool.execute(args(tool, "b", "slack"), ctx(capability))
        assertEquals(listOf(null, "slack"), port.targets)
        val section = capability.sections(PromptEnv(offered = setOf("channel_send_owner"), inlineScreen = false)).single()
        assertTrue(section.contains("default: telegram"))
    }
}
