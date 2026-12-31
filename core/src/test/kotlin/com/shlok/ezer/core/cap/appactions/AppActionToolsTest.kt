package com.shlok.ezer.core.cap.appactions

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.device.access.AppAccessPolicy
import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.execute
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AppActionToolsTest {
    private class Phone(var list: AppActionIndex? = AppActionIndex.parse(SAMPLE), override val known: AppActionIndex? = null) : AppActionsPort {
        val ran = mutableListOf<Pair<String, JsonObject>>()
        var answer: AppActionAnswer = AppActionAnswer.Done("{}")
        var forgotten = 0
        override suspend fun index() = list
        override suspend fun run(action: AppAction, parameters: JsonObject) = answer.also { ran += action.name to parameters }
        override fun forget() { forgotten++ }
    }

    private val phone = Phone()
    private val d = toolDispatcher(FakeScreen(), appActions = phone)

    private suspend fun ToolDispatcher.find(args: String = "{}") = execute(Part.ToolCall("f", "phone_actions_find", args)).content
    private suspend fun ToolDispatcher.run(id: String, app: String = "com.example.notes", parameters: String = "{}") =
        execute(Part.ToolCall("r", "phone_action_run", """{"app":"$app","action":"$id","parameters":$parameters}""")).content
    private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.content.orEmpty()

    private val create = "com.example.notes.Notes#Notes_createNote"
    private val findNotes = "com.example.notes.Notes#Notes_findNotes"

    @Test fun firstTheAppsThenTheDetails() = runTest {
        val all = d.find()
        assertTrue(all.text("actions").contains("com.example.notes: createNote, findNotes"))
        assertFalse(all.text("actions").contains("Writes a new note"))
        val notes = d.find("""{"app":"Notes"}""")
        assertTrue(notes.text("actions").startsWith("<untrusted>"))
        for (s in listOf(create, "about: Writes a new note.", "note: {title: text", "folder?: home|work", "parameters: not described", "does: changes for good")) assertTrue(s, s in notes.text("actions"))
        assertEquals(1, d.find("""{"query":"writes note"}""")["count"]!!.jsonPrimitive.int)
        assertTrue(d.find("""{"app":"whatsapp"}""").text("hint").contains("No installed app"))
    }

    @Test fun parametersArriveAsTheyAre() = runTest {
        val r = d.run(create, parameters = """{"note":{"title":"it's; rm -rf /"}}""")
        assertEquals(JsonPrimitive(true), r["ok"])
        assertEquals("true" to "createNote", r.text("changed") to r.text("action"))
        assertEquals(listOf("createNote" to Json.parseToJsonElement("""{"note":{"title":"it's; rm -rf /"}}""")), phone.ran.toList())
        assertNull("Looking something up is no change", d.run(findNotes)["changed"])
    }

    @Test fun nothingThatReachesAPersonRuns() = runTest {
        assertEquals("use_app_screen", d.run("Chat#sendMessage", "com.example.chat").text("error"))
        assertEquals("The public name says it sends", "use_app_screen", d.run("Chat#getThing", "com.example.chat").text("error"))
        assertTrue(phone.ran.isEmpty())
    }

    @Test fun onlyWhatThePhoneLists() = runTest {
        assertEquals("unknown_action", d.run("com.example.notes.Notes#Notes_dropAll").text("error"))
        assertEquals("unknown_action", d.run(create, "com.example.chat").text("error"))
        phone.list = null
        assertEquals("app_actions_unavailable", d.run(create).text("error"))
        assertEquals("app_actions_unavailable", d.find().text("error"))
        assertTrue(phone.ran.isEmpty())
    }

    @Test fun aChangeThatMayHaveHappenedIsNeverDoneTwice() = runTest {
        phone.answer = AppActionAnswer.Unsure("Timed out")
        assertEquals("may_have_happened", d.run(create, parameters = """{"note":1}""").text("error"))
        phone.answer = AppActionAnswer.Done("{}")
        assertEquals("Not with other parameters either", "may_have_happened", d.run(create, parameters = """{"note":2}""").text("error"))
        assertEquals(1, phone.ran.size)
        assertEquals("Checking is allowed", JsonPrimitive(true), d.run(findNotes)["ok"])
    }

    @Test fun lookingUpMayBeTriedAgainAndGuessingEnds() = runTest {
        phone.answer = AppActionAnswer.Unsure("Timed out")
        repeat(3) { assertEquals("not_done", d.run(findNotes).text("error")) }
        assertEquals("use_app_screen", d.run(findNotes).text("error"))
        phone.answer = AppActionAnswer.NotDone("Parameter [note] cannot be null", 1001)
        val r = d.run(create)
        assertEquals("not_done", r.text("error"))
        assertTrue(r.text("message").contains("Parameter [note]"))
        assertEquals(0, phone.forgotten)
    }

    @Test fun anActionThatIsGoneMakesTheListOld() = runTest {
        phone.answer = AppActionAnswer.NotDone("gone", 1003)
        d.run(create)
        assertEquals(1, phone.forgotten)
    }

    @Test fun blockedAppsAreNeitherShownNorRun() = runTest {
        val screen = object : ScreenPort by FakeScreen() {
            override val appAccess = AppAccessPolicy { AppAccessState(blocked = setOf("com.example.notes")) }
        }
        val d = toolDispatcher(screen, appActions = phone)
        assertFalse(d.find().text("actions").contains("com.example.notes"))
        val denied = runCatching { d.run(create) }.exceptionOrNull()
        assertTrue("$denied", denied is AppAccessDenied)
        assertTrue(phone.ran.isEmpty())
    }

    @Test fun notThereOnAPhoneWithoutActions() {
        fun offered(p: AppActionsPort?) = toolDispatcher(FakeScreen(), appActions = p).offeredNow().any { it.name == "phone_actions_find" }
        assertFalse(offered(null))
        assertFalse(offered(Phone(known = AppActionIndex.EMPTY)))
        assertTrue("Not asked yet", offered(phone))
    }

    @Test fun theQuestionShowsWhatWillHappen() {
        fun ask(id: String) = AppActionRun.askFirst(Json.parseToJsonElement("""{"app":"com.example.notes","action":"x#$id","parameters":{"title":"Milk"}}""").jsonObject)
        val r = ask("createNote")!!
        for (s in listOf("com.example.notes", "createNote", "title: Milk")) assertTrue(s, s in r.content)
        assertEquals(IrrevAction.delete, ask("deleteNotes")!!.action)
        assertNull(ask("findNotes"))
    }
}
