package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.SystemPrompt
import com.shlok.ezer.core.engine.agent.model.ModelCaller
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.testing.FakeChatModel
import com.shlok.ezer.core.testing.FakeRequest
import com.shlok.ezer.core.testing.Screen
import com.shlok.ezer.core.testing.ScriptedScreen
import com.shlok.ezer.core.testing.button
import com.shlok.ezer.core.testing.fakeModel
import com.shlok.ezer.core.testing.label
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenProfileTest {

    private fun overheadTokens(system: String, tools: List<ToolSpec>): Int =
        TokenEstimate.of(system) + tools.sumOf { TokenEstimate.of(it.name + it.description + it.parametersJsonSchema) }

    private fun historyTokens(req: FakeRequest): Int = TokenEstimate.of(req.messages)

    private fun imageCount(req: FakeRequest): Int =
        req.messages.sumOf { m -> m.parts.count { it is Part.Image } }

    @Test fun profileTypicalPhoneTask() = runTest {
        val screen = ScriptedScreen(listOf(
            Screen(SETTINGS, listOf(label("@e1", "Settings", 80), button("@e2", "WLAN", 300), button("@e3", "Bluetooth", 400))),
            Screen(SETTINGS, listOf(label("@e1", "WLAN", 80), label("@e2", "On", 200), label("@e3", "home-5G", 320), label("@e4", "Connected", 360))),
            Screen(SETTINGS, listOf(label("@e1", "home-5G", 80), label("@e2", "Connected", 200), label("@e3", "Strong signal", 300))),
        ))
        val main = fakeModel("main") {
            reply { thinking("Look at the Settings home page first"); text("Look at the Settings home page"); call("phone_observe") }
            call("phone_tap", "ref" to "@e2", "snapshotId" to "s1")
            call("phone_observe")
            call("phone_tap", "ref" to "@e3", "snapshotId" to "s2")
            call("phone_observe")
            answer("The phone is connected to home-5G, connected, strong signal.")
        }
        val catalog by lazy { GuideCatalog.loadBundled() }
        val bundled by lazy { KnowledgeStore(KnowledgeStore.loadBundled()) }
        val loop = AgentLoop(
            main, toolDispatcher(screen, skills = catalog), SystemPrompt.identity(), maxSteps = 20,
            knowledge = bundled, skills = catalog,
        )
        val end = loop.run("Check which Wi-Fi the phone is on")
        assertTrue("$end", end is TaskState.Succeeded)

        val sb = StringBuilder()
        sb.append("=== Typical task token breakdown (fake-model driven, measured as ModelCaller) ===\n")
        sb.append("Task: Check which Wi-Fi the phone is on; ${main.requests.size} rounds total\n\n")
        sb.append("%-3s %8s %8s %8s %5s %8s\n".format("Round", "System", "tools", "History", "Images", "Total"))
        var totalInput = 0
        var totalSystem = 0
        var totalTools = 0
        var totalHistory = 0
        main.requests.forEachIndexed { i, req ->
            val sys = TokenEstimate.of(req.system)
            val tools = overheadTokens(req.system, req.tools) - sys
            val hist = historyTokens(req)
            val img = imageCount(req)
            val total = sys + tools + hist
            totalInput += total; totalSystem += sys; totalTools += tools; totalHistory += hist
            sb.append("%-3d %8d %8d %8d %5d %8d\n".format(i + 1, sys, tools, hist, img, total))
        }
        sb.append("\nTotal input tokens: $totalInput (system $totalSystem + tools $totalTools + history $totalHistory)\n")
        sb.append("Fixed overhead (system+tools resent every round): ${totalSystem + totalTools}, share ${"%.1f".format((totalSystem + totalTools) * 100.0 / totalInput)}%%\n")

        val observesReal = main.requests.count { "phone_observe" in it.toolNames }
        val imageEstimate = observesReal * 983
        sb.append("Real device screen reads $observesReal ≈ images $imageEstimate tokens (estimate, not in the history column above)\n")
        sb.append("Real device total (with images): ${totalInput + imageEstimate}\n")

        println(sb)
    }

    @Test fun toolCostAudit() {
        val dispatcher = toolDispatcher(FakeScreen())
        val specs = dispatcher.offeredNow(all = true)
        data class Row(val name: String, val nameT: Int, val descT: Int, val schemaT: Int, val total: Int)
        val rows = specs.map { s ->
            val nameT = TokenEstimate.of(s.name)
            val descT = TokenEstimate.of(s.description)
            val schemaT = TokenEstimate.of(s.parametersJsonSchema)
            Row(s.name, nameT, descT, schemaT, nameT + descT + schemaT)
        }.sortedByDescending { it.total }
        val total = rows.sumOf { it.total }
        val nameSum = rows.sumOf { it.nameT }
        val descSum = rows.sumOf { it.descT }
        val schemaSum = rows.sumOf { it.schemaT }

        val sb = StringBuilder()
        sb.append("=== Tool definition cost audit (phone task fully expanded, ${rows.size} tools) ===\n")
        sb.append("Total ${total} tokens = name $nameSum + description $descSum + schema $schemaSum\n\n")
        sb.append("Fattest 15:\n")
        sb.append("%-24s %6s %6s %6s %6s\n".format("tools", "Name", "Description", "schema", "Total"))
        rows.take(15).forEach { sb.append("%-24s %6d %6d %6d %6d\n".format(it.name, it.nameT, it.descT, it.schemaT, it.total)) }

        val reasonTokens = TokenEstimate.of(com.shlok.ezer.core.tool.REASON_NOTE)
        val withReason = specs.count { "\"reason\"" in it.parametersJsonSchema }
        sb.append("\nThe reason note repeated on every tool: ${reasonTokens} tokens × $withReason tools ≈ ${reasonTokens * withReason} tokens/round\n")
        println(sb)
    }

    private companion object { const val SETTINGS = "com.android.settings" }
}
