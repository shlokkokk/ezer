package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.context.GuideRecommender
import com.shlok.ezer.core.engine.knowledge.GuideInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideRecommenderTest {
    
    @Test fun anIndexedDescriptionIsNotCutInsideAnEmoji() {
        val long = GuideInfo("skill", "s", "S", "d".repeat(198) + "🎉more", emptyList(), emptyList(), emptyList())
        assertEquals("- skill:s(S): " + "d".repeat(198) + "…", GuideRecommender.skillLines(listOf(long), budget = 10_000))
    }
}
