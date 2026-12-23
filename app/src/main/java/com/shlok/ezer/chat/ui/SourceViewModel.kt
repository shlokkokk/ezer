package com.shlok.ezer.chat.ui

import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.record.RunRecordStore
import java.io.File
import com.shlok.ezer.chat.SITE_PREFIX

data class SourceEntry(
    val step: Int,
    val place: String?,
    val title: String?,
    val text: String?,
    val screenshots: List<Int>,
)

data class SourceUi(val legacyText: String?, val entries: List<SourceEntry>)

class SourceViewModel(
    private val store: RunRecordStore,
    private val runId: String?,
    private val legacyText: String?,
    private val appLabel: (String) -> String = { it },
) {
    fun load(): SourceUi {
        val events = runId?.let(store::events).orEmpty()
        val observations = events.filterIsInstance<RunEvent.Observed>().associateBy { it.id }
        val sources = events.filterIsInstance<RunEvent.Sources>().lastOrNull()?.items.orEmpty()
        val entries = if (sources.isNotEmpty()) sources.map { source ->
            val observed = observations[source.obsId]
            SourceEntry(
                step = source.step,
                place = source.place?.let { evidencePlace(it, appLabel) },
                title = source.title ?: observed?.title,
                text = observed?.text?.takeIf(String::isNotBlank),
                screenshots = source.mediaIds.distinct(),
            )
        } else {
            val last = events.filterIsInstance<RunEvent.Media>().groupBy { it.step }.maxByOrNull { it.key }
            last?.let { (step, shots) ->
                listOf(SourceEntry(step, shots.lastOrNull { it.place != null }?.place?.let { evidencePlace(it, appLabel) },
                    null, null, shots.map { it.mediaId }.distinct()))
            }.orEmpty()
        }
        return SourceUi(legacyText, entries)
    }

    fun screen(id: Int): File? = runId?.let { store.screen(it, id) }
}

private fun evidencePlace(place: String, appLabel: (String) -> String): String = when {
    place.startsWith(SITE_PREFIX) -> place.removePrefix(SITE_PREFIX)
    place.startsWith("http://") || place.startsWith("https://") -> runCatching { java.net.URI(place).host }.getOrNull() ?: place
    com.shlok.ezer.core.tool.PACKAGE_NAME_RE.matches(place) -> appLabel(place)
    else -> place
}
