package com.shlok.ezer.task

import com.shlok.ezer.core.engine.remote.RunExportLookup
import com.shlok.ezer.core.engine.remote.RunExportRecord
import com.shlok.ezer.core.engine.remote.RunExportSource
import com.shlok.ezer.core.engine.remote.RunRecordExport
import com.shlok.ezer.core.engine.remote.RemoteTask
import com.shlok.ezer.record.RunRecordStore

interface RemoteRunIndex {
    fun scopeIndex(owner: String): RemoteRunIndex = this
    fun task(id: String): RemoteTask?
    
    fun rememberedRunId(taskId: String): String?
    
    fun taskForRun(runId: String): RemoteTask?
}

class RemoteRunExport(
    private val index: RemoteRunIndex,
    private val store: () -> RunRecordStore,
) : RunExportSource {
    override fun scope(owner: String): RunExportSource = RemoteRunExport(index.scopeIndex(owner), store)

    override fun load(id: String): RunExportLookup {
        val clean = id.trim()
        if (clean.isEmpty()) return RunExportLookup.Missing
        index.task(clean)?.let { return forTask(it) }
        if (!RunRecordExport.RUN_ID.matches(clean)) return RunExportLookup.Missing
        val runs = store()
        val summary = runs.summary(clean) ?: return RunExportLookup.Missing
        val known = index.taskForRun(clean) ?: return RunExportLookup.Missing
        return RunExportLookup.Found(RunExportRecord(known.id, known.conversation, clean, summary, runs.events(clean)))
    }

    private fun forTask(task: RemoteTask): RunExportLookup {
        val runId = index.rememberedRunId(task.id)
            ?: return RunExportLookup.Found(RunExportRecord(task.id, task.conversation, null, null, emptyList()))
        val runs = store()
        val summary = runs.summary(runId) ?: return RunExportLookup.Gone(task.id, runId)
        return RunExportLookup.Found(RunExportRecord(task.id, task.conversation, runId, summary, runs.events(runId)))
    }
}
