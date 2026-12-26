package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.workspace.AtomicFiles
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class RunMetricsStore(
    dir: File,
    private val keep: Int = DEFAULT_KEEP,
) {
    private val file = File(dir, FILE_NAME)

    @Synchronized
    fun all(): List<RunMetrics> {
        if (!file.isFile) return emptyList()
        val lines = runCatching { file.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
        val out = ArrayList<RunMetrics>(lines.size)
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            runCatching { JSON.decodeFromString(RunMetrics.serializer(), trimmed) }
                .getOrNull()
                ?.let(out::add)
        }
        return out
    }

    @Synchronized
    fun byIds(ids: Set<String>): Map<String, RunMetrics> =
        all().filter { it.runId in ids }.associateBy { it.runId }

    @Synchronized
    fun recent(limit: Int? = null): List<RunMetrics> {
        val list = all()
        return if (limit == null || limit >= list.size) list else list.takeLast(limit.coerceAtLeast(0))
    }

    @Synchronized
    fun append(metrics: RunMetrics) {
        val list = all().toMutableList()
        list.add(metrics)
        writeList(if (keep > 0) list.takeLast(keep) else emptyList())
    }

    @Synchronized
    fun update(runId: String, transform: (RunMetrics) -> RunMetrics) {
        val list = all().toMutableList()
        val idx = list.indexOfLast { it.runId == runId }
        if (idx < 0) return
        list[idx] = transform(list[idx])
        writeList(list)
    }

    private fun writeList(list: List<RunMetrics>) {
        file.parentFile?.mkdirs()
        val body = buildString {
            for (m in list) {
                append(JSON.encodeToString(RunMetrics.serializer(), m))
                append('\n')
            }
        }
        AtomicFiles.write(file, body, durable = false, move = AtomicFiles.Move.AtomicThenRename, fallback = AtomicFiles.Fallback.WriteDirect)
    }

    companion object {
        const val DEFAULT_KEEP: Int = 500
        const val FILE_NAME: String = "run-metrics.jsonl"

        internal val JSON: Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }

        internal val EXPORT: Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
