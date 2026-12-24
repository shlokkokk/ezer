package com.shlok.ezer.settings

import com.shlok.ezer.core.person.Chosen
import com.shlok.ezer.core.person.Person
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChosenPeopleTest {
    @get:Rule val temp = TemporaryFolder()
    private val file get() = File(temp.root, "settings/people.json")
    private val pari = Person("Pari", listOf("+91 98765 43210"), "1")
    private val dash = Person("Pari -")

    @Test fun aChoiceIsKeptForItsNameAndApp() {
        val chosen = Chosen(dash, listOf(pari, dash))
        ChosenPeople(file).remember("pari", "com.chat", chosen)
        assertEquals(chosen, ChosenPeople(file).find("Pari", "com.chat"))
        assertNull(ChosenPeople(file).find("pari", "com.other"))
        ChosenPeople(file).remember("Pari", "com.chat", Chosen(pari, listOf(pari)))
        assertEquals("The new choice takes the place of the old one", listOf("Pari"), ChosenPeople(file).all().map { it.person.name })
    }

    @Test fun aForgottenChoiceIsGone() {
        val people = ChosenPeople(file)
        people.remember("pari", "com.chat", Chosen(pari, listOf(pari)))
        people.remember("ved", "com.chat", Chosen(Person("Ved"), emptyList()))
        people.forget(people.all().first { it.said == "pari" })
        assertEquals(listOf("ved"), ChosenPeople(file).all().map { it.said })
    }

    @Test fun aDamagedFileMeansAskingAgain() {
        file.parentFile!!.mkdirs(); file.writeText("{oops")
        assertEquals(emptyList<ChosenPeople.Choice>(), ChosenPeople(file).all())
        ChosenPeople(file).remember("pari", "com.chat", Chosen(pari, listOf(pari)))
        assertEquals(1, ChosenPeople(file).all().size)
    }
}
