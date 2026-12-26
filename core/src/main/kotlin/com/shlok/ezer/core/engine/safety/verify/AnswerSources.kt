package com.shlok.ezer.core.engine.safety.verify

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class AnswerSource(
    @JsonNames("entryId") val obsId: Int,
    val kind: String,
    val place: String?,
    val title: String?,
    val step: Int,
    val mediaIds: List<Int> = emptyList(),
    val source: String? = null,
)

object AnswerSources {
    const val MAX: Int = 6

    fun of(
        ledger: EvidenceLedger,
        goal: String,
        answer: String,
        media: Map<Int, List<Int>>,
    ): List<AnswerSource> = ledger.supporting(goal, answer)
        .take(MAX)
        .map { o ->
            AnswerSource(
                obsId = o.id,
                kind = o.kind.wire,
                place = o.place?.name,
                title = o.title,
                step = o.step,
                mediaIds = media[o.id].orEmpty(),
                source = o.source,
            )
        }
}
