package com.shlok.ezer.core.engine.frontdesk

import com.shlok.ezer.core.frontdesk.DeskLife as OldLife
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same random conversations at the old and the new front desk: every request, tool result, card, report and text for other assistants. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskLifeOldNewTest {
    @Test fun theNewDeskSaysAndDoesWhatTheOldOneDid() {
        val differences = LinkedHashMap<String, String>()
        val kinds = HashMap<String, Int>()
        for (seed in 1..LIVES) {
            val old = lived { scope, settle -> OldLife(seed, scope, settle).also { it.live(STEPS) }.log }
            val new = lived { scope, settle -> DeskLife(seed, scope, settle).also { it.live(STEPS) }.log }
            new.forEach { kinds.merge(it.substringBefore(':'), 1, Int::plus) }
            // After the first difference the two lives go apart, so only that one tells something.
            val at = (0 until maxOf(old.size, new.size)).firstOrNull { old.getOrNull(it) != new.getOrNull(it) } ?: continue
            val was = old.getOrNull(at).orEmpty(); val isNow = new.getOrNull(at).orEmpty()
            val from = (was.commonPrefixWith(isNow).length - 80).coerceAtLeast(0)
            differences.putIfAbsent(was.substringBefore(':'), "seed $seed\n  old ${was.drop(from).take(400)}\n  new ${isNow.drop(from).take(400)}")
        }
        assertEquals(differences.toString(), 0, differences.size)
        assertTrue("$kinds", kinds.values.sum() > 30_000 && EXPECTED.all { (kinds[it] ?: 0) > 20 })
    }

    private fun lived(live: suspend (kotlinx.coroutines.CoroutineScope, () -> Unit) -> List<String>): List<String> {
        var log = emptyList<String>()
        runTest { log = live(backgroundScope) { runCurrent() } }
        return log
    }

    private companion object {
        const val LIVES = 60
        const val STEPS = 120
        val EXPECTED = listOf("request", "judge", "say", "round", "result", "dispatch", "steer", "answer", "cancel", "deliver", "record", "cards", "delta", "files", "ended")
    }
}
