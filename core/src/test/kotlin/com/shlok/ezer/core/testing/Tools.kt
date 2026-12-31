package com.shlok.ezer.core.testing

import com.shlok.ezer.core.cap.sandbox.SANDBOX
import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.engine.assembly.recordedTools
import com.shlok.ezer.core.engine.web.WEB
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb

internal val TOOLS: ToolIndex get() = knownTools()

internal val RECORDED_TOOLS: ToolIndex get() = recordedTools()

internal fun verb(name: String): Verb? = TOOLS.verb(name)

internal val BATCHABLE: List<String> get() = TOOLS.names.filter { TOOLS[it]!!.batchable }

internal val WEB_TOOLS: Set<String> get() = TOOLS.names.filter { TOOLS[it]!!.capability == WEB }.toSet()
internal val SANDBOX_TOOLS: Set<String> get() = TOOLS.names.filter { TOOLS[it]!!.capability == SANDBOX }.toSet()

internal const val WEB_SCRIPT_TOOL = "web_script"
internal const val INTERACT_TOOL = "web_interact"

internal fun answerReply(text: String) =
    com.shlok.ezer.core.model.ModelReply(listOf(com.shlok.ezer.core.model.Part.Text(text)), com.shlok.ezer.core.model.StopReason.EndTurn, null)

internal fun assertAnswered(answer: String, end: com.shlok.ezer.core.agent.TaskState) {
    val s = end as? com.shlok.ezer.core.agent.TaskState.Succeeded ?: throw AssertionError("not succeeded: $end")
    org.junit.Assert.assertEquals(answer, s.answer)
    org.junit.Assert.assertTrue("$end", !s.doubtful && s.unconfirmed.isEmpty())
}
