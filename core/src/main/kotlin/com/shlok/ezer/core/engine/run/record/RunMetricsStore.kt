package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.engine.workspace.FileSaver
import com.shlok.ezer.core.run.record.RunMetrics
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/** The numbers of the last [keep] tasks, one line of JSON each, the newest last. */
class RunMetricsStore(private val file: File, private val keep: Int = DEFAULT_KEEP) {
    init { require(keep > 0) { "keep must be positive" } }

    /** [metrics] is null for a line this version cannot read. It stays in the file. */
    private class Line(val text: String, val metrics: RunMetrics?)

    fun all(): List<RunMetrics> = synchronized(LOCK) { metrics { true } }

    fun recent(n: Int?): List<RunMetrics> = if (n == null) all() else all().takeLast(n)

    /** Only lines with one of the ids are read as JSON: a list of conversations asks this often. */
    fun byIds(runIds: Set<String>): Map<String, RunMetrics> {
        val wanted = runIds - ""
        if (wanted.isEmpty()) return emptyMap()
        return synchronized(LOCK) { metrics { line -> wanted.any(line::contains) } }.filter { it.runId in wanted }.associateBy { it.runId }
    }

    /** The numbers of a task that is there already are replaced and count as new. */
    fun append(m: RunMetrics) = change { lines -> lines.filter { m.runId.isEmpty() || it.metrics?.runId != m.runId } + line(m) }

    fun update(runId: String, change: (RunMetrics) -> RunMetrics) = change { lines ->
        if (lines.none { it.metrics?.runId == runId }) null
        else lines.map { line -> line.metrics?.takeIf { it.runId == runId }?.let { line(change(it)) } ?: line }
    }

    private fun metrics(wanted: (String) -> Boolean): List<RunMetrics> = texts().orEmpty().filter(wanted).mapNotNull(::read)

    /** Null when the file is there but cannot be read now. Nothing may be written over it then. */
    private fun texts(): List<String>? = try {
        if (file.isFile) file.readLines().filter(String::isNotBlank) else emptyList()
    } catch (e: IOException) {
        null
    }

    private fun change(change: (List<Line>) -> List<Line>?): Unit = synchronized(LOCK) {
        val lines = texts()?.map { Line(it, read(it)) } ?: return
        val changed = change(lines) ?: return
        try {
            file.parentFile?.mkdirs()
            FileSaver.write(file, changed.takeLast(keep).joinToString("") { it.text + "\n" }, durable = false)
        } catch (e: IOException) {
            // Numbers for a page of statistics are not worth a failed task.
        }
    }

    private fun line(m: RunMetrics) = Line(JSON.encodeToString(RunMetrics.serializer(), m), m)

    private fun read(text: String): RunMetrics? = try {
        JSON.decodeFromString(RunMetrics.serializer(), text)
    } catch (e: SerializationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    companion object {
        const val DEFAULT_KEEP = 500
        const val FILE_NAME = "run-metrics.jsonl"

        /** Several stores may stand on one file. */
        private val LOCK = Any()
        val JSON = Json { ignoreUnknownKeys = true }
        private val WITH_DEFAULTS = Json { encodeDefaults = true }

        fun export(list: List<RunMetrics>): String = WITH_DEFAULTS.encodeToString(ListSerializer(RunMetrics.serializer()), list)
    }
}
