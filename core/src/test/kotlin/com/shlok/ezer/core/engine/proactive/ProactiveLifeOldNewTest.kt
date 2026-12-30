package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.proactive.ProactiveLife as OldLife
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveLifeOldNewTest {
    /** Everything the two write down: prompts, answers read, plans, and the saved files at the end. */
    @Test fun theNewCodeLivesTheSameLifeAsTheOld() {
        var notes = 0
        val kinds = HashMap<String, Int>()
        for (seed in 1..40) {
            val old = OldLife(seed).apply { live(400) }.log
            val new = ProactiveLife(seed).apply { live(400) }.log
            for (i in old.indices) assertEquals("life $seed, step $i", old[i], new.getOrNull(i))
            assertEquals(old.size, new.size)
            notes += new.size
            new.groupingBy { it.substringBefore(':') }.eachCount().forEach { (k, n) -> kinds.merge(k, n, Int::plus) }
        }
        assertTrue("$notes $kinds", notes > 60_000 && listOf("prompt", "applied", "added", "dayGot", "span", "context").all { (kinds[it] ?: 0) > 50 })
    }
}
