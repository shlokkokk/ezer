package com.shlok.ezer.core.cap.appactions

import com.shlok.ezer.core.engine.model.takeWhole
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One action an app offers through Android's AppFunctions. [parameters] is null when the app does not describe them. */
class AppAction(
    val app: String,
    val id: String,
    val schema: String?,
    val description: String,
    val parameters: List<Parameter>?,
) {
    class Parameter(val name: String, val required: Boolean, val type: String)

    val name: String get() = AppActionKind.nameOf(id)

    /** By the id and by the public name of the action when the app gives one. The stricter one counts. */
    val kind: AppActionKind get() = maxOf(AppActionKind.of(id), schema?.let(AppActionKind::of) ?: AppActionKind.Reads)
}

/** What the apps on this phone offer, as the phone itself lists it. There is no list of apps or phones in Ezer. */
class AppActionIndex(val actions: List<AppAction>) {
    val apps: List<String> = actions.map { it.app }.distinct().sorted()
    fun isEmpty() = actions.isEmpty()
    fun of(app: String): List<AppAction> = actions.filter { it.app == app }
    fun find(app: String, id: String): AppAction? = actions.firstOrNull { it.app == app && it.id == id }
    fun without(app: (String) -> Boolean) = AppActionIndex(actions.filterNot { app(it.app) })

    companion object {
        val EMPTY = AppActionIndex(emptyList())
        private const val STATIC = "AppFunctionStaticMetadata-"
        private const val RUNTIME = "AppFunctionRuntimeMetadata-"
        private const val COMPONENTS = "AppFunctionComponentMetadataDocument-"
        private const val DESCRIPTION_MAX = 1_200
        private const val TYPE_DEPTH = 4
        private const val TYPE_MAX = 1_500
        private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

        /**
         * Reads what `cmd app_function list-app-functions` prints. Null when that is not a list, for example on a phone without the service.
         * Actions that are switched off or on their way out are left out. One unreadable entry does not lose the others.
         */
        fun parse(output: String): AppActionIndex? {
            val start = output.indexOf('{')
            val end = output.lastIndexOf('}')
            if (start < 0 || end < start) return null
            val root = runCatching { Json.parseToJsonElement(output.substring(start, end + 1)) as? JsonObject }.getOrNull() ?: return null
            return AppActionIndex(root.entries.filter { PACKAGE.matches(it.key) }.flatMap { (app, entries) ->
                val documents = (entries as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                val types = documents.mapNotNull { it[COMPONENTS + app] as? JsonObject }.flatMap { it.list("dataTypes") }.filterIsInstance<JsonObject>()
                    .mapNotNull { t -> t.first("name")?.let { it to (t.obj("dataTypeMetadata") ?: return@mapNotNull null) } }.toMap()
                documents.mapNotNull { runCatching { action(app, it, types) }.getOrNull() }
            }.distinctBy { it.app to it.id })
        }

        private fun action(app: String, document: JsonObject, types: Map<String, JsonObject>): AppAction? {
            val static = document[STATIC + app] as? JsonObject ?: return null
            val id = static.first("functionId")?.takeIf { it.isNotBlank() } ?: return null
            val runtime = (document[RUNTIME + app] as? JsonObject)?.let { it[RUNTIME + app] as? JsonObject ?: it }
            // 0 follows what the app says, 1 is on, 2 is off.
            val on = when (runtime?.first("enabled")) {
                "1", "true" -> true
                "2", "false" -> false
                else -> static.first("enabledByDefault") != "false"
            }
            if (!on || static.containsKey("deprecation")) return null
            val parameters = static["parameters"]?.let { p ->
                (p as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { one ->
                    val name = one.first("name") ?: return@mapNotNull null
                    AppAction.Parameter(name, one.first("isRequired") != "false", type(one.obj("dataTypeMetadata"), types, TYPE_DEPTH).takeWhole(TYPE_MAX))
                }
            }
            return AppAction(app, id, static.first("schemaName"), static.first("description").orEmpty().trim().takeWhole(DESCRIPTION_MAX), parameters)
        }

        /** A type in few words, such as `{title: text, times?: [number]}`. */
        private fun type(t: JsonObject?, types: Map<String, JsonObject>, depth: Int): String {
            if (t == null) return "any"
            t.first("dataTypeReference")?.let { ref -> return if (depth == 0) "object" else type(types[ref], types, depth - 1) }
            val allowed = t.list("enumValues").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if (allowed.isNotEmpty()) return allowed.joinToString("|")
            val merged = t.list("allOf").ifEmpty { ((t["allOf"] as? JsonObject)?.list("type")).orEmpty() }.filterIsInstance<JsonObject>()
            if (merged.isNotEmpty()) return if (depth == 0) "object" else merged.joinToString(" & ") { type(it, types, depth - 1) }
            return when (t.first("type")) {
                "1" -> "true|false"
                "2" -> "bytes"
                "3" -> {
                    if (depth == 0) return "object"
                    val needed = t.list("required").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
                    t.list("properties").filterIsInstance<JsonObject>().mapNotNull { p ->
                        val name = p.first("name") ?: return@mapNotNull null
                        val inner = p.obj("dataTypeMetadata")
                        "$name${if (name in needed && inner?.first("isNullable") != "true") "" else "?"}: ${type(inner, types, depth - 1)}"
                    }.joinToString(prefix = "{", postfix = "}")
                }
                "4", "5" -> "number"
                "6", "7" -> "whole number"
                "8" -> "text"
                "10" -> "[${type(t.obj("itemType"), types, depth)}]"
                "13" -> "object"
                else -> "any"
            }
        }

        private fun JsonObject.list(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()
        private fun JsonObject.value(key: String): JsonElement? = this[key].let { if (it is JsonArray) it.firstOrNull() else it }
        private fun JsonObject.first(key: String): String? = (value(key) as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.obj(key: String): JsonObject? = value(key) as? JsonObject
    }
}
