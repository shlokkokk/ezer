package com.shlok.ezer.core.person

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RightPersonTest {
    private val pari = Person("Pari", listOf("+91 98765 43210"), "1")
    private val dash = Person("Pari -", listOf("+91 91234 56789"), "2")
    private val sam = Person("Sam", listOf("+1 555 010 2030"), "3")

    private fun check(title: String, task: String, vararg known: Person, chosen: Person? = null) =
        RightPerson.check(title, listOf(task), known.toList(), { chosen })

    @Test fun oneFitIsSentWithoutAsking() {
        assertEquals(PersonCheck.Fits, check("Pari -", "say hello to pari", dash, sam))
        assertEquals("Not in the contacts at all", PersonCheck.Fits, check("Ved Thakkar", "message ved", sam))
    }

    @Test fun twoFitsAreAskedEvenWhenOneIsExact() {
        for (title in listOf("Pari", "Pari -")) {
            val out = check(title, "say hello to pari", pari, dash, sam) as PersonCheck.Unclear
            assertEquals("pari", out.said)
            assertEquals("The open chat comes first", title, out.people.first().name)
            assertEquals(setOf(pari, dash), out.people.toSet())
        }
    }

    @Test fun theFullNameSaysWhichOne() {
        val shah = Person("Pari Shah", listOf("1"), "4")
        assertEquals(PersonCheck.Fits, check("Pari Shah", "text Pari Shah I am late", pari, dash, shah))
        val short = check("Pari", "text Pari Shah I am late", pari, shah) as PersonCheck.Unclear
        assertEquals(setOf(pari, shah), short.people.toSet())
    }

    @Test fun twoContactsWithTheSameNameAreTwoPeople() {
        val other = pari.copy(numbers = listOf("+91 90000 00000"), contact = "9")
        assertEquals(2, (check("Pari", "text pari hi", pari, other) as PersonCheck.Unclear).people.size)
        assertEquals("One contact seen in two places is one", PersonCheck.Fits, check("Pari", "text pari hi", pari, Person("Pari")))
    }

    @Test fun aNameThatOnlyComesCloseIsAsked() {
        val out = check("Pari", "text Parii hello", pari, sam) as PersonCheck.Unclear
        assertEquals(listOf("parii", true, listOf(pari)), listOf(out.said, out.similar, out.people))
        assertEquals("An ordinary word is no name", PersonCheck.Fits, check("Mark", "make sure my brother knows", Person("Mark", contact = "5")))
    }

    @Test fun nobodyNamedLeavesTheChatToTheTask() {
        for (task in listOf("answer the last message", "tell my mom I am home", "say hello to everyone")) assertEquals(task, PersonCheck.Fits, check("Pari", task, pari, dash))
        assertEquals("A common word in a title is no name", PersonCheck.Fits, check("The Boys", "send the photo", Person("The Girls", contact = "6")))
    }

    @Test fun aNumberCountsExactly() {
        assertEquals(PersonCheck.Fits, check("+91 98765 43210", "text 9876543210 hello"))
        assertEquals(PersonCheck.Fits, check("Pari", "text 98765 43210 hello", pari, dash))
        assertEquals(PersonCheck.Wrong("98765 43210", pari), check("Pari -", "text 98765 43210 hello", pari, dash))
        assertEquals(PersonCheck.Fits, check("Pari -", "text pari at 9123456789 hello", pari, dash))
        assertEquals("A number that is part of the message", PersonCheck.Fits, check("Sam", "tell Sam that her code is 98765 43210", sam, pari))
    }

    @Test fun everyNumberOfOnePersonIsTheirs() {
        val two = Person("Pari", listOf("+91 98765 43210", "+91 90000 00000"), "1")
        assertEquals(PersonCheck.Fits, check("Pari", "text +91 90000 00000 hello", two, dash))
        assertEquals("Two numbers, one person", PersonCheck.Fits, check("Pari", "text pari hello", two))
    }

    @Test fun anAnswerIsKept() {
        assertEquals(PersonCheck.Fits, check("Pari -", "text pari hi", pari, dash, chosen = dash))
        assertEquals(PersonCheck.Wrong("pari", dash), check("Pari", "text pari hi", pari, dash, chosen = dash))
        assertEquals("A chat that shows the number", PersonCheck.Fits, check("+91 91234 56789", "text +91 91234 56789 or pari", pari, dash, chosen = dash))
    }

    @Test fun onlyNamesOfAListCount() {
        val lines = listOf("Pari", "Pari -", "pari …", "Pari is coming to the party", "Pari Shah", "pari called", "Sam", "Pari")
        assertEquals(listOf("Pari", "Pari -", "pari …", "Pari Shah"), RightPerson.inList(lines, "pari").map { it.name })
        assertNull(RightPerson.said("Settings", listOf("text pari")))
    }

    @Test fun namesInEveryScript() {
        val a = Person("परी", listOf("1"), "7"); val b = Person("परी शाह", listOf("2"), "8")
        assertEquals(setOf(a, b), (check("परी", "परी को नमस्ते बोलो", a, b) as PersonCheck.Unclear).people.toSet())
    }
}
