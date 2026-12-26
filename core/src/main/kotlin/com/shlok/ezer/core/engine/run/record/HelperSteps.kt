package com.shlok.ezer.core.engine.run.record

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject

class HelperSteps(
    private val downstream: RunSink,
) : RunSink {
    private val pendingApprovals = ArrayDeque<RunEvent.Approval>()

    @Synchronized
    override fun event(event: RunEvent) {
        when (event) {
            is RunEvent.Approval -> {
                if (event.decision == "allowed") {
                    pendingApprovals.addLast(event)
                }
                downstream.event(event)
            }
            is RunEvent.ToolResult -> {
                downstream.event(event)
                val matchIndex = pendingApprovals.indexOfFirst { it.step == event.step && it.tool == event.tool }
                if (matchIndex >= 0 && worked(event)) {
                    val iter = pendingApprovals.iterator()
                    var idx = 0
                    var matched: RunEvent.Approval? = null
                    while (iter.hasNext()) {
                        val next = iter.next()
                        if (idx == matchIndex) {
                            matched = next
                            iter.remove()
                            break
                        }
                        idx++
                    }
                    if (matched != null) {
                        downstream.event(matched.copy(atMs = event.atMs, decision = DONE))
                    }
                }
            }
            else -> downstream.event(event)
        }
    }

    override fun media(id: Int, bytes: ByteArray) {
        downstream.media(id, bytes)
    }

    private fun worked(e: RunEvent.ToolResult): Boolean {
        val obj = runCatching { Json.parseToJsonElement(e.resultJson).jsonObject }.getOrNull() ?: return false
        val ok = (obj["ok"] as? JsonPrimitive)?.booleanOrNull
        if (ok == false) return false
        val error = obj["error"]
        if (error != null && error !is JsonPrimitive) return false
        if (error is JsonPrimitive && error.isString && error.content.isNotEmpty()) return false
        return true
    }

    companion object {
        const val DONE: String = "done_by_helper"
    }
}
