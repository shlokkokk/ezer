package com.shlok.ezer.core.engine.run.record

interface RunRecords {
    suspend fun summary(id: String): RunSummary?
    suspend fun events(id: String): List<RunEvent>
}
