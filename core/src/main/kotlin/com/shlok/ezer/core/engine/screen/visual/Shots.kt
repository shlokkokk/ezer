package com.shlok.ezer.core.engine.screen.visual

import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.refExpired
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A screen the task has seen. [elementsText]: what was to read on it. */
class Recall(val id: Int, val step: Int, val app: String?, val png: ByteArray?, val elementsText: String)

/** The numbered screens of a task. Only the last ones are kept. */
class Shots {
    var step = 0

    /** 0 before the first screen. */
    var lastId = 0
        private set
    val recalls = ArrayDeque<Recall>()

    fun next(): Int = ++lastId

    fun remember(r: Recall) {
        recalls.addLast(r)
        while (recalls.size > KEEP) recalls.removeFirst()
    }

    /** Why a step cannot go on when it names a screen by its picture number. Null when it does not. */
    fun idAsSnapshot(args: JsonObject): ToolExecution? {
        val id = (args["snapshotId"] as? JsonPrimitive)?.contentOrNull?.trim()?.toIntOrNull()?.takeIf { it in 1..lastId } ?: return null
        return refExpired(Feedback.format("screenshot_id_as_snapshot", "id" to id), "screenshot_id")
    }

    companion object { const val KEEP = 20 }
}
