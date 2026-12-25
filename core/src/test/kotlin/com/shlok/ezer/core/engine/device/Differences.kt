package com.shlok.ezer.core.engine.device

import org.junit.Assert.assertEquals
import java.io.File

/**
 * Collects where old and new answer differently. A difference passes only under the name of an intended one, and each
 * intended one must really show up, so the list cannot grow stale.
 */
class Differences(private val part: String, private vararg val intended: String) {
    private val seen = LinkedHashMap<String, Int>()
    private val wrong = LinkedHashMap<String, String>()

    val wrongCount: Int get() = wrong.size

    /** [why] names the intended difference that explains this one, or null. */
    fun same(what: String, old: Any?, new: Any?, input: Any? = null, why: () -> String? = { null }) {
        if (old == new) return
        val name = why()
        if (name != null && name in intended) seen.merge(name, 1, Int::plus)
        else wrong.putIfAbsent("$what: ${name ?: "?"} old=$old new=$new", "for $input")
    }

    fun check() {
        File(System.getProperty("java.io.tmpdir"), "device-differences-$part.txt")
            .writeText("seen=$seen\n" + wrong.entries.take(400).joinToString("\n") { "${it.key}\n    ${it.value}" })
        assertEquals("Not intended (${wrong.size})", "", wrong.entries.take(12).joinToString("\n") { "${it.key}\n    ${it.value}" })
        assertEquals("Intended, but never seen", emptySet<String>(), intended.toSet() - seen.keys)
    }
}

/** The result, or the kind of the error. */
fun <T> outcome(block: () -> T): Any? = try {
    block()
} catch (e: Exception) {
    "throws ${e.javaClass.simpleName}"
}
