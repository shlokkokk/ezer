package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.SystemPrompt
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.testing.FakeRequest
import com.shlok.ezer.core.testing.Screen
import com.shlok.ezer.core.testing.ScriptedScreen
import com.shlok.ezer.core.testing.button
import com.shlok.ezer.core.testing.fakeModel
import com.shlok.ezer.core.testing.label
import kotlinx.coroutines.test.runTest
import org.junit.Test

class CostBreakdownTest {

    private fun overheadTokens(system: String, tools: List<ToolSpec>): Int =
        TokenEstimate.of(system) + tools.sumOf { TokenEstimate.of(it.name + it.description + it.parametersJsonSchema) }

    private fun historyTokens(req: FakeRequest): Int = TokenEstimate.of(req.messages)

    
    private suspend fun phoneScenario(name: String, cycles: Int): List<FakeRequest> {
        val screens = (0..cycles).map { i ->
            Screen("com.android.settings", listOf(
                label("@e1", "Title of page ${i + 1}", 120),
                button("@e2", "Next page button $i", 420),
                label("@e3", "Some descriptive body text on this page ${i}", 280),
            ))
        }
        val main = fakeModel(name) {
            reply { thinking("Look at the current screen first"); text("Take a look at the current screen"); call("phone_observe") }
            repeat(cycles) { i ->
                call("phone_tap", "ref" to "@e2", "snapshotId" to "s${i + 1}")
                call("phone_observe")
            }
            answer("Done, looked at ${cycles + 1} pages in total.")
        }
        val catalog by lazy { GuideCatalog.loadBundled() }
        val bundled by lazy { KnowledgeStore(KnowledgeStore.loadBundled()) }
        val loop = AgentLoop(
            main, toolDispatcher(ScriptedScreen(screens), skills = catalog), SystemPrompt.identity(),
            maxSteps = 300, knowledge = bundled, skills = catalog,
        )
        loop.run("Finish this multi-step phone task")
        return main.requests
    }

    @Test fun costAcrossScenarios() = runTest {
        val imgPerObserve = 983
        val scenarios = listOf(
            "Simple (3 screen reads)" to 2,
            "Medium (8 screen reads)" to 7,
            "Long task (16 screen reads)" to 15,
        )

        val sb = StringBuilder()
        sb.append("=== Cost breakdown (token structure of the real AgentLoop + estimated cache cost) ===\n\n")
        sb.append("Cache model: Anthropic style - prefix hit x0.1, new write x1.25; images are new content (x1.25 first time, x0.1 when replayed in history).\n\n")

        for ((name, cycles) in scenarios) {
            val requests = phoneScenario(name, cycles)
            val turns = requests.size
            val observes = cycles + 1

            var prevOverhead = 0
            var prevHistory = 0
            var totalOverhead = 0
            var totalHistory = 0
            var cachedCost = 0.0
            var writtenCost = 0.0

            requests.forEachIndexed { i, req ->
                val overhead = overheadTokens(req.system, req.tools)
                val hist = historyTokens(req)
                val newImg = if (i % 2 == 1) imgPerObserve else 0
                totalOverhead += overhead
                totalHistory += hist
                val overheadChanged = overhead != prevOverhead
                val cached = (if (overheadChanged) 0 else overhead) + prevHistory + (i / 2) * imgPerObserve
                val written = (if (overheadChanged) overhead else 0) + (hist - prevHistory).coerceAtLeast(0) + newImg
                cachedCost += 0.1 * cached
                writtenCost += 1.25 * written
                prevOverhead = overhead
                prevHistory = hist
            }
            val imageTokens = observes * imgPerObserve
            val totalTokens = totalOverhead + totalHistory + imageTokens
            val estCost = cachedCost + writtenCost

            sb.append("■ $name  -  $turns turns / $observes screen reads\n")
            sb.append("   token makeup: fixed overhead (system+tools) %8d  (%.0f%%)\n".format(totalOverhead, totalOverhead * 100.0 / totalTokens))
            sb.append("               history text    %8d  (%.0f%%)\n".format(totalHistory, totalHistory * 100.0 / totalTokens))
            sb.append("               images          %8d  (%.0f%%)\n".format(imageTokens, imageTokens * 100.0 / totalTokens))
            sb.append("               total           %8d tokens\n".format(totalTokens))
            sb.append("   estimated cost (with cache): ~%.0f units  (no cache %.0f, cache saves %.0f%%)\n".format(
                estCost, totalTokens * 1.0, (1 - estCost / totalTokens) * 100))
            sb.append("   of which: cache reads ~%.0f (%.0f%%), new writes ~%.0f (%.0f%%)\n\n".format(
                cachedCost, cachedCost * 100.0 / estCost, writtenCost, writtenCost * 100.0 / estCost))
        }
        println(sb)
    }
}
