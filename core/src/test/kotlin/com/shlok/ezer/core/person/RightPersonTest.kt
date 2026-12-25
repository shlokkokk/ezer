package com.shlok.ezer.core.person

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RightPersonTest {
    private val nora = Person("Nora", listOf("+91 98765 43210"), "1")
    private val dash = Person("Nora -", listOf("+91 91234 56789"), "2")
    private val sam = Person("Sam", listOf("+1 555 010 2030"), "3")

    private fun check(title: String, task: String, vararg known: Person, chosen: Person? = null) =
        RightPerson.check(title, listOf(task), known.toList(), { chosen })

    @Test fun oneFitIsSentWithoutAsking() {
        assertEquals(PersonCheck.Fits, check("Nora -", "say hello to nora", dash, sam))
        assertEquals("Not in the contacts at all", PersonCheck.Fits, check("Leo Miller", "message leo", sam))
    }

    @Test fun twoFitsAreAskedEvenWhenOneIsExact() {
        for (title in listOf("Nora", "Nora -")) {
            val out = check(title, "say hello to nora", nora, dash, sam) as PersonCheck.Unclear
            assertEquals("nora", out.said)
            assertEquals("The open chat comes first", title, out.people.first().name)
            assertEquals(setOf(nora, dash), out.people.toSet())
        }
    }

    @Test fun theFullNameSaysWhichOne() {
        val smith = Person("Nora Smith", listOf("1"), "4")
        assertEquals(PersonCheck.Fits, check("Nora Smith", "text Nora Smith I am late", nora, dash, smith))
        val short = check("Nora", "text Nora Smith I am late", nora, smith) as PersonCheck.Unclear
        assertEquals(setOf(nora, smith), short.people.toSet())
    }

    @Test fun twoContactsWithTheSameNameAreTwoPeople() {
        val other = nora.copy(numbers = listOf("+91 90000 00000"), contact = "9")
        assertEquals(2, (check("Nora", "text nora hi", nora, other) as PersonCheck.Unclear).people.size)
        assertEquals("One contact seen in two places is one", PersonCheck.Fits, check("Nora", "text nora hi", nora, Person("Nora")))
    }

    @Test fun aNameThatOnlyComesCloseIsAsked() {
        val out = check("Nora", "text Noraa hello", nora, sam) as PersonCheck.Unclear
        assertEquals(listOf("noraa", true, listOf(nora)), listOf(out.said, out.similar, out.people))
        assertEquals("An ordinary word is no name", PersonCheck.Fits, check("Mark", "make sure my friend knows", Person("Mark", contact = "5")))
    }

    @Test fun nobodyNamedLeavesTheChatToTheTask() {
        for (task in listOf("answer the last message", "tell my friend I am home", "say hello to everyone")) assertEquals(task, PersonCheck.Fits, check("Nora", task, nora, dash))
        assertEquals("A common word in a title is no name", PersonCheck.Fits, check("The Boys", "send the photo", Person("The Girls", contact = "6")))
    }

    @Test fun aNumberCountsExactly() {
        assertEquals(PersonCheck.Fits, check("+91 98765 43210", "text 9876543210 hello"))
        assertEquals(PersonCheck.Fits, check("Nora", "text 98765 43210 hello", nora, dash))
        assertEquals(PersonCheck.Wrong("98765 43210", nora), check("Nora -", "text 98765 43210 hello", nora, dash))
        assertEquals(PersonCheck.Fits, check("Nora -", "text nora at 9123456789 hello", nora, dash))
        assertEquals("A number that is part of the message", PersonCheck.Fits, check("Sam", "tell Sam that her code is 98765 43210", sam, nora))
    }

    @Test fun everyNumberOfOnePersonIsTheirs() {
        val two = Person("Nora", listOf("+91 98765 43210", "+91 90000 00000"), "1")
        assertEquals(PersonCheck.Fits, check("Nora", "text +91 90000 00000 hello", two, dash))
        assertEquals("Two numbers, one person", PersonCheck.Fits, check("Nora", "text nora hello", two))
    }

    @Test fun anAnswerIsKept() {
        assertEquals(PersonCheck.Fits, check("Nora -", "text nora hi", nora, dash, chosen = dash))
        assertEquals(PersonCheck.Wrong("nora", dash), check("Nora", "text nora hi", nora, dash, chosen = dash))
        assertEquals("A chat that shows the number", PersonCheck.Fits, check("+91 91234 56789", "text +91 91234 56789 or nora", nora, dash, chosen = dash))
    }

    @Test fun onlyNamesOfAListCount() {
        val lines = listOf("Nora", "Nora -", "nora …", "Nora is coming to the party", "Nora Smith", "nora called", "Sam", "Nora")
        assertEquals(listOf("Nora", "Nora -", "nora …", "Nora Smith"), RightPerson.inList(lines, "nora").map { it.name })
        assertNull(RightPerson.said("Settings", listOf("text nora")))
    }

    @Test fun namesInEveryScript() {
        val a = Person("नोरा", listOf("1"), "7"); val b = Person("नोरा राव", listOf("2"), "8")
        assertEquals(setOf(a, b), (check("नोरा", "नोरा को नमस्ते बोलो", a, b) as PersonCheck.Unclear).people.toSet())
    }
}
