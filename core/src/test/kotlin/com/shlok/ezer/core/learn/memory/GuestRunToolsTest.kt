package com.shlok.ezer.core.engine.memory

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.run.GUEST_VERBS
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.testing.answerReply
import com.shlok.ezer.core.testing.assertAnswered
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestRunToolsTest {
    private val owner = RunSpec(RunId("r"), "goal", "c")
    private fun names(d: ToolDispatcher) = d.definitions().map { it.name }.toSet()
    private fun guest() = toolDispatcher(FakeScreen(), memory = memStore(), utterances = UserUtterances(), runSpec = owner.copy(guest = true))

    @Test fun guestRunKeepsOnlyWhitelistedGeneralTools() {
        val ownerTools = names(toolDispatcher(FakeScreen(), memory = memStore(), utterances = UserUtterances(), runSpec = owner))
        assertTrue("memory_save" in ownerTools)

        val guest = guest()
        val verbs = guest.definitions().map { guest.index.verb(it.name) }
        assertTrue("guest tools: ${names(guest)}", verbs.isNotEmpty() && verbs.all { it in GUEST_VERBS })
    }

    @Test fun guestRunWithoutAnyScreenStillAnswers() = runTest {
        assertAnswered("Hello", AgentLoop(FakeModel(answerReply("Hello")), guest(), "B").run("Are you there"))
    }
}
