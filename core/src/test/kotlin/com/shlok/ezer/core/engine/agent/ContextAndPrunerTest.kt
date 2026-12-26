package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.screen.observation.ObsForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextAndPrunerTest {
    @Test
    fun tokenEstimateUsesWideAndAsciiRatesAndImageFormula() {
        assertEquals(1000, TokenEstimate.image(0, 0))
        assertTrue(TokenEstimate.image(1500, 1000) == 2000)
        assertTrue(TokenEstimate.of("aaaa") == 1)
        assertTrue(TokenEstimate.of("\u4F60\u597D\u4E16\u754C") == 3)
    }

    @Test
    fun historyPrunerRespectsByFormAndUserMessages() {
        assertEquals(HistoryPruner.Strategy.Interface, HistoryPruner.BY_FORM[ObsForm.Interface])
        assertEquals(HistoryPruner.Strategy.IfBig, HistoryPruner.BY_FORM[ObsForm.Page])
        assertEquals(HistoryPruner.Strategy.Never, HistoryPruner.BY_FORM[ObsForm.UserSaid])

        val oldUser = Message(Role.User, listOf(Part.Text("user goal")), Author.User)
        val oldInterface = Message(
            Role.Tool,
            listOf(Part.ToolResult("c1", "{\"ok\":true,\"elements\":[{\"text\":\"a\"}]}", false)),
            Author.Ezer,
        )
        val olderInterface2 = Message(
            Role.Tool,
            listOf(Part.ToolResult("c2", "{\"ok\":true,\"elements\":[{\"text\":\"b\"}]}", false)),
            Author.Ezer,
        )
        val recentCall = Message(Role.Assistant, listOf(Part.ToolCall("c3", "tap", "{}")), Author.Ezer)
        val pruned = HistoryPruner.prune(
            listOf(oldUser, oldInterface, olderInterface2, recentCall),
            cut = HistoryPruner.LAST,
            formOf = { ObsForm.Interface },
        )
        assertEquals("user goal", (pruned[0].parts[0] as Part.Text).text)
        assertTrue((pruned[1].parts[0] as Part.ToolResult).content.contains("[pruned]"))
    }

    @Test
    fun contextCompressorFoldsAndRecoversPinnedMessages() {
        val limits = ContextLimits.of(window = 4_000, maxOutput = 1_000)
        val compressor = ContextCompressor(limits, keepRecent = 2)
        assertTrue(compressor.noteBudget() in 0..12_000)

        val pinned = Message(Role.User, listOf(Part.Text("PINNED RULE")), Author.Ezer)
        val msgs = mutableListOf(pinned)
        for (i in 1..10) {
            msgs += Message(Role.Assistant, listOf(Part.ToolCall("c$i", "observe", "{}")), Author.Ezer)
            msgs += Message(Role.Tool, listOf(Part.ToolResult("c$i", "x".repeat(600), false)), Author.Ezer)
        }
        val overflowed = compressor.overflow(msgs)
        assertTrue(overflowed.rewritten)
        assertTrue(overflowed.foldedSteps > 0)
        val recovered = ContextRecovery.ensure(overflowed.messages, listOf(pinned))
        assertTrue(recovered.any { m -> m.parts.any { it is Part.Text && it.text == "PINNED RULE" } })
    }

    @Test
    fun screenElementTablePacksRepeatedSchemaWhenWorthwhile() {
        val elements = (1..8).joinToString(",") { i ->
            "{\"ref\":\"@e$i\",\"role\":\"button\",\"name\":\"Item $i\",\"enabled\":true,\"clickable\":true}"
        }
        val raw = "{\"ok\":true,\"elements\":[$elements]}"
        assertTrue(raw.length in ScreenElementTable.MIN_LENGTH..ScreenElementTable.MAX_LENGTH)
        val packed = ScreenElementTable.text(raw)
        assertNotEquals(raw, packed)
        assertTrue(packed.contains("elementTables"))
        assertFalse(packed.contains("\"elements\":"))
    }

    @Test
    fun contextBuilderRespectsBudgetAndKindMetadata() {
        assertEquals(8_000, ContextBudget.DEFAULT_TOTAL)
        assertEquals(4_000, ContextBudget.DEFAULT_TASK)
        assertEquals(5_000, ContextBudget.DEFAULT_KNOWLEDGE)
        assertEquals(150, ContextBudget.DEFAULT_MIN_KEEP)
        assertEquals(ContextKind.PriorTurns, ContextKind.ofWire("prior_turns"))

        val builder = ContextBuilder(ContextBudget(total = 300, minKeep = 50))
        builder.add(ContextKind.PriorTurns, "word ".repeat(200))
        builder.add(ContextKind.Memory, "memory note")
        val built = builder.start()
        assertTrue(built.isNotEmpty())
        assertTrue(TokenEstimate.of(built) <= 310)
    }
}
