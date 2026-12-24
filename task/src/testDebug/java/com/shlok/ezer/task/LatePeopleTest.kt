package com.shlok.ezer.task

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.shlok.ezer.core.person.OpenPerson
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.settings.ChosenPeople
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A plan at three at night, two people called Ved, and an answer in the morning. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LatePeopleTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val ved = Person("Ved", listOf("+91 91111 11111"), "1")
    private val thakkar = Person("Ved Thakkar", listOf("+91 92222 22222"), "2")
    private val third = Person("Ved", listOf("+91 93333 33333"), "3")
    private val fourth = Person("Vedant", listOf("+91 94444 44444"), "4")
    private val peer = ChannelPeer("telegram", "me", "chat")
    private val late = LatePeople(app)
    private fun open(vararg people: Person) = OpenPerson("ved", "com.whatsapp", "good night", people.toList(), threadId = "home", at = System.currentTimeMillis())

    private fun shown(): Notification? = notifications.activeNotifications.singleOrNull()?.notification
    private fun buttons() = shown()?.actions.orEmpty().map { "${it.title}" }
    private fun tap(button: String) = LatePeopleReceiver().onReceive(app, shadowOf(shown()!!.actions.first { "${it.title}" == button }.actionIntent).savedIntent)
    private fun started(): String? = shadowOf(app).nextStartedService?.getStringExtra(TaskService.EXTRA_GOAL)

    @Test fun pickedInTheMorningThenSentOnlyAfterAYes() {
        late.add(open(ved, thakkar), null)
        assertEquals("Message to ved not sent", shown()!!.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(listOf("Ved", "Ved Thakkar"), buttons())
        val pick = shown()!!.actions[1].actionIntent
        tap("Ved Thakkar")
        assertNull("Hours may have passed, so nothing goes out yet", started())
        assertEquals("Send it to Ved Thakkar now?", shown()!!.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Not asked next time", thakkar, ChosenPeople.get(app).find("ved", "com.whatsapp")?.person)
        LatePeopleReceiver().onReceive(app, shadowOf(pick).savedIntent)
        assertNull("The old button does not answer the new question", started())
        val send = shown()!!.actions.first().actionIntent
        tap("Send now")
        assertEquals("Send this message to Ved Thakkar, +91 92222 22222 in com.whatsapp: good night", started())
        assertNull(shown())
        LatePeopleReceiver().onReceive(app, shadowOf(send).savedIntent)
        assertNull("A second tap sends nothing twice", started())
    }

    @Test fun noMeansNothingIsSent() {
        late.add(open(ved, thakkar), null)
        tap("Ved"); tap("No")
        assertNull(started()); assertNull(shown())
    }

    @Test fun manyPeopleCanBeTypedAndTheSameNameShowsTheNumber() {
        late.add(open(ved, thakkar, third, fourth), null)
        assertEquals(listOf("Ved …1111", "Ved Thakkar", "Somebody else"), buttons())
        late.answered(open(ved).id, "9")
        assertEquals("Fits nobody, so the question stays", 3, buttons().size)
        late.answered(open(ved).id, "3")
        assertEquals("Send it to Ved now?", shown()!!.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(third, OpenPeopleStore.of(app).all().single().open.chosen)
    }

    @Test fun onlyTheUnlockedPhoneCanAnswerAndTheLockScreenNamesNobody() {
        late.add(open(ved, thakkar), null)
        assertTrue(shown()!!.actions.all { it.isAuthenticationRequired })
        assertTrue("Ved" !in shown()!!.publicVersion.extras.getString(Notification.EXTRA_TITLE).orEmpty())
    }

    @Test fun answeredInTheChatApp() {
        late.add(open(ved, thakkar), peer)
        assertNull("Something else is a new task", late.answeredInChat(peer, "m0", "what is the weather"))
        val ask = late.answeredInChat(peer, "m1", "2")!!
        assertTrue(ask, ask.startsWith("Send it to Ved Thakkar now?"))
        assertEquals("The same message again is not the yes", ask, late.answeredInChat(peer, "m1", "2"))
        assertNull(started())
        assertEquals("OK, doing it now.", late.answeredInChat(peer, "m2", "1"))
        val run: Intent = shadowOf(app).nextStartedService
        assertEquals("me", run.getStringExtra(TaskService.EXTRA_PEER_ID))
        assertNull("Nothing is open any more", late.answeredInChat(peer, "m3", "1"))
    }

    @Test fun aOneInTheChatStillAnswersTheQuestionThatStandsThere() {
        late.add(open(ved, thakkar), peer)
        tap("Ved Thakkar")
        val ask = late.answeredInChat(peer, "m1", "1")!!
        assertTrue(ask, ask.startsWith("Send it to Ved now?"))
        assertNull(started())
    }

    @Test fun swipedAwayDoesNotComeBackAfterARestart() {
        late.add(open(ved, thakkar), null)
        LatePeopleReceiver().onReceive(app, shadowOf(shown()!!.deleteIntent).savedIntent)
        notifications.cancelAll()
        late.showAll()
        assertNull(shown())
        assertEquals(1, OpenPeopleStore.of(app).all().size)
    }

    @Test fun aCallAndATextMessageAreNamedAsSuch() {
        assertEquals("Call Ved, +91 91111 11111", late.goal(open(ved).copy(app = "phone_calls", text = ""), ved))
        assertEquals("Send this text message (SMS) to Ved, +91 91111 11111: hi", late.goal(open(ved).copy(app = "ezer:phone_data", text = "hi"), ved))
        assertTrue("already sent" !in late.goal(open(ved).copy(text = "", goal = "send the photo to ved"), ved))
    }
}
