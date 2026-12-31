package com.shlok.ezer.core.engine.safety.verify

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What an answer can be measured against. [fresh] is the last look at the screen, after the work was done. */
class Evidence(
    val fresh: List<Observation>,
    val freshImage: ByteArray?,
    val ledger: EvidenceLedger,
    val actions: List<String>,
    val protected: Boolean,
    val appOpened: Boolean = true,
    /** What the owner did while they had the phone. */
    val takeovers: List<String> = emptyList(),
    /** What the owner said themselves. */
    val userFacts: List<String> = emptyList(),
    val nowMs: Long = System.currentTimeMillis(),
    val zone: ZoneId = ZoneId.systemDefault(),
) {
    val today: LocalDate get() = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val freshText: String get() = fresh.joinToString("\n") { it.text }

    /** A question that needed no phone. There is nothing to compare its answer with. */
    val nothingRead: Boolean get() = !appOpened && !protected && ledger.isEmpty && userFacts.isEmpty() && freshText.isBlank()

    fun read(vararg kinds: ObsKind): List<String> = ledger.all.mapNotNull { o -> o.text.takeIf { o.kind in kinds } }

    fun sources(chosen: List<Observation>): List<String> = (listOf(freshText) + chosen.map { it.text } + userFacts).filter(String::isNotBlank)

    /** Less to read, for a second try after the verifier took too long. */
    internal fun shortened(freshChars: Int, factChars: Int, lastActions: Int): Evidence {
        var room = freshChars
        val less = fresh.mapNotNull { o -> if (room <= 0) null else o.copy(text = o.text.takeWhole(room)).also { room -= it.text.length + 1 } }
        return Evidence(less, freshImage, ledger, actions.takeLast(lastActions), protected, appOpened, takeovers, userFacts.map { it.takeWhole(factChars) }, nowMs, zone)
    }
}
