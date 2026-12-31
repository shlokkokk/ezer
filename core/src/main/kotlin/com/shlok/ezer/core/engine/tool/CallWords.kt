package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.engine.model.takeWhole
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A call in words for the owner, taken from the call itself. */
object CallWords {
    private const val MOST = 5_000

    fun whole(text: String): String = text.trim().let { if (it.length <= MOST) it else it.takeWhole(MOST - 1) + "…" }

    /** One line for each argument. The step label is left out, the model wrote that for itself. */
    fun lines(label: String, args: JsonObject): String = whole((listOf(label) + (args - ToolSheet.REASON).map { (k, v) ->
        "$k: " + if (v is JsonPrimitive) v.content else v.toString()
    }).joinToString("\n"))
}
