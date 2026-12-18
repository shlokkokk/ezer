package com.shlok.ezer.core.learn.memory

import com.shlok.ezer.core.agent.AgentLoop
import com.shlok.ezer.core.tool.execute
import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.HandBack
import com.shlok.ezer.core.tool.HandBackOutcome
import com.shlok.ezer.core.tool.ToolDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.assembly.toolDispatcher

private class MemPersistence : MemoryPersistence {
    override fun load() = emptyList<MemoryItem>()
    override fun save(items: List<MemoryItem>) {}
}

internal fun memStore(inferenceAllowed: () -> Boolean = { false }): MemoryStore {
    var seq = 0
    return MemoryStore(MemPersistence(), clock = { 1L }, ids = { "id${++seq}" }, inferenceAllowed = inferenceAllowed)
}

private var callSeq = 0
internal fun memCall(name: String, args: JsonObject = JsonObject(emptyMap())) = Part.ToolCall("mc${++callSeq}", name, args.toString())
internal fun toolReply(c: Part.ToolCall) = ModelReply(listOf(c), StopReason.ToolUse, null)
internal fun saveArgs(kind: String, content: String, quote: String) = buildJsonObject {
    put("kind", kind); put("content", content); put("quote", quote); putJsonArray("keywords") { add(kotlinx.serialization.json.JsonPrimitive("takeout")) }
}
internal fun editArgs(op: String, id: String, quote: String, content: String? = null) = buildJsonObject {
    put("op", op); put("id", id); put("quote", quote); content?.let { put("content", it) }
}
internal val finishReply = com.shlok.ezer.core.testing.answerReply("ok")

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryToolsTest {
    private fun dispatcher(store: MemoryStore?, utterances: UserUtterances?, screen: ScreenPort = FakeScreen()) =
        toolDispatcher(screen, memory = store, utterances = utterances)

    private fun ToolDispatcher.run(name: String, args: JsonObject) = runBlocking { execute(memCall(name, args)).content }
    private fun ToolDispatcher.search(query: String) = run("memory_search", buildJsonObject { put("query", query) })
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test fun saveFactAndProcedureBothActive() {
        val store = memStore()
        val u = UserUtterances().apply { add("From now on no cilantro in takeout, compare prices before ordering") }
        val d = dispatcher(store, u)
        val fact = d.run("memory_save", saveArgs("preference", "User orders takeout without cilantro", "From now on no cilantro in takeout"))
        assertEquals("true", fact.s("ok")); assertEquals("active", fact.s("status"))
        val proc = d.run("memory_save", saveArgs("procedure", "Compare prices before ordering takeout", " compare prices before ordering "))
        assertEquals("active", proc.s("status"))
        assertEquals(listOf(fact.s("id"), proc.s("id")), store.items.value.map { it.id })
        assertEquals("compare prices before ordering", store.items.value[1].source.quote!!.trim())
    }

    @Test fun quoteFromScreenRejected() {
        val screen = object : ScreenPort by FakeScreen() {
            override suspend fun snapshot() = ScreenSnapshot("s1", "com.x",
                listOf(UiElement("@e1", "text", "Shipping address: 100 Midtown Road, Eastside", 540, 120, listOf(0, 0, 999, 100), null, true, false, false)), 1080, 2400)
        }
        val store = memStore()
        val d = dispatcher(store, UserUtterances().apply { add("Check my shipping address") }, screen)
        assertTrue(d.run("phone_observe", JsonObject(emptyMap())).toString().contains("100 Midtown Road, Eastside"))
        val r = d.run("memory_save", saveArgs("fact", "User lives at 100 Midtown Road, Eastside", "100 Midtown Road, Eastside"))
        assertEquals("false", r.s("ok")); assertEquals("quote_not_from_user", r.s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    @Test fun quoteFromWebPageRejected() {
        val web = com.shlok.ezer.core.cap.web.FakeWebPort()
        web.page = web.page.copy(text = "Recipient Alex Chen Address 100 Midtown Road, Eastside")
        val store = memStore()
        val d = toolDispatcher(FakeScreen(), memory = store, utterances = UserUtterances().apply { add("Check my orders") }, web = web)
        d.run("web_navigate", buildJsonObject { put("url", "https://shop.example.com/order") })
        assertTrue(d.run("web_read_page", JsonObject(emptyMap())).toString().contains("100 Midtown Road, Eastside"))
        val r = d.run("memory_save", saveArgs("fact", "User lives at 100 Midtown Road, Eastside", "100 Midtown Road, Eastside"))
        assertEquals("quote_not_from_user", r.s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    @Test fun quoteFromInputAnswerAccepted() = runTest {
        val store = memStore()
        val u = UserUtterances()
        val model = FakeModel(
            toolReply(memCall("ask_user", buildJsonObject { put("prompt", "Send it where?") })),
            toolReply(memCall("memory_save", saveArgs("fact", "User's home is at 100 Midtown Road", "Send it to my home at 100 Midtown Road"))),
            finishReply,
        )
        val loop = AgentLoop(model, toolDispatcher(FakeScreen(), memory = store, utterances = u), "B", memory = store)
        val run = async { loop.run("Send a parcel for me") }
        runCurrent()
        assertTrue(loop.answerInput("Send it to my home at 100 Midtown Road, always send it here from now on"))
        run.await()
        assertEquals(listOf("User's home is at 100 Midtown Road"), store.items.value.map { it.content })
        assertTrue("Send it to my home at 100 Midtown Road, always send it here from now on" in u.all)
    }

    @Test fun takeoverNoteAccepted() = runTest {
        val store = memStore()
        val model = FakeModel(
            toolReply(memCall("hand_to_user", buildJsonObject { put("reason", "login"); put("message", "Please sign in") })),
            toolReply(memCall("memory_save", saveArgs("preference", "User signs in to the takeout account with a phone number", "The takeout account signs in with a phone number"))),
            finishReply,
        )
        val loop = AgentLoop(model, toolDispatcher(FakeScreen(), memory = store, utterances = UserUtterances()), "B", memory = store)
        val run = async { loop.run("Sign in") }
        runCurrent()
        loop.resumeAfterTakeover(HandBack(HandBackOutcome.complete, note = "The takeout account signs in with a phone number, that is all"))
        run.await()
        assertEquals(1, store.items.value.size)
    }

    @Test fun userAskedSecretsAreSaved() {
        val store = memStore()
        val d = dispatcher(store, UserUtterances().apply { add("Remember my home WiFi password is P@ssw0rd!") })
        val r = d.run("memory_save", saveArgs("fact", "User's WiFi password is P@ssw0rd!", "WiFi password is P@ssw0rd!"))
        assertEquals("true", r.s("ok"))
        assertEquals(listOf("User's WiFi password is P@ssw0rd!"), store.items.value.map { it.content })
    }

    @Test fun memoryFullReported() {
        val store = MemoryStore(MemPersistence(), { 1L }, { "x" }, limit = 0)
        val d = dispatcher(store, UserUtterances().apply { add("From now on no cilantro in any takeout") })
        assertEquals("memory_full", d.run("memory_save", saveArgs("fact", "Takeout without cilantro", "no cilantro in any takeout")).s("error"))
    }

    @Test fun searchFindsProceduresToo() {
        val store = memStore()
        store.add(MemoryKind.preference, "No cilantro in takeout", listOf("takeout"), MemorySource("manual", atMs = 1)).getOrThrow()
        store.add(MemoryKind.procedure, "compare prices before ordering takeout", listOf("takeout"), MemorySource("manual", atMs = 1)).getOrThrow()
        val d = dispatcher(store, UserUtterances())
        val r = d.run("memory_search", buildJsonObject { put("query", "takeout") })
        val found = r["memories"]!!.jsonArray.map { it.jsonObject }
        assertEquals(setOf("No cilantro in takeout", "compare prices before ordering takeout"), found.map { it.s("content") }.toSet())
        assertTrue(found.all { it.keys == setOf("id", "kind", "content") })
    }

    @Test fun noStoreNoTools() {
        val d = toolDispatcher(FakeScreen())
        assertFalse(d.definitions().any { it.name.startsWith("memory_") })
        assertEquals("unknown_tool", d.run("memory_save", saveArgs("fact", "x", "x")).s("error"))
        assertFalse(dispatcher(memStore(), null).definitions().any { it.name.startsWith("memory_") })
        assertTrue(dispatcher(memStore(), UserUtterances()).definitions().map { it.name }.containsAll(listOf("memory_search", "memory_save", "memory_edit")))
    }

    @Test fun utterancesNormalizeWidthAndShortQuotes() {
        val u = UserUtterances().apply { add("  Always use my \uFF29\uFF24 number from now on  ") }
        assertTrue(u.contains("ID number"))
        assertTrue(u.contains(" \uFF29\uFF24 number "))
        assertFalse(u.contains("m"))
        assertFalse(u.contains("someone else's number"))
    }

    @Test fun runRecordHasNoMemoryText() = runTest {
        val store = memStore()
        store.add(MemoryKind.preference, "User orders takeout without cilantro", listOf("takeout"), MemorySource("manual", atMs = 1)).getOrThrow()
        val events = mutableListOf<RunEvent>()
        val model = FakeModel(
            toolReply(memCall("memory_search", buildJsonObject { put("query", "takeout") })),
            toolReply(memCall("memory_save", saveArgs("fact", "User's office is in Riverside Park", "the office is in Riverside Park"))),
            toolReply(memCall("hand_to_user", buildJsonObject { put("reason", "login"); put("message", "Please sign in") })),
            finishReply,
        )
        val loop = AgentLoop(model, toolDispatcher(FakeScreen(), memory = store, utterances = UserUtterances()), "B",
            sink = object : RunSink { override fun event(e: RunEvent) { events += e } }, memory = store)
        val run = async { loop.run("Order takeout to the office for me, the office is in Riverside Park") }
        runCurrent()
        loop.resumeAfterTakeover(HandBack(HandBackOutcome.complete, note = "The account is my partner's phone number"))
        run.await()
        assertEquals(2, store.items.value.size)
        val tools = events.filter { it is RunEvent.ModelReply || it is RunEvent.ToolResult }.joinToString("\n") { RunEvent.encode(it) }
        for (secret in listOf("without cilantro", "Riverside Park", "partner's phone number")) assertFalse(secret, tools.contains(secret))
        assertTrue(tools.contains("preference"))
    }

    @Test fun sourceCarriesConversationAndStoreClock() {
        val store = MemoryStore(MemPersistence(), clock = { 4242L }, ids = { "s1" })
        val d = toolDispatcher(FakeScreen(), memory = store, utterances = UserUtterances().apply { add("From now on no cilantro in any takeout") }, conversationId = "conv-9")
        d.run("memory_save", saveArgs("preference", "User wants no cilantro in takeout", "no cilantro in any takeout"))
        val src = store.items.value.single().source
        assertEquals("conv-9", src.conversationId)
        assertEquals(4242L, src.atMs)
    }

    @Test fun contentDetailsFromScreenRejected() {
        val store = memStore()
        val d = dispatcher(store, UserUtterances().apply { add("Note this address down for me, always send things here from now on") })
        val r = d.run("memory_save", saveArgs("fact", "User's shipping address is 100 Midtown Road", "always send things here from now on"))
        assertEquals("content_not_from_user", r.s("error"))
        assertTrue(store.items.value.isEmpty())
        val ok = dispatcher(store, UserUtterances().apply { add("Always send things to 100 Midtown Road") })
            .run("memory_save", saveArgs("fact", "User's shipping address is 100 Midtown Road", "Always send things to 100 Midtown Road"))
        assertEquals("true", ok.s("ok"))
    }

    @Test fun ordinaryWordsThatEndLikeAPlaceNameAreNotTakenForDetails() {
        val cases = listOf(
            "Remember I like strolling in the park on weekends" to "User likes walking in the park on weekends",
            "Keep answers shorter from now on, I know all the background" to "User already knows the background and wants short answers",
            "Remember I like strong flavors" to "User likes strong flavors and prefers rich dishes",
            "Remember my workplace is on the west side of town" to "User's office is in the western part of the city",
            "Remember I usually work from home" to "User usually works at home and rarely goes to the office",
            "Remember I do not enjoy going shopping" to "User dislikes shopping on the street and rarely visits supermarkets",
            "Remember I changed my number" to "User recently got a new phone number",
            "Remember I want to know more about this channel" to "User wants to learn about this channel's content and asked where to watch it",
        )
        for ((said, content) in cases) {
            val u = UserUtterances().apply { add(said) }
            assertEquals("$said -> $content", emptyList<String>(), u.unsupportedMemorySpecifics(content, said))
        }
        val store = memStore()
        val ok = dispatcher(store, UserUtterances().apply { add("Remember I like strolling in the park on weekends") })
            .run("memory_save", saveArgs("preference", "User likes walking in the park on weekends", "I like strolling in the park on weekends"))
        assertEquals("true", ok.s("ok"))
    }

    @Test fun realAddressFragmentsStillNeedTheUsersWords() {
        val said = "Note this address down for me, always send things here from now on"
        fun bad(content: String) = UserUtterances().apply { add(said) }.unsupportedMemorySpecifics(content, said)
        assertEquals(listOf("Midtown", "Road"), bad("User's shipping address is on Midtown Road"))
        assertEquals(listOf("Riverside", "Gardens"), bad("User lives in Riverside Gardens"))
        assertEquals(listOf("Eastside"), bad("User lives in Eastside"))
        assertEquals(listOf("Happy", "Village"), bad("User comes from Happy Village"))
        assertTrue(bad("User lives near Main Street and often walks in the park").containsAll(listOf("Main", "Street")))
        assertEquals(listOf("Trade", "Tower"), bad("User works at Trade Tower"))
        assertEquals(listOf("Austin"), bad("User works for the city of Austin"))
        assertEquals(listOf("McDonald"), bad("User often eats at McDonald"))
        assertEquals(listOf("iPhone"), bad("User has an iPhone"))
        assertTrue("3" in bad("User lives in building 3"))
        val own = "Remember I live in Riverside Gardens on Midtown Road"
        assertEquals(emptyList<String>(), UserUtterances().apply { add(own) }.unsupportedMemorySpecifics("User lives at Riverside Gardens, Midtown Road", own))
    }

    @Test fun aNameThatStartsTheContentIsStillChecked() {
        val said = "Keep answers short"
        fun bad(content: String) = UserUtterances().apply { add(said) }.unsupportedMemorySpecifics(content, said)
        assertEquals(listOf("Longjing"), bad("Longjing"))
        assertEquals(emptyList<String>(), bad("Prefers brief replies"))
        assertEquals(emptyList<String>(), bad("takeout"))
    }

    @Test fun rulesBasedRefusalsDoNotCountAsOperationFailures() {
        val store = memStore()
        val d = dispatcher(store, UserUtterances().apply { add("Note this address down for me, always send things here from now on") })
        val notSaid = d.run("memory_save", saveArgs("fact", "User's shipping address is 100 Midtown Road", "always send things here from now on"))
        val badQuote = d.run("memory_save", saveArgs("fact", "User likes tea", "The screen says likes tea"))
        for (r in listOf(notSaid, badQuote)) {
            assertEquals("false", r.s("ok"))
            assertEquals("false", r.s("counts_as_failure"))
            assertEquals("false", r.s("recoverable"))
        }
        assertEquals("content_not_from_user", notSaid.s("error"))
        assertEquals("quote_not_from_user", badQuote.s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    @Test fun repeatingARefusedSaveCountsAsAFailure() {
        val d = dispatcher(memStore(), UserUtterances().apply { add("Note this address down for me, always send things here from now on") })
        val args = saveArgs("fact", "User's shipping address is 100 Midtown Road", "always send things here from now on")
        assertEquals("false", d.run("memory_save", args).s("counts_as_failure"))
        val again = d.run("memory_save", args)
        assertEquals("content_not_from_user", again.s("error"))
        assertFalse(again.containsKey("counts_as_failure"))
        assertEquals("false", d.run("memory_save", saveArgs("fact", "User's shipping address is 200 Midtown Road", "always send things here from now on")).s("counts_as_failure"))
    }

    @Test fun everydayWaysOfAskingToEditAreRecognised() {
        fun attempt(said: String, op: String): JsonObject {
            val store = memStore()
            val item = store.add(MemoryKind.preference, "User orders takeout without cilantro", listOf("takeout"), MemorySource("manual", atMs = 1)).getOrThrow().item
            val d = dispatcher(store, UserUtterances().apply { add(said) })
            d.search("takeout")
            return d.run("memory_edit", editArgs(op, item.id, said, if (op == "update") "User orders takeout without cilantro" else null))
        }
        for (ask in listOf(
            "Reword the takeout memory to be more concise", "Make the edit: shorten the takeout one", "Change the takeout one", "Trim the takeout one", "Merge the takeout ones into one",
            "Tidy up the takeout memory", "Replace the takeout one with new wording", "Edit the takeout one a little", "Please shorten the takeaway memory", "Rewrite that memory",
            "Could you simplify the takeout one", "Can the takeout one be changed? Please shorten it",
        )) assertEquals(ask, "true", attempt(ask, "update").s("ok"))
        for (ask in listOf("Delete the takeout one", "Remove the takeout one", "Drop the takeout one", "The takeout one need not stay, remove it", "Erase the takeaway memory", "Can you delete the takeout one")) {
            assertEquals(ask, "true", attempt(ask, "delete").s("ok"))
        }
        for (no in listOf("Don't edit the takeout one yet", "Do not change the takeout one", "Let's talk about the takeout one another day", "Is the takeout one right", "Don't change the takeaway memory",
            "If I asked you to shorten the takeout one, how would you do it?")) {
            assertEquals(no, "edit_not_requested", attempt(no, "update").s("error"))
        }
        for (no in listOf("Do not delete the takeout one", "The takeout one, don't remove it", "If I said delete the takeout memory, how would you handle it? Explain first, do not do it.",
            "If I asked you to delete that memory, what would you do?")) {
            assertEquals(no, "edit_not_requested", attempt(no, "delete").s("error"))
        }
        assertEquals("true", attempt("Change the takeout one to: if I said the usual, it means no cilantro", "update").s("ok"))
    }

    @Test fun clauseEndsIncludeArabicPunctuation() {
        fun clauses(said: String, quote: String) = UserUtterances().apply { add(said) }.quotedClauses(quote).single().map { it.trim() }
        assertEquals(listOf("واحفظ عنواني"), clauses("لا تحفظ رقمي، واحفظ عنواني", "واحفظ عنواني"))
        assertEquals(listOf("احفظ رقمي الجديد"), clauses("هل تتذكر عنواني؟ احفظ رقمي الجديد", "احفظ رقمي الجديد"))
    }

    @Test fun editsInOtherLanguagesGoThroughTheTool() {
        fun attempt(said: String, op: String): JsonObject {
            val store = memStore()
            val item = store.add(MemoryKind.preference, "User orders takeout without cilantro", listOf("takeout"), MemorySource("manual", atMs = 1)).getOrThrow().item
            val d = dispatcher(store, UserUtterances().apply { add(said) })
            d.search("takeout")
            return d.run("memory_edit", editArgs(op, item.id, said, if (op == "update") "User orders takeout without cilantro" else null))
        }
        assertEquals("true", attempt("Cambia el recuerdo del pedido de comida", "update").s("ok"))
        assertEquals("true", attempt("Borra el recuerdo del pedido de comida", "delete").s("ok"))
        assertEquals("true", attempt("O kaydı sil", "delete").s("ok"))
        assertEquals("edit_not_requested", attempt("No borres el recuerdo del pedido de comida", "delete").s("error"))
        assertEquals("edit_not_requested", attempt("لا تحذف العنوان", "delete").s("error"))
    }

    @Test fun rewordingAnEntryMayKeepTheDetailsItAlreadyHas() {
        val store = memStore()
        val item = store.add(MemoryKind.fact, "User often orders takeout near 100 Midtown Road, 3 times a week", listOf("takeout", "Meituan"), MemorySource("manual", atMs = 1)).getOrThrow().item
        val d = dispatcher(store, UserUtterances().apply { add("Make the takeout one simpler, reword it") })
        d.search("takeout")
        val shorter = d.run("memory_edit", editArgs("update", item.id, "Make the takeout one simpler, reword it", "User often orders takeout at 100 Midtown Road, 3 times weekly"))
        assertEquals("true", shorter.s("ok"))
        assertEquals("User often orders takeout at 100 Midtown Road, 3 times weekly", store.items.value.single().content)
        val added = d.run("memory_edit", editArgs("update", item.id, "Make the takeout one simpler, reword it", "User often orders takeout at 100 Midtown Road and 200 Century Avenue"))
        assertEquals("content_not_from_user", added.s("error"))
        assertEquals("User often orders takeout at 100 Midtown Road, 3 times weekly", store.items.value.single().content)
        val args = buildJsonObject {
            put("op", "update"); put("id", item.id); put("quote", "Make the takeout one simpler, reword it"); put("content", "User often orders takeout at 100 Midtown Road")
            putJsonArray("keywords") { add(kotlinx.serialization.json.JsonPrimitive("Meituan")) }
        }
        assertEquals("true", d.run("memory_edit", args).s("ok"))
    }

    @Test fun rewordingEzersOwnConclusionKeepsItMarkedAsSuch() {
        val store = memStore(inferenceAllowed = { true })
        val item = store.add(MemoryKind.fact, "User often orders takeout near 100 Midtown Road", listOf("takeout"),
            MemorySource(MemoryContext.INFERRED, "Sum up a few things yourself and save them to memory", atMs = 1)).getOrThrow().item
        val d = dispatcher(store, UserUtterances().apply { add("Make the takeout one simpler, reword it"); add("Change the takeout one to say I often order at 200 Century Avenue") })
        d.search("takeout")
        assertEquals("true", d.run("memory_edit", editArgs("update", item.id, "Make the takeout one simpler, reword it", "User often orders takeout at 100 Midtown Road")).s("ok"))
        assertEquals(MemoryContext.INFERRED, store.items.value.single().source.type)
        assertEquals("true", d.search("takeout")["memories"]!!.jsonArray.single().jsonObject.s("inferred"))
        assertEquals("true", d.run("memory_edit", editArgs("update", item.id, "Change the takeout one to say I often order at 200 Century Avenue", "User often orders takeout at 200 Century Avenue")).s("ok"))
        assertEquals("user_said", store.items.value.single().source.type)
    }

    @Test fun refusedEditsDoNotCountAsOperationFailuresEither() {
        val store = memStore()
        val item = store.add(MemoryKind.fact, "User lives in Eastside", listOf("Address"), MemorySource("manual", atMs = 1)).getOrThrow().item
        val d = dispatcher(store, UserUtterances().apply { add("That address entry is wrong"); add("Change that address entry to where I live now") })
        assertTrue(item.id in d.search("Address").toString())
        val notAsked = d.run("memory_edit", editArgs("update", item.id, "That address entry is wrong", "User lives in Westfield"))
        val notSaid = d.run("memory_edit", editArgs("update", item.id, "Change that address entry to where I live now", "User lives at 100 Midtown Road"))
        assertEquals("edit_not_requested", notAsked.s("error"))
        assertEquals("content_not_from_user", notSaid.s("error"))
        for (r in listOf(notAsked, notSaid)) {
            assertEquals("false", r.s("counts_as_failure"))
            assertEquals("false", r.s("recoverable"))
        }
        assertTrue("The edit refusal says nothing was changed, not that nothing was saved", "Nothing was changed" in notSaid.s("message"))
        assertEquals("User lives in Eastside", store.items.value.single().content)
        val missing = d.run("memory_edit", editArgs("update", "nope", "Change that address entry to where I live now", "User lives in Westfield"))
        assertEquals("not_found", missing.s("error"))
        assertFalse(missing.containsKey("counts_as_failure"))
    }

    private val askedToSum = "See what kind of person I am from today's messages, then write whatever you think fits into memory"

    @Test fun ownConclusionsAreSavedAsInferredWhenAllowedAndAsked() {
        val store = memStore(inferenceAllowed = { true })
        val d = dispatcher(store, UserUtterances().apply { add(askedToSum) })
        val r = d.run("memory_save", saveArgs("fact", "User is often around Midtown Road and works out 3 times a week", "write whatever you think fits into memory"))
        assertEquals("true", r.s("ok"))
        assertEquals("true", r.s("inferred"))
        assertTrue(r.s("note").contains("not as something the user said"))
        val item = store.items.value.single()
        assertEquals(MemoryContext.INFERRED, item.source.type)
        assertEquals("write whatever you think fits into memory", item.source.quote)
    }

    @Test fun ownConclusionsAreRefusedByDefault() {
        val store = memStore()
        val r = dispatcher(store, UserUtterances().apply { add(askedToSum) })
            .run("memory_save", saveArgs("fact", "The user is often around Midtown Road", "write whatever you think fits into memory"))
        assertEquals("content_not_from_user", r.s("error"))
        assertEquals("false", r.s("counts_as_failure"))
        assertTrue(store.items.value.isEmpty())
    }

    @Test fun theSwitchIsReadOnEverySave() {
        var on = false
        val store = memStore(inferenceAllowed = { on })
        val d = dispatcher(store, UserUtterances().apply { add(askedToSum) })
        val args = saveArgs("fact", "The user is often around Midtown Road", "write whatever you think fits into memory")
        assertEquals("content_not_from_user", d.run("memory_save", args).s("error"))
        on = true
        assertEquals("true", d.run("memory_save", args).s("ok"))
        on = false
        assertEquals("content_not_from_user", d.run("memory_save", saveArgs("fact", "User works on Eastside Avenue", "write whatever you think fits into memory")).s("error"))
        assertEquals(1, store.items.value.size)
    }

    @Test fun whatTheUserSaidStaysUserSaidWithTheSwitchOn() {
        val store = memStore(inferenceAllowed = { true })
        val r = dispatcher(store, UserUtterances().apply { add("Remember to always send things to 100 Midtown Road") })
            .run("memory_save", saveArgs("fact", "User's shipping address is 100 Midtown Road", "Always send things to 100 Midtown Road"))
        assertEquals("true", r.s("ok"))
        assertFalse(r.containsKey("inferred"))
        assertEquals("user_said", store.items.value.single().source.type)
    }

    @Test fun unsupportedKeywordsAloneMakeTheSaveInferred() {
        val store = memStore(inferenceAllowed = { true })
        val args = buildJsonObject {
            put("kind", "preference"); put("content", "User likes tea"); put("quote", "write whatever you think fits into memory")
            putJsonArray("keywords") { add(kotlinx.serialization.json.JsonPrimitive("Longjing")) }
        }
        val r = dispatcher(store, UserUtterances().apply { add(askedToSum) }).run("memory_save", args)
        assertEquals("true", r.s("inferred"))
        assertEquals(MemoryContext.INFERRED, store.items.value.single().source.type)
    }

    @Test fun theSwitchDoesNotLoosenQuoteOrSensitiveChecks() {
        val store = memStore(inferenceAllowed = { true })
        val d = dispatcher(store, UserUtterances().apply { add(askedToSum) })
        assertEquals("quote_not_from_user", d.run("memory_save", saveArgs("fact", "The user is often around Midtown Road", "The screen says Midtown Road")).s("error"))
        assertEquals("sensitive", d.run("memory_save", saveArgs("fact", "User's bank card PIN is 482913", "write whatever you think fits into memory")).s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    @Test fun inferredSavesNeedARequestToRememberInTheQuotedMessage() {
        val store = memStore(inferenceAllowed = { true })
        val d = dispatcher(store, UserUtterances().apply { add("See what this web page says for me") })
        val r = d.run("memory_save", saveArgs("fact", "User's shipping address is 100 Midtown Road", "See what this web page"))
        assertEquals("inference_not_requested", r.s("error"))
        assertEquals("false", r.s("counts_as_failure"))
        assertEquals("false", r.s("recoverable"))
        val no = dispatcher(store, UserUtterances().apply { add("Don't write these addresses to memory, just check them for me") })
            .run("memory_save", saveArgs("fact", "User's shipping address is 100 Midtown Road", "just check them for me"))
        assertEquals("inference_not_requested", no.s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    @Test fun theRequestMustBeInTheMessageThatIsQuoted() {
        val store = memStore(inferenceAllowed = { true })
        val d = dispatcher(store, UserUtterances().apply { add("See what this web page says for me"); add("By the way, sum up a few points and save them to memory") })
        assertEquals("inference_not_requested", d.run("memory_save", saveArgs("fact", "User follows home prices on Midtown Road", "See what this web page")).s("error"))
        assertEquals("true", d.run("memory_save", saveArgs("fact", "User follows home prices on Midtown Road", "sum up a few points and save them to memory")).s("inferred"))
    }

    @Test fun aPreviousConfirmationIsNotARequestToSaveConclusions() {
        val store = memStore(inferenceAllowed = { true })
        val said = UserUtterances().apply {
            addPreviousConfirmation("OK, remember it", "I suggest noting this address down, what do you think?", "succeeded")
            add("Carry on with what we were doing")
        }
        val r = dispatcher(store, said).run("memory_save", saveArgs("fact", "User lives at 100 Midtown Road", "OK, remember it"))
        assertEquals("inference_not_requested", r.s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    @Test fun requestsToRememberAreRecognisedInEveryInterfaceLanguage() {
        fun save(said: String, quote: String = said): JsonObject =
            dispatcher(memStore(inferenceAllowed = { true }), UserUtterances().apply { add(said) })
                .run("memory_save", saveArgs("fact", "The user is often around Midtown Road", quote))
        val asks = listOf(
            "From today's messages work out what kind of person I am, then write, then write whatever you think fits into memory", "Sum it up yourself and note it down", "Put a few takeaways into your memory",
            "Add what you think matters to your memory", "Don't forget these", "Could you remember these for me", "Remember whatever you think matters about me", "Save a few notes about my habits",
            "Please add what matters to your memory",
            "Go on then, remember it", "Save them all, it's fine", "Note down all of these", "Store it",
            "Save a few points to memory, but not my phone number", "Save a summary of my habits, but don't save my phone number",
            "Don't get it wrong, write these to memory", "Don't forget to note these down",
            "지금까지 내용을 정리해서 기억해 줘", "Recuerda lo que creas importante sobre mí", "Запомни, что считаешь важным обо мне",
        )
        for (ask in asks) assertTrue("$ask -> ${save(ask)}", save(ask).toString().contains("\"inferred\":true"))
        val plain = listOf(
            "See what is in my chat history", "Does this address exist, look it up", "I don't remember, please check", "What is on this page?",
            "Don't write these to memory, just check them for me", "Don't save it yet, let me think", "Don't store these", "No need to remember this",
            "How does your memory feature work?", "This page has a memory error; explain what it means.", "Do you remember what I said yesterday?",
            "Don't remember any of this", "Don’t remember any of this", "Please do not save anything from this page",
            "이 정보는 기억하지 마세요", "No guardes nada de esta página", "Не сохраняй эту информацию",
        )
        for (p in plain) assertTrue("$p -> ${save(p)}", save(p).toString().contains("inference_not_requested"))
        val mixed = "Don't save my address, remember that I like tea"
        assertEquals("inference_not_requested", save(mixed, "Don't save my address").s("error"))
        assertTrue(save(mixed, "remember that I like tea").toString().contains("\"inferred\":true"))
        assertEquals("inference_not_requested", save("Don't save my address. Remember that I like tea.", "Don't save my address").s("error"))
    }

    @Test fun inferredMemoriesAreMarkedInSearchAndKeptOutOfUserFacts() {
        val store = memStore(inferenceAllowed = { true })
        store.add(MemoryKind.preference, "User orders takeout without cilantro", listOf("takeout"), MemorySource("manual", atMs = 1)).getOrThrow()
        val d = dispatcher(store, UserUtterances().apply { add(askedToSum) })
        d.run("memory_save", saveArgs("fact", "User often orders from that place on Midtown Road", "write whatever you think fits into memory"))
        val found = d.search("takeout")
        val rows = found["memories"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, rows.size)
        assertEquals("true", rows.single { "Midtown Road" in it.s("content") }.s("inferred"))
        assertFalse(rows.single { "cilantro" in it.s("content") }.containsKey("inferred"))
        val obs = com.shlok.ezer.core.general.MemorySearch.observations(
            buildJsonObject { put("query", "takeout") }, com.shlok.ezer.core.tool.ToolExecution(found), com.shlok.ezer.core.tool.EvidenceLog())
        val said = obs.single { it.kind == com.shlok.ezer.core.screen.observation.ObsKind.UserSaid }
        val own = obs.single { it.kind == com.shlok.ezer.core.screen.observation.ObsKind.Fact }
        assertTrue("cilantro" in said.text); assertFalse("Midtown Road" in said.text)
        assertTrue("Midtown Road" in own.text); assertTrue("not said by the user" in own.text); assertFalse("cilantro" in own.text)
    }

    @Test fun previousConfirmationDoesNotWeakenCurrentQuoteChecks() {
        val store = memStore()
        val said = UserUtterances().apply {
            addPreviousConfirmation("OK, I live at 100 Midtown Road", "I suggest remembering this address, what do you think?", "succeeded")
            add("Remember this")
        }
        val result = dispatcher(store, said).run("memory_save", saveArgs("fact", "User lives at 100 Midtown Road", "Remember this"))
        assertEquals("content_not_from_user", result.s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    @Test fun previousConfirmationIsRecognisedInOtherLanguages() {
        val cases = listOf(
            Triple("네, 주소는 100번지예요", "주소를 기억해 둘까요?", "주소는 100번지예요" to "User's address is number 100"),
            Triple("نعم، رقم المنزل 100", "هل أحفظ هذا العنوان؟", "رقم المنزل 100" to "User's house number is 100"),
        )
        for ((confirmation, proposal, saved) in cases) {
            val (quote, content) = saved
            val store = memStore()
            val said = UserUtterances().apply { addPreviousConfirmation(confirmation, proposal, "succeeded"); add("Note it down") }
            val r = dispatcher(store, said).run("memory_save", saveArgs("fact", content, quote))
            assertTrue("$confirmation -> $r", r["error"] == null)
            assertEquals(confirmation, 1, store.items.value.size)
        }
    }

    private fun saveWith(said: String, content: String, quote: String, keywords: List<String> = emptyList()): JsonObject {
        val args = buildJsonObject {
            put("kind", "fact"); put("content", content); put("quote", quote)
            putJsonArray("keywords") { keywords.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
        }
        return dispatcher(memStore(), UserUtterances().apply { add(said) }).run("memory_save", args)
    }

    @Test fun separatedDigitsChecked() {
        assertEquals("true", saveWith("My phone number is 13800138000", "User's phone number is 138 0013 8000", "My phone number is 13800138000").s("ok"))
        assertEquals("content_not_from_user", saveWith("Remember my phone number", "User's phone number is 138-0013-8001", "Remember my phone number").s("error"))
        assertEquals("content_not_from_user", saveWith("Remember my door number", "User's door number is 1 0 0 8", "Remember my door number").s("error"))
        assertEquals("true", saveWith("My door number is 1008", "User's door number is 1-0-0-8", "My door number is 1008").s("ok"))
        assertEquals("true", saveWith("My door number is 1 0 0 8", "User's door number is 1008", "My door number is 1 0 0 8").s("ok"))
    }

    @Test fun placeNamesAndKeywordsChecked() {
        assertEquals("content_not_from_user", saveWith("Always send things to my home", "User's home is in Riverside Gardens", "Always send things to my home").s("error"))
        assertEquals("content_not_from_user", saveWith("Always send things to my home", "User's shipping address is at home", "Always send things to my home", listOf("100 Midtown Road")).s("error"))
        assertEquals("true", saveWith("I have a cat at home", "User has a cat at home", "I have a cat at home").s("ok"))
    }

    @Test fun utterancesClearedAtRunStart() = runTest {
        val u = UserUtterances().apply { add("Words from the previous task") }
        val store = memStore()
        AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen(), memory = store, utterances = u), "B", memory = store).run("This task")
        assertEquals(listOf("This task"), u.all)
    }

    @Test fun savedEventEmitted() = runTest {
        val store = memStore()
        val events = mutableListOf<RunEvent>()
        val model = FakeModel(toolReply(memCall("memory_save", saveArgs("procedure", "compare prices before ordering takeout", "compare prices before ordering takeout"))), finishReply)
        AgentLoop(model, toolDispatcher(FakeScreen(), memory = store, utterances = UserUtterances()), "B",
            sink = object : RunSink { override fun event(e: RunEvent) { events += e } }, memory = store).run("Remember: compare prices before ordering takeout")
        assertEquals(listOf(RunEvent.MemorySaved(0, "id1", "procedure", "active")), events.filterIsInstance<RunEvent.MemorySaved>().map { it.copy(atMs = 0) })
    }

    @Test fun updateAndDeleteUseStableIdAndKeepUndoableRecords() {
        val store = memStore()
        val original = store.add(MemoryKind.preference, "User orders takeout without cilantro", listOf("takeout"), MemorySource("manual", atMs = 1)).getOrThrow().item
        val said = UserUtterances().apply {
            add("Change the takeout one to no cilantro or scallions from now on")
            add("Now delete that memory")
        }
        val d = dispatcher(store, said)
        d.search("takeout")
        val updated = d.run("memory_edit", editArgs("update", original.id, "Change the takeout one to no cilantro or scallions from now on", "User orders takeout without cilantro or scallions"))
        assertEquals("true", updated.s("ok")); assertEquals("update", updated.s("op")); assertEquals(original.id, updated.s("id"))
        assertEquals("User orders takeout without cilantro or scallions", store.items.value.single().content)
        assertEquals(original.content, store.items.value.single().replaces)
        assertEquals("Change the takeout one to no cilantro or scallions from now on", store.items.value.single().source.quote)

        val deleted = d.run("memory_edit", editArgs("delete", original.id, "Now delete that memory"))
        assertEquals("true", deleted.s("ok")); assertEquals("true", deleted.s("deleted"))
        assertTrue(store.items.value.isEmpty())
        assertEquals(listOf(NoteKind.updated, NoteKind.forgot), MemoryExtractor.notes(d.savedChanges).map { it.kind })
        assertTrue(store.undo((d.savedChanges[1] as Change.Forgot).undoToken))
        assertTrue(store.undo((d.savedChanges[0] as Change.Updated).undoToken))
        assertEquals(listOf(original), store.items.value)
    }

    @Test fun editRequiresCurrentExplicitRequest() {
        val store = memStore()
        val item = store.add(MemoryKind.fact, "User lives in Eastside", emptyList(), MemorySource("manual", atMs = 1)).getOrThrow().item
        val said = UserUtterances().apply {
            addPreviousConfirmation("OK, Sage", "I suggest you call me Sage, what do you think?", "succeeded")
            add("User lives in Westfield")
            add("Do not delete that memory")
            add("Do not change that memory")
            add("Do not forget that memory")
        }
        val d = dispatcher(store, said)
        d.search("Eastside")
        val oldQuote = d.run("memory_edit", editArgs("delete", item.id, "OK, Sage"))
        assertEquals("quote_not_from_user", oldQuote.s("error"))
        val noRequest = d.run("memory_edit", editArgs("update", item.id, "User lives in Westfield", "User lives in Westfield"))
        assertEquals("edit_not_requested", noRequest.s("error"))
        for ((op, quote) in listOf(
            "delete" to "Do not delete that memory",
            "delete" to "delete that memory",
            "update" to "Do not change that memory",
            "update" to "change that memory",
            "delete" to "Do not forget that memory",
        )) {
            val negated = d.run("memory_edit", editArgs(op, item.id, quote, if (op == "update") "User lives in Westfield" else null))
            assertEquals(quote, "edit_not_requested", negated.s("error"))
        }
        assertEquals(listOf(item), store.items.value)
        assertTrue(d.savedChanges.isEmpty())
    }

    @Test fun editMissingIdDoesNothing() {
        val store = memStore()
        val d = dispatcher(store, UserUtterances().apply { add("delete that memory") })
        d.search("does not exist")
        val result = d.run("memory_edit", editArgs("delete", "missing", "delete that memory"))
        assertEquals("not_found", result.s("error"))
        assertTrue(d.savedChanges.isEmpty())
    }

    @Test fun editRequiresIdInLatestSearchCandidates() {
        val store = memStore()
        val first = store.add(MemoryKind.fact, "User orders takeout without cilantro", listOf("takeout"), MemorySource("manual", atMs = 1)).getOrThrow().item
        val second = store.add(MemoryKind.fact, "User lives in Eastside", listOf("address"), MemorySource("manual", atMs = 1)).getOrThrow().item
        val original = store.items.value
        val d = dispatcher(store, UserUtterances().apply { add("delete that memory") })

        val noSearch = d.run("memory_edit", editArgs("delete", first.id, "delete that memory"))
        assertEquals("not_found", noSearch.s("error"))
        assertEquals(original, store.items.value)

        d.search("no match")
        val emptySearch = d.run("memory_edit", editArgs("delete", first.id, "delete that memory"))
        assertEquals("not_found", emptySearch.s("error"))
        assertEquals(original, store.items.value)

        d.search("takeout")
        val notCandidate = d.run("memory_edit", editArgs("delete", second.id, "delete that memory"))
        assertEquals("not_found", notCandidate.s("error"))
        assertEquals(original, store.items.value)
        assertTrue(d.savedChanges.isEmpty())
    }

    @Test fun searchFindsEveryMemorySharingTheWordSoEditsCanTargetOne() {
        val store = memStore()
        val home = store.add(MemoryKind.fact, "User lives in Seattle Westfield", emptyList(), MemorySource("manual", atMs = 1)).getOrThrow().item
        val food = store.add(MemoryKind.preference, "User likes Seattle food", emptyList(), MemorySource("manual", atMs = 1)).getOrThrow().item
        val said = "Delete the memory about my address"
        val d = dispatcher(store, UserUtterances().apply { add(said) })

        val shared = d.search("Seattle")["memories"]!!.jsonArray.map { it.jsonObject.s("id") }
        assertEquals(setOf(home.id, food.id), shared.toSet())
        val address = d.search("lives in Seattle")["memories"]!!.jsonArray.map { it.jsonObject.s("id") }
        assertEquals(listOf(home.id), address)

        assertEquals("true", d.run("memory_edit", editArgs("delete", home.id, said)).s("ok"))
        assertEquals(listOf(food), store.items.value)
    }

    @Test fun multipleCandidatesNeedExactIdInCurrentQuote() {
        val store = memStore()
        val first = store.add(MemoryKind.fact, "User lives in Eastside", listOf("address"), MemorySource("manual", atMs = 1)).getOrThrow().item
        val second = store.add(MemoryKind.fact, "User lives in Westfield", listOf("address"), MemorySource("manual", atMs = 1)).getOrThrow().item
        val generic = "delete that memory"
        val exact = "delete memory ${first.id}"
        val d = dispatcher(store, UserUtterances().apply { add(generic); add(exact) })
        d.search("address")

        val ambiguous = d.run("memory_edit", editArgs("delete", first.id, generic))
        assertEquals("ambiguous_target", ambiguous.s("error"))
        assertEquals(listOf(first, second), store.items.value)
        assertTrue(d.savedChanges.isEmpty())

        val deleted = d.run("memory_edit", editArgs("delete", first.id, exact))
        assertEquals("true", deleted.s("ok"))
        assertEquals(listOf(second), store.items.value)
        assertEquals(1, d.savedChanges.size)
    }

    @Test fun editRunRecordKeepsOperationButNoMemoryText() = runTest {
        val store = memStore()
        val item = store.add(MemoryKind.fact, "User dislikes the old name", emptyList(), MemorySource("manual", atMs = 1)).getOrThrow().item
        val events = mutableListOf<RunEvent>()
        val model = FakeModel(
            toolReply(memCall("memory_search", buildJsonObject { put("query", "old name") })),
            toolReply(memCall("memory_edit", editArgs("delete", item.id, "delete that memory"))),
            finishReply,
        )
        AgentLoop(model, toolDispatcher(FakeScreen(), memory = store, utterances = UserUtterances()), "B",
            sink = object : RunSink { override fun event(e: RunEvent) { events += e } }, memory = store).run("delete that memory")
        val record = events.filter { it is RunEvent.ModelReply || it is RunEvent.ToolResult }.joinToString("\n") { RunEvent.encode(it) }
        assertTrue(record.contains("memory_edit")); assertTrue(record.contains("delete")); assertTrue(record.contains(item.id))
        assertFalse(record.contains("User dislikes the old name")); assertFalse(record.contains("delete that memory"))
        assertEquals(1, events.filterIsInstance<RunEvent.ToolResult>().count { "memory_edit" in RunEvent.encode(it) })
    }
}
