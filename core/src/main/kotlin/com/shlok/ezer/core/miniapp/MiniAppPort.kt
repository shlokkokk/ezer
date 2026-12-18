package com.shlok.ezer.core.miniapp

import kotlinx.serialization.json.JsonObject
import java.io.File

data class IndexApp(
    val id: String,
    val name: String,
    val forEzer: String,
    val tables: Map<String, Int>,
    val usedMs: Long,
    val updatedMs: Long,
    val foreign: Boolean,
)

interface MiniAppHost {
    
    fun scriptsAvailable(): Boolean

    
    suspend fun askEzer(appId: String, goal: String): String

    
    suspend fun ai(appId: String, prompt: String): String

    
    fun aiQuietMs(appId: String): Long = DEFAULT_AI_QUIET_MS

    companion object {
        const val AI_QUIET_MARGIN_MS = 30_000L
        const val DEFAULT_AI_QUIET_MS = 120_000L + AI_QUIET_MARGIN_MS
    }

    
    suspend fun script(appId: String, file: File, input: String): String
}

fun interface PageCaller {
    
    fun takeTouch(): Boolean
}

interface MiniAppPort {
    
    fun list(): List<IndexApp>

    
    fun card(id: String): String?

    
    fun file(id: String, path: String): String?

    
    fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult

    
    suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller? = null): ActionResult

    
    fun undo(id: String, batch: Long, source: String): ActionResult

    
    fun batchOf(id: String, table: String, row: Long): Long?

    
    suspend fun save(req: SaveRequest): SaveOutcome

    
    fun boundTo(conversationId: String): String?

    
    fun signals(id: String, signals: Set<String>)
}
