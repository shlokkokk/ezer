package com.shlok.ezer.task

import com.shlok.ezer.diag.LogZip
import com.shlok.ezer.core.engine.remote.RunExportRecord
import com.shlok.ezer.core.engine.remote.RunRecordExport
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSummary
import com.shlok.ezer.record.RunRecordStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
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
                LogZip.text(zip, RECORD, payload.jsonl)
                LogZip.add(zip, logs, crashes)
            }
        } finally {
            staging.deleteRecursively()
        }
    }
}
