package com.shlok.ezer.core.screen.visual

import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.tool.RECALL_KEEP
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.refExpired
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class Recall(val id: Int, val step: Int, val app: String?, val png: ByteArray?, val elementsText: String)

internal class Shots {
    var step = 0
    var lastId = 0
        private set
    val recalls = ArrayDeque<Recall>()

    fun next(): Int = ++lastId

    fun remember(r: Recall) {
        recalls.addLast(r)
        while (recalls.size > RECALL_KEEP) recalls.removeFirst()
    }

    
    fun idAsSnapshot(o: JsonObject): ToolExecution? {
        val p = o["snapshotId"] as? JsonPrimitive ?: return null
        val n = p.content.trim().toIntOrNull() ?: return null
        if (n < 1 || n > lastId) return null
        return refExpired(Feedback.format("screenshot_id_as_snapshot", "id" to n), "screenshot_id")
    }
}
