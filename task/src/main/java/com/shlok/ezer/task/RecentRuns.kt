package com.shlok.ezer.task

import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.engine.run.trace.TraceStore
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.diag.LogZip
import com.shlok.ezer.record.RunRecordStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** Test builds only: the last tasks for the log that the user sends. Without pictures, and with keys masked as in every export. */
object RecentRuns {
    private const val RUNS = 8
    private const val TRACES = 3
    private const val VALUE_MAX = 80

    fun add(zip: ZipOutputStream, store: RunRecordStore, traces: TraceStore, staging: File) {
        store.list().take(RUNS).forEachIndexed { i, run ->
            val at = "tasks/${run.id}"
            // One broken task must not keep the others out. Each entry is ready before the file gets it.
            part(run.id) { ByteArrayOutputStream().also { RunRecordZip.write(store, run.id, staging, it) }.toByteArray() }?.let { put(zip, "$at/steps.zip", it) }
            part(run.id) { timings(store.events(run.id)).toByteArray() }?.let { put(zip, "$at/timings.txt", it) }
            if (i < TRACES) part(run.id) { traces.archive(run.id)?.let { a -> ByteArrayOutputStream().also { a.save(it, includeBody = true) }.toByteArray() } }
                ?.let { put(zip, "$at/requests.zip", it) }
        }
    }

    private fun part(id: String, make: () -> ByteArray?): ByteArray? =
        runCatching(make).onFailure { EzerLog.w("EzerDiagnostics", "a part of task $id could not be added", it) }.getOrNull()

    private fun put(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    /** One line per step: when, how long after the one before, what, and its numbers. Words of the user stay in the full record. */
    internal fun timings(events: List<RunEvent>): String = buildString {
        val began = events.firstOrNull()?.atMs ?: return "Nothing was recorded.\n"
        var before = began
        for (event in events) {
            val json = RunEvent.json.parseToJsonElement(RunEvent.encode(event)).jsonObject
            append(EzerLog.stamp(event.atMs)).append("  at ").append(event.atMs - began).append(" ms  after ").append(event.atMs - before).append(" ms  ")
            append((json["type"] as? JsonPrimitive)?.content ?: "?")
            numbers(json).forEach { append("  ").append(it) }
            append('\n')
            before = event.atMs
        }
    }

    private fun numbers(json: JsonObject, prefix: String = ""): List<String> = json.flatMap { (key, value) ->
        when {
            key == "atMs" || key == "type" && prefix.isEmpty() -> emptyList()
            value is JsonObject -> numbers(value, "$prefix$key.")
            value is JsonPrimitive && (!value.isString && value.content != "null" || key in NAMES) -> listOf("$prefix$key=${value.content.take(VALUE_MAX)}")
            else -> emptyList()
        }
    }

    private val NAMES = setOf("name", "tool", "model", "outcome", "kind", "status", "verdict")
}
