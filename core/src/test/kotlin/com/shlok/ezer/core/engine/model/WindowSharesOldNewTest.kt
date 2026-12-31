package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.agent.ContextBuilder
import com.shlok.ezer.core.agent.ContextKind
import com.shlok.ezer.core.engine.frontdesk.DeskBackground
import com.shlok.ezer.core.engine.frontdesk.LlmBrain
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.usage.RequestComposition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The page that shows what fills the window: the same shares as before, for a task and for the front desk. */
class WindowSharesOldNewTest {
    private fun Random.text(): String {
        val words = List(nextInt(1, 30)) { listOf("tea", "news", "एक", "天気", "\n", "[x]", "- a", "😀").random(this) }.joinToString(" ")
        return when (nextInt(12)) {
            0 -> ContextBuilder.envelope(ContextKind.entries.random(this), "source", words)
            1 -> LlmBrain.BACKGROUND_PREFIX + "\n" + DeskBackground.TASKS_HEADING + "\n" + words
            2 -> LlmBrain.BACKGROUND_PREFIX + "\n" + words + "\n" + DeskBackground.MEMORY_HEADING + "\n" + words
            3 -> LlmBrain.BACKGROUND_PREFIX + "\n" + words + "\n" + DeskBackground.miniAppsHeading() + "\n" + words + DeskBackground.MEMORY_HEADING
            4 -> LlmBrain.UPDATE_PREFIX + words
            5 -> LlmBrain.lateResultNote("desk_dispatch", words)
            else -> words
        }
    }

    @Test fun everyPartIsCountedInTheSamePlace() {
        val seen = LongArray(5)
        for (seed in 0 until 20_000) {
            val dice = Random(seed)
            val messages = List(dice.nextInt(1, 6)) {
                Message(Role.entries.random(dice), List(dice.nextInt(1, 4)) {
                    when (dice.nextInt(8)) {
                        0 -> Part.ToolCall("c", "tap", dice.text())
                        1 -> Part.ToolResult("c", dice.text(), false)
                        2 -> Part.Image("aa", width = dice.nextInt(0, 900), height = 700)
                        else -> Part.Text(dice.text())
                    }
                }, Author.entries.random(dice))
            }
            val tools = List(dice.nextInt(3)) { ToolSpec("t$it", dice.text(), "{}") }
            val before = RequestComposition.estimate("m", 1, 9, "rules", tools, messages).numbers()
            val now = compositionOf("m", 1, 9, "rules", tools, messages).numbers()
            // Each text is rounded up once, the old part did it for name and arguments.
            for (i in now.indices) assertTrue("$seed $before $now", kotlin.math.abs(before[i] - now[i]) <= messages.sumOf { it.parts.size } + tools.size)
            for (i in now.indices) if (now[i] > 0) seen[i]++
        }
        assertEquals("${seen.toList()}", 5, seen.count { it > 1_000 })
    }

    private fun RequestComposition.numbers() = listOf(instructions, dialogue, references, toolsAndMedia, runtime)
}
