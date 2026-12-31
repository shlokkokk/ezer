package com.shlok.ezer.task

import com.shlok.ezer.core.run.ChildPhase
import com.shlok.ezer.core.run.ChildRecord
import com.shlok.ezer.core.run.ChildRunStore
import com.shlok.ezer.core.engine.workspace.DamagedFiles
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

class FileChildRunStore(
    private val file: File,
    
    private val maxEnded: Int = LEDGER_MAX_ENDED,
) : ChildRunStore {
    private val records = linkedMapOf<String, ChildRecord>()

    init {
        if (file.isFile) runCatching { Json.decodeFromString<List<ChildRecord>>(file.readText()) }.onSuccess { loaded ->
            loaded.forEach { records[it.id] = if (it.phase == ChildPhase.Running) it.copy(phase = ChildPhase.Unknown) else it }
            if (loaded.any { it.phase == ChildPhase.Running }) persist()
        }.onFailure { DamagedFiles.quarantine(file, DamagedFiles.Quarantine.CopyCorrupt) }
    }

    @Synchronized override fun save(record: ChildRecord) {
        val next = LinkedHashMap(records).apply { put(record.id, record) }
        val retained = retainRecent(next, maxEnded, listOf(record.id)) { it.phase != ChildPhase.Running }
        persist(retained.values.toList())
        records.clear()
        records.putAll(retained)
    }
    @Synchronized override fun get(id: String) = records[id]
    @Synchronized override fun all() = records.values.toList()

    private fun persist(all: List<ChildRecord> = records.values.toList()) {
        file.parentFile?.mkdirs()
        val ok = AtomicFiles.write(file, Json.encodeToString(all), durable = true, move = AtomicFiles.Move.Rename)
        check(ok) { "child run store rename failed" }
    }

    interface Owner {
        val childRuns: FileChildRunStore
    }

    companion object {
        fun of(context: android.content.Context): FileChildRunStore = (context.applicationContext as? Owner)?.childRuns
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement FileChildRunStore.Owner")
    }
}
