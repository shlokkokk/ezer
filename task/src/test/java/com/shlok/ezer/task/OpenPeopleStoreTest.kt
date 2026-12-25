package com.shlok.ezer.task

import com.shlok.ezer.core.person.OpenPerson
import com.shlok.ezer.core.person.Person
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OpenPeopleStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private var now = 1_000_000_000L
    private val leo = Person("Leo", listOf("+91 91111 11111"), "1")
    private fun store() = OpenPeopleStore(File(folder.root, "sub/open.json")) { now }
    private fun open(text: String = "hi", said: String = "leo") = OpenPerson(said, "com.whatsapp", text, listOf(leo), triggerId = "t", at = now)

    @Test fun theQuestionSurvivesARestartAndIsAskedOnce() {
        assertTrue(store().add(open()))
        assertFalse("The model tried the same again", store().add(open()))
        assertTrue("Another text is another message", store().add(open("bye")))
        assertEquals(listOf("bye"), store().all().map { it.open.text })
        now += 24L * 60 * 60 * 1000
        assertTrue("The next evening asks again", store().add(open("bye")))
        assertEquals(1, store().all().size)
    }

    @Test fun aSecondTapSendsNothingTwice() {
        store().add(open())
        val id = open().id
        assertEquals(leo, store().choose(id) { it.copy(chosen = leo) }?.chosen)
        assertEquals(leo, store().take(id)?.chosen)
        assertEquals(null, store().take(id))
        assertEquals(null, store().choose(id) { it })
    }

    @Test fun swipedAwayStaysOpenButHiddenAndOldOnesEnd() {
        store().add(open())
        store().hide(open().id)
        assertTrue(store().all().single().hidden)
        now += 8L * 24 * 60 * 60 * 1000
        assertEquals(emptyList<Any>(), store().all())
    }

    @Test fun aBrokenFileCountsAsEmpty() {
        File(folder.root, "sub").mkdirs(); File(folder.root, "sub/open.json").writeText("{")
        assertEquals(emptyList<Any>(), store().all())
        assertTrue(store().add(open()))
    }
}
