package com.shlok.ezer.capsule

import androidx.compose.ui.geometry.Rect
import com.shlok.ezer.cap.phone.a11y.HoldGesture
import com.shlok.ezer.i18n.EnglishTexts
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CapsuleVoiceTest {
    @get:Rule val texts = EnglishTexts()

    private val cancel = Rect(100f, 200f, 162f, 262f)
    private val edit = Rect(300f, 200f, 362f, 262f)

    @Test fun insideCancelCircleIsCancel() {
        assertEquals(CapsuleVoice.Drop.Cancel, CapsuleVoice.drop(130f, 230f, cancel, edit, slopPx = 14))
    }

    @Test fun justOutsideCancelCircleStillCancels() {
        assertEquals(CapsuleVoice.Drop.Cancel, CapsuleVoice.drop(90f, 230f, cancel, edit, slopPx = 14))
        assertEquals(CapsuleVoice.Drop.Cancel, CapsuleVoice.drop(130f, 272f, cancel, edit, slopPx = 14))
    }

    @Test fun farFromBothCirclesIsSend() {
        assertEquals(CapsuleVoice.Drop.Send, CapsuleVoice.drop(230f, 900f, cancel, edit, slopPx = 14))
        assertEquals(CapsuleVoice.Drop.Send, CapsuleVoice.drop(231f, 230f, cancel, edit, slopPx = 14))
    }

    @Test fun insideEditCircleIsEdit() {
        assertEquals(CapsuleVoice.Drop.Edit, CapsuleVoice.drop(330f, 230f, cancel, edit, slopPx = 14))
    }

    @Test fun circlesNotLaidOutYetMeanSend() {
        assertEquals(CapsuleVoice.Drop.Send, CapsuleVoice.drop(0f, 0f, Rect.Zero, Rect.Zero, slopPx = 14))
    }

    @Test fun smallMoveThenTimeoutIsHold() {
        val g = HoldGesture(slopPx = 8f)
        assertEquals(HoldGesture.Kind.Tap, g.down())
        assertEquals(HoldGesture.Kind.Tap, g.move(5f))
        assertEquals(HoldGesture.Kind.Hold, g.timeout())
        assertEquals(HoldGesture.Kind.Hold, g.move(200f))
    }

    @Test fun movedPastSlopFirstIsDragAndNeverHold() {
        val g = HoldGesture(slopPx = 8f)
        g.down()
        assertEquals(HoldGesture.Kind.Drag, g.move(20f))
        assertEquals(HoldGesture.Kind.Drag, g.timeout())
        assertEquals(HoldGesture.Kind.Drag, g.move(2f))
    }

    @Test fun newDownStartsOver() {
        val g = HoldGesture(slopPx = 8f)
        g.down()
        g.move(20f)
        assertEquals(HoldGesture.Kind.Tap, g.down())
        assertEquals(HoldGesture.Kind.Hold, g.timeout())
    }

    @Test fun sentNoteSaysWhatHappenedWithTheFirstWords() {
        assertEquals("Told the task: after 3 pm, …", CapsuleVoice.sent(CardInputKind.Steer, "after 3 pm, second class window seat"))
        assertEquals("Answered: tomorrow mor…", CapsuleVoice.sent(CardInputKind.Answer, "tomorrow morning"))
        assertEquals("Sent: weather now", CapsuleVoice.sent(CardInputKind.Continue, "weather now"))
        assertEquals("Sent: weather now", CapsuleVoice.sent(CardInputKind.Start, "weather now"))
    }

    @Test fun waitFiresWhenTheSessionNeverAnswers() = runTest {
        var fired = 0
        val wait = VoiceWait(backgroundScope) { fired++ }
        wait.arm(8_000)
        advanceTimeBy(7_999)
        runCurrent()
        assertEquals(0, fired)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, fired)
    }

    @Test fun waitCancelledByTheResultDoesNotFire() = runTest {
        var fired = 0
        val wait = VoiceWait(backgroundScope) { fired++ }
        wait.arm(8_000)
        advanceTimeBy(1_000)
        wait.cancel()
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(0, fired)
    }

    @Test fun armAgainRestartsTheWait() = runTest {
        var fired = 0
        val wait = VoiceWait(backgroundScope) { fired++ }
        wait.arm(8_000)
        advanceTimeBy(5_000)
        wait.arm(8_000)
        advanceTimeBy(7_999)
        runCurrent()
        assertEquals(0, fired)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, fired)
    }
}
