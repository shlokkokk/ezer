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
    private val nora = Person("Nora", listOf("+91 98765 43210"), "1")
    private val dash = Person("Nora -")

    @Test fun aChoiceIsKeptForItsNameAndApp() {
        val chosen = Chosen(dash, listOf(nora, dash))
        ChosenPeople(file).remember("nora", "com.chat", chosen)
        assertEquals(chosen, ChosenPeople(file).find("Nora", "com.chat"))
        assertNull(ChosenPeople(file).find("nora", "com.other"))
        ChosenPeople(file).remember("Nora", "com.chat", Chosen(nora, listOf(nora)))
        assertEquals("The new choice takes the place of the old one", listOf("Nora"), ChosenPeople(file).all().map { it.person.name })
    }

    @Test fun aForgottenChoiceIsGone() {
        val people = ChosenPeople(file)
        people.remember("nora", "com.chat", Chosen(nora, listOf(nora)))
        people.remember("leo", "com.chat", Chosen(Person("Leo"), emptyList()))
        people.forget(people.all().first { it.said == "nora" })
        assertEquals(listOf("leo"), ChosenPeople(file).all().map { it.said })
    }

    @Test fun aDamagedFileMeansAskingAgain() {
        file.parentFile!!.mkdirs(); file.writeText("{oops")
        assertEquals(emptyList<ChosenPeople.Choice>(), ChosenPeople(file).all())
        ChosenPeople(file).remember("nora", "com.chat", Chosen(nora, listOf(nora)))
        assertEquals(1, ChosenPeople(file).all().size)
    }
}
