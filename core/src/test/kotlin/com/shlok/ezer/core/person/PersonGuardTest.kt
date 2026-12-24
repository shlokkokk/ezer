package com.shlok.ezer.core.person

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.AskPort
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class PersonGuardTest {
    private val pari = Person("Pari", listOf("+91 98765 43210"), "1")
    private val dash = Person("Pari -", listOf("+91 91234 56789"), "2")
    private val twin = Person("Pari", listOf("+91 90000 00000"), "3")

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
        val phone = Phone(listOf(pari, dash)); val g = guard(phone, "say hello to pari") { it.first { o -> o.startsWith("Pari -") } }
        assertEquals(PersonVerdict.Elsewhere("pari", dash), g.check(chat("Pari"), "hello", true))
        assertEquals(listOf("Pari · +91 98765 43210", "Pari - · +91 91234 56789", "None of these"), questions.single().second)
        assertEquals(PersonVerdict.Go(), g.check(chat("Pari -"), "hello", true))
        assertEquals("Not asked again", PersonVerdict.Elsewhere("pari", dash), g.check(chat("Pari"), "hello", true))
        assertEquals(1, questions.size)
    }

    @Test fun aPlanAtNightLeavesTheQuestionOpenAndAsksNobody() = runTest {
        val phone = Phone(listOf(pari, dash)).apply { later = mutableListOf() }
        assertEquals(PersonVerdict.Unknown("pari", listOf(pari, dash), null, asksLater = true), guard(phone, "say hello to pari").check(chat("Pari"), "hello", false))
        assertEquals(listOf(OpenPerson("pari", "com.chat", "hello", listOf(pari, dash))), phone.later)
        assertEquals(0, questions.size)
    }

    @Test fun theOpenChatChosenIsAlsoTheYes() = runTest {
        val g = guard(Phone(listOf(pari, dash)), "say hello to pari") { it.first() }
        assertEquals(PersonVerdict.Go(chose = true), g.check(chat("Pari -"), "hello", true))
    }

    @Test fun theNextTaskRemembersUntilSomebodyNewFits() = runTest {
        val phone = Phone(listOf(pari, dash))
        guard(phone, "text pari hi") { it.first() }.check(chat("Pari -"), "hi", true)
        assertEquals(PersonVerdict.Go(), guard(phone, "text pari hi").check(chat("Pari -"), "hi", true))
        assertEquals(1, questions.size)
        guard(phone, "text the other pari hi").check(chat("Pari"), "hi", true)
        assertEquals("Another chat may be on purpose, so it is asked", 2, questions.size)
        phone.people += Person("Pari Shah", contact = "9")
        guard(phone, "text pari hi").check(chat("Pari -"), "hi", true)
        assertEquals("Somebody new", 3, questions.size)
    }

    @Test fun peopleOnlyTheAppKnowsCount() = runTest {
        val g = guard(Phone(emptyList()), "message ved good night")
        g.saw(listOf(list("Ved", "Ved Thakkar", "Sam")))
        assertEquals(PersonVerdict.Unknown("ved", listOf(Person("Ved"), Person("Ved Thakkar")), null), g.check(chat("Ved"), "good night", true))
        assertEquals("Somebody else's app", PersonVerdict.Go(), g.check(chat("Ved").copy(packageName = "com.other"), "good night", true))
    }

    @Test fun theAnswerItselfBecomesTheUsersWords() = runTest {
        for (pick in listOf(pari, dash, twin)) {
            val phone = Phone(listOf(pari, dash, twin)); val words = mutableListOf("text pari hello")
            val g = PersonGuard(phone, { words }, { emptyList() }) {
                object : AskPort {
                    override suspend fun awaitAnswer(prompt: String, options: List<String>?) = phone.option(pick).also { words += it; questions += prompt to options!! }
                }
            }
            questions.clear()
            g.check(chat("Pari"), "hello", true)
            g.opened("https://wa.me/" + pick.numbers.single().filter(Char::isDigit))
            assertEquals(pick.toString(), PersonVerdict.Go(), g.check(chat(pick.name), "hello", true))
            assertEquals(pick.toString(), 1, questions.size)
        }
    }

    @Test fun twoContactsWithOneNameAreToldApartByTheNumber() = runTest {
        val g = guard(Phone(listOf(pari, twin)), "text pari hi") { it.first { o -> "90000" in o } }
        assertEquals("The title proves nothing", PersonVerdict.Elsewhere("pari", twin), g.check(chat("Pari"), "hi", true))
        g.opened("https://wa.me/919000000000?text=hi%209876543210")
        assertEquals(PersonVerdict.Go(), g.check(chat("Pari"), "hi", true))
        g.saw(listOf(list("+91 98765 43210")))
        assertEquals("The other one was opened since", PersonVerdict.Elsewhere("pari", twin), g.check(chat("Pari"), "hi", true))
    }

    private fun planned(phone: Phone, task: String, vararg people: Person) = PersonGuard(phone, { listOf(task) }, { emptyList() }, people.toList()) { null }

    @Test fun aPlanDecidesOnlyAboutItsPeople() = runTest {
        val phone = Phone(listOf(pari, dash, Person("Mom", listOf("+91 95555 55555"), "7")))
        val g = planned(phone, "text pari hi, tell mom too, and post it in Family", dash)
        assertEquals(PersonVerdict.Go(planned = true), g.check(chat("Pari -"), "hi", false))
        assertEquals(PersonVerdict.Elsewhere("pari", dash), g.check(chat("Pari"), "hi", false))
        assertEquals("Named in the task and only one", PersonVerdict.Go(), g.check(chat("Mom"), "hi", false))
        assertEquals("A group the task names", PersonVerdict.Go(), g.check(chat("Family"), "hi", false))
        assertEquals("A contact nobody spoke of", PersonVerdict.Elsewhere("Mom", dash), planned(phone, "say hi", dash).check(chat("Mom"), "hi", false))
    }

    @Test fun aPlanWithOnlyANumberGoesOnlyToThatNumber() = runTest {
        val to = Person("+91 97777 77777", listOf("+91 97777 77777"))
        val g = planned(Phone(listOf(Person("Ved", listOf("+91 96666 66666"), "4"))), "text ved good night", to)
        assertEquals(PersonVerdict.Elsewhere("ved", to), g.check(chat("Ved"), "hi", false))
        assertEquals(PersonVerdict.Go(planned = true), g.check(chat("+91 97777 77777"), "hi", false))
    }

    @Test fun whoAPlanMeansIsSettledWhenItIsMade() = runTest {
        val phone = Phone(listOf(pari, dash, Person("Mom", listOf("+91 95555 55555"), "7")))
        assertEquals("Mom", guard(phone, "").settle("mom")?.name)
        assertEquals("No question for one that fits", 0, questions.size)
        assertEquals(dash, guard(phone, "") { it[1] }.settle("pari"))
        assertEquals(null, guard(phone, "") { "None of these" }.settle("pari"))
        assertEquals("Nobody there", null, guard(phone, "").settle("pari"))
        assertEquals("Almost", "Mom", guard(phone, "") { it[0] }.settle("mum")?.name)
        assertEquals("Not in the contacts", null, guard(phone, "").settle("ved"))
        assertEquals("Mom", guard(phone, "").settle("95555 55555")?.name)
        assertEquals(Person("+91 97777 77777", listOf("+91 97777 77777")), guard(phone, "").settle("+91 97777 77777"))
    }

    @Test fun nothingIsAskedWhereNobodyCanAnswer() = runTest {
        val g = guard(Phone(listOf(pari, dash)), "text pari hi")
        assertEquals(PersonVerdict.Unknown("pari", listOf(pari, dash), null), g.check(chat("Pari"), "hi", false))
        assertEquals(0, questions.size)
    }

    @Test fun anAnswerInOwnWords() = runTest {
        val people = Phone(listOf(pari, dash))
        for ((said, chat) in listOf("2" to "Pari -", "pari -" to "Pari -", "9123456789" to "Pari -", "Pari" to "Pari")) {
            people.saved.clear()
            val g = guard(people, "text pari hi") { said }
            g.check(chat("Pari"), "hi", true)
            assertEquals(said, PersonVerdict.Go(), g.check(chat(chat), "hi", true))
        }
        people.saved.clear()
        assertEquals(PersonVerdict.Unknown("pari", listOf(pari, dash), "my cousin"), guard(people, "text pari hi") { "my cousin" }.check(chat("Pari"), "hi", true))
    }

    @Test fun aNumberSaysWhoItIs() = runTest {
        val phone = Phone(listOf(pari, dash))
        assertEquals("Two fit", 0, questions.size)
        guard(phone, "sms pari hi").check("+919876543210", "ezer:sms", "hi", true)
        assertEquals(1, questions.size)
        assertEquals(PersonVerdict.Go(), guard(phone, "sms 98765 43210 hi").check("+919876543210", "ezer:sms", "hi", true))
        assertEquals(PersonVerdict.Elsewhere("9876543210", pari), guard(phone, "sms 9876543210 hi").check("+919123456789", "ezer:sms", "hi", true))
    }

    @Test fun whoHimIsWasSaidBefore() = runTest {
        val g = guard(Phone(listOf(pari, dash)), "tell her I am late", earlier = listOf("text pari hi"))
        g.check(chat("Pari"), "I am late", true)
        assertEquals(1, questions.size)
        assertEquals("A number from before is not who it is now", PersonVerdict.Go(),
            guard(Phone(listOf(pari)), "answer the last message", earlier = listOf("text 91234 56789 hi")).check(chat("Pari"), "ok", true))
    }
}
