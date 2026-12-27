package com.shlok.ezer.task

import com.shlok.ezer.contracts.SteerNote
import com.shlok.ezer.contracts.SteerState
import org.junit.Assert.assertEquals
import org.junit.Test

class SteerJoinTest {
    private val notes = listOf(
        SteerNote("m1", "change it to check tomorrow", SteerState.Received),
        SteerNote("m2", "also check the day after tomorrow", SteerState.Received),
    )

    @Test fun interruptedReplyGoesToTheFirstSteerOfTheBatch() {
        val join = SteerJoin()
        join.interrupted("sunny today")
        val after = join.joined(join.joined(notes, "m1"), "m2")
        assertEquals(listOf(SteerState.Joined, SteerState.Joined), after.map { it.state })
        assertEquals(listOf("sunny today", null), after.map { it.interrupted })
    }

    @Test fun steerWithoutInterruptionOnlyChangesState() {
        val after = SteerJoin().joined(notes, "m2")
        assertEquals(listOf(SteerState.Received, SteerState.Joined), after.map { it.state })
        assertEquals(listOf(null, null), after.map { it.interrupted })
    }

    @Test fun interruptedReplyIsUsedOnce() {
        val join = SteerJoin()
        join.interrupted("sunny today")
        val first = join.joined(notes, "m1")
        val second = join.joined(first + SteerNote("m3", "forget it", SteerState.Received), "m3")
        assertEquals(listOf("sunny today", null, null), second.map { it.interrupted })
    }

    @Test fun finishedReplyGoesToTheFirstSteerAndIsUsedOnce() {
        val join = SteerJoin()
        join.finished("photosynthesis is……process.")
        val after = join.joined(join.joined(notes, "m1"), "m2")
        assertEquals(listOf("photosynthesis is……process.", null), after.map { it.finished })
        assertEquals(listOf(null, null), after.map { it.interrupted })
    }

    @Test fun remoteStatusExcludesLocalMessagesAndDistinguishesReceiptConsumptionAndDiscard() {
        val local = SteerNote("local", "phone-only text", SteerState.Joined)
        val remote = SteerNote("remote", "only today", SteerState.Received, remote = true)
        assertEquals(listOf(com.shlok.ezer.core.engine.remote.RemoteSteer("remote", "received")), remoteSteers(listOf(local, remote)))
        val joined = SteerJoin().joined(listOf(local, remote), "remote")
        assertEquals(listOf(com.shlok.ezer.core.engine.remote.RemoteSteer("remote", "joined")), remoteSteers(joined))
        assertEquals(listOf(com.shlok.ezer.core.engine.remote.RemoteSteer("remote", "not_applied")),
            remoteSteers(listOf(remote.copy(state = SteerState.Cancelled))))
        assertEquals(listOf(com.shlok.ezer.core.engine.remote.RemoteSteer("remote", "not_applied")),
            remoteSteers(listOf(local, remote), finished = true))
        assertEquals(listOf(com.shlok.ezer.core.engine.remote.RemoteSteer("remote", "joined")),
            remoteSteers(joined, finished = true))
    }

    @Test fun withdrawnMapsToNotAppliedAndLocalWithdrawalsStayHidden() {
        val remote = SteerNote("remote", "only today", SteerState.Withdrawn, remote = true)
        val local = SteerNote("local", "phone-only text", SteerState.Withdrawn)
        assertEquals(listOf(com.shlok.ezer.core.engine.remote.RemoteSteer("remote", "not_applied")), remoteSteers(listOf(local, remote)))
        assertEquals(listOf(com.shlok.ezer.core.engine.remote.RemoteSteer("remote", "not_applied")),
            remoteSteers(listOf(local, remote), finished = true))
    }
}
