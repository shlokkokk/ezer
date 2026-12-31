package com.shlok.ezer.core.engine.memory

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryExtractorTest {
    private val source = { q: String -> MemorySource("user_said", q, "conv", 1L) }
    private fun reply(json: String) = ModelReply(listOf(Part.Text(json)), StopReason.EndTurn, null)

    private fun run(json: Any, utterances: List<String>, store: MemoryStore = memStore(), model: FakeModel = FakeModel(if (json is String) reply(json) else json)): Pair<List<Change>, MemoryStore> {
        val related = MemoryExtractor.related(utterances, store.items.value)
        return runBlocking { MemoryExtractor(model).extract(utterances, related, store, source) } to store
    }

    private fun storeWith(vararg contents: Pair<MemoryKind, String>) = memStore().apply {
        contents.forEach { (k, c) -> add(k, c, listOf("takeout"), MemorySource("manual", atMs = 0)).getOrThrow() }
    }

    @Test fun addsFactFromUserWords() {
        val (changes, store) = run("""{"ops":[{"op":"add","kind":"preference","content":"User orders takeout without cilantro","keywords":["takeout"],"quote":"from now on no cilantro in takeout"}]}""",
            listOf("Order takeout for me, and from now on no cilantro in takeout"))
        val added = changes.single() as Change.Added
        assertEquals("User orders takeout without cilantro", added.item.content)
        assertEquals("conv", added.item.source.conversationId)
        val note = MemoryExtractor.notes(changes).single()
        assertEquals(MemoryNote(NoteKind.added, added.item.id, added.undoToken, null), note)
        assertEquals("Remembered: User orders takeout without cilantro", note.text(store.items.value.single()))
        assertEquals("Remembered: a deleted memory", note.text(null))
        assertEquals(1, store.items.value.size)
    }

    @Test fun quoteNotInUtterancesDropped() {
        val (changes, store) = run("""{"ops":[{"op":"add","kind":"fact","content":"User's address is 100 Midtown Road","quote":"100 Midtown Road"}]}""", listOf("Track my parcel"))
        assertTrue(changes.isEmpty()); assertTrue(store.items.value.isEmpty())
    }

    @Test fun updateTargetsExistingAndKeepsBefore() {
        val store = storeWith(MemoryKind.preference to "User orders takeout without cilantro")
        val (changes, _) = run("""{"ops":[{"op":"update","target":"#1","kind":"preference","content":"User orders takeout without cilantro or scallions","quote":"from now on no scallions either"}]}""",
            listOf("Order takeout, and from now on no scallions either"), store)
        val u = changes.single() as Change.Updated
        assertEquals("User orders takeout without cilantro", u.before.content)
        assertEquals("User orders takeout without cilantro or scallions", store.items.value.single().content)
        assertEquals("Updated: User orders takeout without cilantro or scallions (was: User orders takeout without cilantro)", MemoryExtractor.notes(changes).single().text(store.items.value.single()))
    }

    @Test fun unknownTargetDropped() {
        val store = storeWith(MemoryKind.preference to "User orders takeout without cilantro")
        val (changes, _) = run("""{"ops":[{"op":"update","target":"#7","content":"User wants takeout spicy","quote":"make it spicy from now on"},{"op":"forget","target":"m1","quote":"forget the takeout stuff"}]}""",
            listOf("Order takeout, make it spicy from now on, forget the takeout stuff"), store)
        assertTrue(changes.isEmpty())
        assertEquals("User orders takeout without cilantro", store.items.value.single().content)
    }

    @Test fun forgetRemovesTargetAndIsUndoable() {
        val store = storeWith(MemoryKind.fact to "User has takeout delivered to the office")
        val (changes, _) = run("""{"ops":[{"op":"forget","target":"#1","quote":"forget that my takeout goes to the office"}]}""", listOf("Order takeout delivered home, forget that my takeout goes to the office"), store)
        val f = changes.single() as Change.Forgot
        assertTrue(store.items.value.isEmpty())
        assertEquals("Forgot a memory", MemoryExtractor.notes(changes).single().text(null))
        assertTrue(store.undo(f.undoToken))
        assertEquals(1, store.items.value.size)
    }

    @Test fun forgetWithoutForgetWordsIgnored() {
        val store = storeWith(MemoryKind.fact to "User has takeout delivered to the office")
        val (changes, _) = run("""{"ops":[{"op":"forget","target":"#1","quote":"takeout delivered home"}]}""", listOf("Order takeout delivered home"), store)
        assertTrue(changes.isEmpty()); assertEquals(1, store.items.value.size)
    }

    @Test fun oneOffParameterNotSaved() {
        val store = storeWith(MemoryKind.preference to "User orders takeout without cilantro")
        val (changes, _) = run("""{"ops":[{"op":"update","target":"#1","content":"User wants extra cilantro in takeout","quote":"extra cilantro this time"}]}""", listOf("Order takeout, extra cilantro this time"), store)
        assertTrue(changes.isEmpty())
        assertEquals("User orders takeout without cilantro", store.items.value.single().content)
    }

    @Test fun procedureIsRememberedRightAway() {
        val (changes, store) = run("""{"ops":[{"op":"add","kind":"procedure","content":"Compare prices at two places before ordering takeout","quote":"From now on compare prices before ordering takeout"}]}""", listOf("From now on compare prices before ordering takeout"))
        val a = changes.single() as Change.Added
        assertEquals(MemoryStatus.active, store.items.value.single().status)
        assertEquals(MemoryNote(NoteKind.added, a.item.id, a.undoToken, null), MemoryExtractor.notes(changes).single())
        assertEquals("Remembered: Compare prices at two places before ordering takeout", MemoryExtractor.notes(changes).single().text(store.items.value.single()))
    }

    @Test fun atMostFiveOps() {
        val ops = listOf("red", "orange", "yellow", "green", "cyan", "Blue", "purple").joinToString(",") { """{"op":"add","kind":"preference","content":"User likes ${it}","quote":"I like these"}""" }
        val (changes, _) = run("""{"ops":[$ops]}""", listOf("I like these"))
        assertEquals(5, changes.size)
    }

    @Test fun garbageJsonGivesNoChanges() {
        assertTrue(run("I do not think there is anything to remember", listOf("No cilantro in takeout from now on")).first.isEmpty())
        assertTrue(run("""{"ops":"nope"}""", listOf("No cilantro in takeout from now on")).first.isEmpty())
    }

    @Test fun modelErrorGivesNoChanges() {
        assertTrue(run(ModelError.Auth(), listOf("No cilantro in takeout from now on")).first.isEmpty())
    }

    @Test fun noUtterancesNoCall() {
        val model = FakeModel()
        assertTrue(runBlocking { MemoryExtractor(model).extract(emptyList(), emptyList(), memStore(), source) }.isEmpty())
        assertTrue(model.requests.isEmpty())
    }

    @Test fun promptContainsOnlyUserWords() {
        val store = storeWith(MemoryKind.preference to "User orders takeout without cilantro")
        val model = FakeModel(reply("""{"ops":[]}"""))
        run("", listOf("Order takeout for me", "Make it spicy"), store, model)
        val texts = model.requests.single().flatMap { it.parts }.filterIsInstance<Part.Text>().joinToString("\n") { it.text }
        assertEquals("What the user said this time:\n1. Order takeout for me\n2. Make it spicy\n\nExisting related memories:\n#1 [preference] User orders takeout without cilantro", texts)
        assertTrue(model.offeredTools.single().isEmpty())
        assertFalse(texts.contains("phone_observe"))
    }
}
