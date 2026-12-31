package com.shlok.ezer.core.engine.web

import kotlinx.serialization.json.JsonObject

/** What a script in the page asks for: the answer is what it gets back. */
interface ScriptBridge {
    suspend fun call(op: String, args: JsonObject): JsonObject
    fun log(text: String)
}

/** Ends the script. */
class ScriptAbort(val error: String, message: String) : Exception(message)

sealed interface ScriptRun {
    data class Done(val valueJson: String?) : ScriptRun
    data class Failed(val error: String, val message: String, val line: Int? = null) : ScriptRun

    /** The page went away under the script, usually because of what it did. */
    data object Navigated : ScriptRun
}

data class ScriptCall(val id: Int, val op: String, val args: JsonObject)
