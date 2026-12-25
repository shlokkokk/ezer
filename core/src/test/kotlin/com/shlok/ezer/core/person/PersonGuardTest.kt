package com.shlok.ezer.core.person

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.AskPort
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class PersonGuardTest {
    private val nora = Person("Nora", listOf("+91 98765 43210"), "1")
    private val dash = Person("Nora -", listOf("+91 91234 56789"), "2")
    private val twin = Person("Nora", listOf("+91 90000 00000"), "3")

    private class Phone(var people: List<Person>) : PeoplePort {
        val saved = HashMap<Pair<String, String>, Chosen>()
        override suspend fun contacts() = people
        override fun remembered(said: String, app: String) = saved[said to app]
        override fun remember(said: String, app: String, chosen: Chosen) { saved[said to app] = chosen }
        override fun question(said: String, similar: Boolean, text: String) = "Which $said? $text"
        override fun option(person: Person) = listOfNotNull(person.name, person.numbers.firstOrNull()).joinToString(" · ")
        override val nobody = "None of these"
        var later: MutableList<OpenPerson>? = null
        override fun leavesOpen(open: OpenPerson) = later?.add(open) == true
        override fun alwaysSend(people: List<Person>) = Triple("Always?", "Yes", "No")
        override fun secret(text: String) = Triple("Secret: $text", "Go on", "No")
        override fun outside(to: String, text: String) = Triple("Outside $to? $text", "Go on", "No")
    }

    private val questions = mutableListOf<Pair<String, List<String>>>()
    private fun guard(phone: Phone, task: String, earlier: List<String> = emptyList(), answer: (List<String>) -> String? = { null }) =
        PersonGuard(phone, { listOf(task) }, { earlier }) {
            object : AskPort {
                override suspend fun awaitAnswer(prompt: String, options: List<String>?): String? { questions += prompt to options!!; return answer(options) }
            }
        }

    private fun line(name: String, y: Int = 50) = UiElement("@$name$y", "text", name, 0, 0, listOf(100, y, 900, y + 40), null, false, false, false)
    private fun chat(title: String) = ScreenSnapshot("s", "com.chat", listOf(line(title), line("See you", 500)), 1080, 2400)
    private fun list(vararg names: String) = ScreenSnapshot("l", "com.chat", listOf(line("Chats")) + names.mapIndexed { i, n -> line(n, 200 + i * 60) }, 1080, 2400)

    @Test fun oneQuestionAndTheAnswerHoldsForTheTask() = runTest {
        val phone = Phone(listOf(nora, dash)); val g = guard(phone, "say hello to nora") { it.first { o -> o.startsWith("Nora -") } }
        assertEquals(PersonVerdict.Elsewhere("nora", dash), g.check(chat("Nora"), "hello", true))
        assertEquals(listOf("Nora · +91 98765 43210", "Nora - · +91 91234 56789", "None of these"), questions.single().second)
        assertEquals(PersonVerdict.Go(), g.check(chat("Nora -"), "hello", true))
        assertEquals("Not asked again", PersonVerdict.Elsewhere("nora", dash), g.check(chat("Nora"), "hello", true))
        assertEquals(1, questions.size)
    }

    @Test fun aPlanAtNightLeavesTheQuestionOpenAndAsksNobody() = runTest {
        val phone = Phone(listOf(nora, dash)).apply { later = mutableListOf() }
        assertEquals(PersonVerdict.Unknown("nora", listOf(nora, dash), null, asksLater = true), guard(phone, "say hello to nora").check(chat("Nora"), "hello", false))
        assertEquals(listOf(OpenPerson("nora", "com.chat", "hello", listOf(nora, dash))), phone.later)
        assertEquals(0, questions.size)
    }

    @Test fun theOpenChatChosenIsAlsoTheYes() = runTest {
        val g = guard(Phone(listOf(nora, dash)), "say hello to nora") { it.first() }
        assertEquals(PersonVerdict.Go(chose = true), g.check(chat("Nora -"), "hello", true))
    }

    @Test fun theNextTaskRemembersUntilSomebodyNewFits() = runTest {
        val phone = Phone(listOf(nora, dash))
        guard(phone, "text nora hi") { it.first() }.check(chat("Nora -"), "hi", true)
        assertEquals(PersonVerdict.Go(), guard(phone, "text nora hi").check(chat("Nora -"), "hi", true))
        assertEquals(1, questions.size)
        guard(phone, "text the other nora hi").check(chat("Nora"), "hi", true)
        assertEquals("Another chat may be on purpose, so it is asked", 2, questions.size)
        phone.people += Person("Nora Smith", contact = "9")
        guard(phone, "text nora hi").check(chat("Nora -"), "hi", true)
        assertEquals("Somebody new", 3, questions.size)
    }

    @Test fun peopleOnlyTheAppKnowsCount() = runTest {
        val g = guard(Phone(emptyList()), "message leo good night")
        g.saw(listOf(list("Leo", "Leo Miller", "Sam")))
        assertEquals(PersonVerdict.Unknown("leo", listOf(Person("Leo"), Person("Leo Miller")), null), g.check(chat("Leo"), "good night", true))
        assertEquals("Somebody else's app", PersonVerdict.Go(), g.check(chat("Leo").copy(packageName = "com.other"), "good night", true))
    }

    @Test fun theAnswerItselfBecomesTheUsersWords() = runTest {
        for (pick in listOf(nora, dash, twin)) {
            val phone = Phone(listOf(nora, dash, twin)); val words = mutableListOf("text nora hello")
            val g = PersonGuard(phone, { words }, { emptyList() }) {
                object : AskPort {
                    override suspend fun awaitAnswer(prompt: String, options: List<String>?) = phone.option(pick).also { words += it; questions += prompt to options!! }
                }
            }
            questions.clear()
            g.check(chat("Nora"), "hello", true)
            g.opened("https://wa.me/" + pick.numbers.single().filter(Char::isDigit))
            assertEquals(pick.toString(), PersonVerdict.Go(), g.check(chat(pick.name), "hello", true))
            assertEquals(pick.toString(), 1, questions.size)
        }
    }

    @Test fun twoContactsWithOneNameAreToldApartByTheNumber() = runTest {
        val g = guard(Phone(listOf(nora, twin)), "text nora hi") { it.first { o -> "90000" in o } }
        assertEquals("The title proves nothing", PersonVerdict.Elsewhere("nora", twin), g.check(chat("Nora"), "hi", true))
        g.opened("https://wa.me/919000000000?text=hi%209876543210")
        assertEquals(PersonVerdict.Go(), g.check(chat("Nora"), "hi", true))
        g.saw(listOf(list("+91 98765 43210")))
        assertEquals("The other one was opened since", PersonVerdict.Elsewhere("nora", twin), g.check(chat("Nora"), "hi", true))
    }

    private fun planned(phone: Phone, task: String, vararg people: Person) = PersonGuard(phone, { listOf(task) }, { emptyList() }, people.toList()) { null }

    @Test fun aPlanDecidesOnlyAboutItsPeople() = runTest {
        val phone = Phone(listOf(nora, dash, Person("Max", listOf("+91 95555 55555"), "7")))
        val g = planned(phone, "text nora hi, tell max too, and post it in Family", dash)
        assertEquals(PersonVerdict.Go(planned = true), g.check(chat("Nora -"), "hi", false))
        assertEquals(PersonVerdict.Elsewhere("nora", dash), g.check(chat("Nora"), "hi", false))
        assertEquals("Named in the task and only one", PersonVerdict.Go(), g.check(chat("Max"), "hi", false))
        assertEquals("A group the task names", PersonVerdict.Go(), g.check(chat("Family"), "hi", false))
        assertEquals("A contact nobody spoke of", PersonVerdict.Elsewhere("Max", dash), planned(phone, "say hi", dash).check(chat("Max"), "hi", false))
    }

    @Test fun aPlanWithOnlyANumberGoesOnlyToThatNumber() = runTest {
        val to = Person("+91 97777 77777", listOf("+91 97777 77777"))
        val g = planned(Phone(listOf(Person("Leo", listOf("+91 96666 66666"), "4"))), "text leo good night", to)
        assertEquals(PersonVerdict.Elsewhere("leo", to), g.check(chat("Leo"), "hi", false))
        assertEquals(PersonVerdict.Go(planned = true), g.check(chat("+91 97777 77777"), "hi", false))
    }

    @Test fun whoAPlanMeansIsSettledWhenItIsMade() = runTest {
        val phone = Phone(listOf(nora, dash, Person("Max", listOf("+91 95555 55555"), "7")))
        assertEquals("Max", guard(phone, "").settle("max")?.name)
        assertEquals("No question for one that fits", 0, questions.size)
        assertEquals(dash, guard(phone, "") { it[1] }.settle("nora"))
        assertEquals(null, guard(phone, "") { "None of these" }.settle("nora"))
        assertEquals("Nobody there", null, guard(phone, "").settle("nora"))
        assertEquals("Almost", "Max", guard(phone, "") { it[0] }.settle("mex")?.name)
        assertEquals("Not in the contacts", null, guard(phone, "").settle("leo"))
        assertEquals("Max", guard(phone, "").settle("95555 55555")?.name)
        assertEquals(Person("+91 97777 77777", listOf("+91 97777 77777")), guard(phone, "").settle("+91 97777 77777"))
    }

    @Test fun nothingIsAskedWhereNobodyCanAnswer() = runTest {
        val g = guard(Phone(listOf(nora, dash)), "text nora hi")
        assertEquals(PersonVerdict.Unknown("nora", listOf(nora, dash), null), g.check(chat("Nora"), "hi", false))
        assertEquals(0, questions.size)
    }

    @Test fun anAnswerInOwnWords() = runTest {
        val people = Phone(listOf(nora, dash))
        for ((said, chat) in listOf("2" to "Nora -", "nora -" to "Nora -", "9123456789" to "Nora -", "Nora" to "Nora")) {
            people.saved.clear()
            val g = guard(people, "text nora hi") { said }
            g.check(chat("Nora"), "hi", true)
            assertEquals(said, PersonVerdict.Go(), g.check(chat(chat), "hi", true))
        }
        people.saved.clear()
        assertEquals(PersonVerdict.Unknown("nora", listOf(nora, dash), "my cousin"), guard(people, "text nora hi") { "my cousin" }.check(chat("Nora"), "hi", true))
    }

    @Test fun aNumberSaysWhoItIs() = runTest {
        val phone = Phone(listOf(nora, dash))
        assertEquals("Two fit", 0, questions.size)
        guard(phone, "sms nora hi").check("+919876543210", "ezer:sms", "hi", true)
        assertEquals(1, questions.size)
        assertEquals(PersonVerdict.Go(), guard(phone, "sms 98765 43210 hi").check("+919876543210", "ezer:sms", "hi", true))
        assertEquals(PersonVerdict.Elsewhere("9876543210", nora), guard(phone, "sms 9876543210 hi").check("+919123456789", "ezer:sms", "hi", true))
    }

    @Test fun whoHimIsWasSaidBefore() = runTest {
        val g = guard(Phone(listOf(nora, dash)), "tell her I am late", earlier = listOf("text nora hi"))
        g.check(chat("Nora"), "I am late", true)
        assertEquals(1, questions.size)
        assertEquals("A number from before is not who it is now", PersonVerdict.Go(),
            guard(Phone(listOf(nora)), "answer the last message", earlier = listOf("text 91234 56789 hi")).check(chat("Nora"), "ok", true))
    }
}
