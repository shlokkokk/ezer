package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.general.MemoryRequests
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every sentence the tests of the memory know, read by the present words and by the new ones. */
class MemoryWordsOldNewTest {
    private val sentences: List<String> = listOf("general/MemoryRequestsTest.kt", "learn/memory/MemoryToolsTest.kt", "learn/memory/MemoryConfirmationsTest.kt").flatMap { name ->
        Regex("\"((?:[^\"\\\\$]|\\\\\")+)\"").findAll(File("src/test/kotlin/com/shlok/ezer/core/$name").readText()).map { it.groupValues[1].replace("\\\"", "\"") }
    }.distinct()

    @Test fun `the languages are the same`() = assertEquals(MemoryRequests.languages, MemoryWords.languages)

    @Test fun `each sentence is understood as before`() {
        assertTrue("${sentences.size}", sentences.size > 600)
        val different = ArrayList<String>()
        for (s in sentences) for (said in listOf(s, s.replace('\'', '’'), s.uppercase(), "OK. $s")) {
            if (MemoryRequests.asksToRemember(said) != MemoryWords.asksToRemember(said)) different += "remember ${!MemoryWords.asksToRemember(said)} -> ${MemoryWords.asksToRemember(said)}: $said"
            for ((op, edit) in listOf("update" to MemoryWords.Edit.Update, "delete" to MemoryWords.Edit.Delete)) {
                val was = MemoryRequests.requested(op, said, listOf(said)); val now = MemoryWords.asksFor(edit, said, listOf(said))
                if (was != now) different += "$op $was -> $now: $said"
            }
        }
        assertEquals("", different.joinToString("\n"))
    }
}
