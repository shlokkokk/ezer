package com.shlok.ezer.core.miniapp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

val MiniAppJson = Json { ignoreUnknownKeys = false; encodeDefaults = false }

val KNOWN_USES = setOf("ai", "net", "task", "script")

@Serializable
data class MiniAppManifest(
    val schema: Int = 1,
    val name: String,
    val description: String = "",
    
    val forEzer: String = "",
    val tables: Map<String, TableDecl> = emptyMap(),
    val actions: Map<String, ActionDecl> = emptyMap(),
    val feeds: List<FeedDecl> = emptyList(),
    val uses: Set<String> = emptySet(),
    
    val ui: String = "ui/index.html",
    
    val lib: Int = 1,
)

@Serializable
data class TableDecl(val columns: Map<String, ColumnDecl>)

@Serializable
data class ColumnDecl(
    val type: ColType,
    val required: Boolean = false,
    
    val default: JsonElement? = null,
    
    val values: List<String> = emptyList(),
    
    val ref: String? = null,
)

@Serializable
enum class ColType { text, number, money, bool, time, date, `enum`, ref, json, file }

@Serializable
enum class ActionKind { insert, update, delete, query, aggregate, ask_ezer, ai, script }

@Serializable
data class ActionDecl(
    val title: String,
    val kind: ActionKind,
    val table: String? = null,
    
    val params: List<String>? = null,
    
    val filters: Map<String, String> = emptyMap(),
    
    val orderBy: String? = null,
    val limit: Int? = null,
    val groupBy: List<String> = emptyList(),
    val count: Boolean = false,
    val sum: List<String> = emptyList(),
    val avg: List<String> = emptyList(),
    val min: List<String> = emptyList(),
    val max: List<String> = emptyList(),
    
    val goal: String? = null,
    
    val prompt: String? = null,
    
    val then: String? = null,
    
    val file: String? = null,
    
    val inputs: Map<String, String> = emptyMap(),
    
    val writes: List<String> = emptyList(),
)

@Serializable
data class FeedDecl(
    val id: String,
    val title: String,
    val on: FeedOn,
    val then: String,
    
    val goal: String? = null,
    
    val fill: Map<String, JsonElement> = emptyMap(),
    
    val ai: Boolean = false,
)

@Serializable
data class FeedOn(val schedule: ScheduleOn? = null, val webCheck: WebCheckOn? = null, val notification: NotificationOn? = null)

@Serializable
data class ScheduleOn(val everyMinutes: Int? = null, val dailyAt: List<String> = emptyList(), val weekdays: List<Int> = emptyList())

@Serializable
data class WebCheckOn(val condition: String, val everyMinutes: Int)

@Serializable
data class NotificationOn(val apps: List<String> = emptyList(), val match: String)

private val PLACEHOLDER = Regex("\\{\\{\\s*([^{}\\s]+)\\s*\\}\\}")

fun templateParams(template: String): List<String> = PLACEHOLDER.findAll(template).map { it.groupValues[1] }.distinct().toList()

fun fillTemplate(template: String, values: Map<String, String>): String =
    PLACEHOLDER.replace(template) { m -> values[m.groupValues[1]] ?: m.value }

fun parseManifest(text: String): Result<MiniAppManifest> = runCatching { MiniAppJson.decodeFromString(MiniAppManifest.serializer(), text) }
