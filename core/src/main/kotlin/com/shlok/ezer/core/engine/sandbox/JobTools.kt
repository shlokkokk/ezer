package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.okObj
import com.shlok.ezer.core.engine.model.takeWhole
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** `job_status`, `job_output` and `job_stop`. They need no ready sandbox: a job that runs can always be looked at and stopped. */
internal class JobTools(private val session: SandboxSession) {
    private val jobs = session.jobs

    fun status(id: String?): ToolExecution =
        if (id != null) jobs.view(id).let { ok { fields(it); put("command", shown(it.command)) } }
        else ok { putJsonArray("jobs") { for (job in jobs.all()) add(buildJsonObject { fields(job); put("command", shown(job.command)) }) } }

    suspend fun output(id: String, offset: Long, limit: Int, waitSec: Int): ToolExecution {
        val piece = jobs.output(id, offset, limit, waitSec * 1000L)
        return ok {
            fields(jobs.view(id))
            put("offset", offset)
            if (piece.skipped > 0) put("skippedBytes", piece.skipped)
            put("output", piece.text); put("nextOffset", piece.next); put("eof", piece.closed && !piece.more)
        }
    }

    suspend fun stop(id: String): ToolExecution = jobs.stop(id).let { ToolExecution(okObj { fields(it) }) }

    private fun JsonObjectBuilder.fields(job: BackgroundJobs.View) {
        put("jobId", job.id); put("status", job.state.wire); put("runtimeMs", job.runMs)
        if (job.exitCode != null) put("exitCode", job.exitCode)
        put("outputBytes", job.outputBytes)
        if (job.hitTimeLimit) put("hint", "It was ended because a background command may run for one hour at most.")
    }

    private fun shown(command: String) = if (command.length <= MAX_COMMAND) command else command.takeWhole(MAX_COMMAND) + "…"

    private companion object {
        const val MAX_COMMAND = 500
    }
}
