package com.shlok.ezer.core.person

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenPersonTest {
    private val leo = Person("Leo", listOf("+91 91111 11111"), "1")
    private val miller = Person("Leo Miller", listOf("+91 92222 22222"), "2")
    private val open = OpenPerson("leo", "com.whatsapp", "good night", listOf(leo, miller), triggerId = "t", at = 1_000_000_000)

    @Test fun firstWhoThenWhetherToSend() {
        assertEquals(OpenPerson.Answer.Who(miller), open.read("2"))
        assertEquals(OpenPerson.Answer.Who(miller), open.read(" leo miller "))
        assertEquals(OpenPerson.Answer.Who(leo), open.read("+91 91111 11111"))
        assertEquals(OpenPerson.Answer.Drop, open.read("0"))
        val chosen = open.copy(chosen = miller)
        for (yes in listOf("1", "yes", "Send now", "ok!")) assertEquals(yes, OpenPerson.Answer.Send(miller), chosen.read(yes))
        assertEquals(OpenPerson.Answer.Drop, chosen.read("No."))
    }

    @Test fun anythingElseIsANewTask() {
        for (other in listOf("3", "-1", "what is the weather", "yes", "", "leo please")) assertEquals(other, null, open.read(other))
        assertEquals("A number from the first list sends nothing", null, open.copy(chosen = leo).read("2"))
        assertEquals(null, open.copy(chosen = leo).read("open maps"))
    }

    @Test fun itClosesAfterAWhile() {
        val hour = 60L * 60 * 1000
        assertTrue(open.openAt(open.at + 6 * 24 * hour))
        assertFalse(open.openAt(open.at + 8 * 24 * hour))
        assertTrue(open.answersInChat(open.at + 10 * hour))
        assertFalse("A bare number means something else by then", open.answersInChat(open.at + 30 * hour))
        assertEquals("One question for each plan and name", open.id, open.copy(said = "Leo", at = 5, text = "hi").id)
    }
}
