package com.shlok.ezer.calls

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallFarewellPlaybackTest {
    @Test fun naturalClosingCanFinishWithoutACallerFarewellButOnlyAfterPlayback() {
        val turn = CallFarewellPlayback()
        turn.afterPairedFlush()
        turn.callerFinal("time and address are both clear, OK", complete = true)
        turn.assistantFinal("Wednesday 2 pm, I noted it. Let's wrap up here.")
        assertNull(turn.takeFence())
        turn.audioStarted()
        turn.audio(4_800)
        turn.audioEnded()
        val fence = checkNotNull(turn.takeFence())
        assertFalse(fence.explicit)
        assertFalse(fence.reached(2, 4_800, 480, 2_879, fresh = true, routed = true))
        assertFalse(fence.reached(0, 4_800, 480, 2_880, fresh = true, routed = true))
        assertFalse(fence.reached(2, 4_800, 480, 2_880, fresh = false, routed = true))
        assertFalse(fence.reached(2, 4_800, 480, 2_880, fresh = true, routed = false))
        assertTrue(fence.reached(2, 4_800, 480, 2_880, fresh = true, routed = true))
        assertNull(turn.takeFence())
    }

    @Test fun agreedTimeGoodbyeAfterTheCallerConfirmsEndsTheCall() {
        val turn = CallFarewellPlayback()
        turn.afterPairedFlush()
        turn.callerFinal("no problem.", complete = true)
        turn.audioStarted()
        turn.audio(4_800)
        turn.assistantFinal("mm-hmm, OK. sure, thank you very much, see you Friday.")
        turn.audioEnded()
        assertNotNull(turn.takeFence())
    }

    @Test fun dialogueContinuesOnCourtesyQuestionsIncompleteSpeechAndInterruption() {
        val turn = CallFarewellPlayback()
        for ((caller, complete, reply) in listOf(
            Triple("thank you", true, "you are welcome, do you have any other questions?"),
            Triple("OK", true, "thank you very much."),
            Triple("let me consider it", true, "how about this."),
            Triple("goodbye", false, "OK, goodbye"),
            Triple("I have another question", true, "did you just say‘let's wrap up here’, right?"),
            Triple("how to end a sales call", true, "On a sales call you can say: thank you, goodbye."),
            Triple("for example", true, "For example, thank you very much, let's wrap up here."),
            Triple("what did he say just now", true, "They said thank you, let's wrap up here."),
        )) {
            turn.afterPairedFlush()
            turn.callerFinal(caller, complete)
            turn.audioStarted()
            turn.audio(480)
            turn.audioEnded()
            turn.assistantFinal(reply)
            assertNull(turn.takeFence())
        }
        turn.callerFinal("OK, goodbye", complete = true)
        turn.assistantFinal("OK, goodbye")
        turn.audioStarted()
        turn.audio(480)
        turn.cancelCandidate()
        turn.audioEnded()
        assertNull(turn.takeFence())
    }

    @Test fun explicitFarewellWorksWhenAudioEndsBeforeText() {
        val turn = CallFarewellPlayback()
        turn.callerFinal("OK, goodbye", complete = true)
        turn.audioStarted()
        turn.audio(480)
        turn.audioEnded()
        assertNull(turn.takeFence())
        turn.assistantFinal("OK, goodbye")
        val fence = turn.takeFence()
        assertNotNull(fence)
        assertTrue(checkNotNull(fence).explicit)
    }
}
