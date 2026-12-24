package com.shlok.ezer.task

import com.shlok.ezer.diag.LogRedaction
import com.shlok.ezer.core.remote.RunExportRecord
import com.shlok.ezer.core.remote.RunRecordExport
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSummary
import com.shlok.ezer.record.RunRecordStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object RunRecordZip {
    const val RECORD = "run.jsonl"

    
    fun write(store: RunRecordStore, runId: String, staging: File, out: OutputStream, logs: List<File> = emptyList(), crashes: List<File> = emptyList()) {
        staging.deleteRecursively()
        try {
            if (!store.copyTo(runId, staging)) throw IOException("Run is unavailable")
            val summary = runCatching {
                RunEvent.json.decodeFromString(RunSummary.serializer(), File(staging, RunRecordStore.RUN_JSON).readText())
            }.getOrNull()
            val eventsFile = File(staging, RunRecordStore.EVENTS)
            val events = if (eventsFile.isFile) eventsFile.readLines().filter { it.isNotBlank() }
                .mapNotNull { runCatching { RunEvent.decode(it) }.getOrNull() } else emptyList()
            val payload = RunRecordExport.of(RunExportRecord(null, null, summary?.let { runId }, summary, events))
            ZipOutputStream(out).use { zip ->
                zip.text(RECORD, payload.jsonl)
                logs.filter { it.isFile }.forEach { zip.text("logs/${it.name}", LogRedaction.sanitize(it.readText())) }
                crashes.filter { it.isFile }.forEach { zip.text("crash/${it.name}", LogRedaction.sanitize(it.readText())) }
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun ZipOutputStream.text(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray(Charsets.UTF_8))
        closeEntry()
    }
}
