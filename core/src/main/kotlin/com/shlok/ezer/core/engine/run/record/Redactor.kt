package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Takes secrets and private words out of everything that is written down about a task. */
object Redactor {
    const val MASK = "***"
    private val HIDDEN = JsonPrimitive(MASK)
    private val web = WebSecrets(MASK)

    /** Keys of services and login tokens. */
    val KEYS: List<Regex> = listOf(SecretKeys.SERVICE, SecretKeys.BEARER)

    fun text(s: String): String = SecretKeys.BEARER.replace(SecretKeys.SERVICE.replace(s, MASK), "Bearer $MASK")

    /** For what was read from a screen or a page: login codes too. */
    fun evidence(s: String): String = SpokenCodes.hide(text(s), MASK)

    /**
     * What a tool was called with. [secretField]: the text goes into a field that may be a password. Arguments of the tools with private
     * words that cannot be read are hidden as a whole.
     */
    fun args(verb: Verb?, argsJson: String, secretField: Boolean): String {
        val hide: (JsonObject) -> JsonObject = when (verb) {
            Verb.MemorySave, Verb.MemoryEdit -> { args -> args.hiding(MEMORY_WORDS) }
            Verb.PhoneCommand -> { args -> args.hiding(setOf("command")) }
            Verb.NoticesRead -> { args -> args.hiding(setOf("query")) }
            Verb.PhoneRun -> { args -> args.changing("commands") { list -> list.eachObject { if (it["op"] == TYPE) it.hiding(TYPED) else it } } }
            Verb.Script -> { args -> args.changing("code") { code -> if (code is JsonPrimitive && code.isString) JsonPrimitive(ScriptStrings.hide(code.content, MASK)) else code } }
            Verb.TypeText -> if (secretField) { args -> args.hiding(TYPED) } else return text(argsJson)
            else -> return text(argsJson)
        }
        return text(hide(Json.jsonObjectOrNull(argsJson) ?: return MASK).toString())
    }

    /** What a tool gave back. */
    fun result(verb: Verb?, content: JsonObject): JsonObject = when (verb) {
        Verb.MemorySearch -> content.changing("memories") { list -> list.eachObject(others = HIDDEN) { it.hiding(setOf("content")) } }
        Verb.NoticesRead -> listOf("items", "notes").fold(content) { all, list -> all.changing(list) { it.eachObject(others = HIDDEN) { notice -> notice.hiding(NOTICE_WORDS) } } }
        Verb.HistoryRead -> content.withoutNotice().changing("turns") { list -> list.eachObject { it.withoutNotice() } }
        Verb.HandToUser -> content.hiding(setOf("userNote"))
        Verb.PhoneCommand -> content.hiding(setOf("output"))
        else -> content
    }

    data class Network(val url: String?, val body: String?, val headers: Map<String, String>?)

    /** One request of a page, or its answer. */
    fun network(url: String? = null, body: String? = null, headers: Map<String, String>? = null) = Network(
        url = url?.let { machineText(web.address(it), slashes = false) },
        body = body?.let { machineText(web.body(it), slashes = true) },
        headers = headers?.mapValues { (name, value) -> if (secretName(name)) MASK else machineText(value, slashes = true) },
    )

    /** Data of a page. Paths and addresses in it stay readable. */
    fun pageData(s: String): String = machineText(web.body(s), slashes = false)

    internal fun secretName(name: String): Boolean = WebSecrets.isSecret(name)

    private fun machineText(s: String, slashes: Boolean): String = text(SecretKeys.hideRandom(SecretKeys.hideSigned(s, MASK), MASK, slashes))

    private fun JsonObject.hiding(names: Set<String>): JsonObject = if (keys.none { it in names }) this else JsonObject(mapValues { (name, value) -> if (name in names) HIDDEN else value })

    private fun JsonObject.changing(name: String, change: (JsonElement) -> JsonElement): JsonObject = this[name]?.let { JsonObject(this + (name to change(it))) } ?: this

    /** Changes the objects of a list. [others] takes the place of anything else in it. */
    private fun JsonElement.eachObject(others: JsonElement? = null, change: (JsonObject) -> JsonObject): JsonElement =
        if (this is JsonArray) JsonArray(map { if (it is JsonObject) change(it) else others ?: it }) else this

    /** What came of an earlier task may quote the notice that started it. */
    private fun JsonObject.withoutNotice(): JsonObject = if ((this["notice"] as? JsonPrimitive)?.content == "true") hiding(setOf("outcome")) else this

    private val TYPE = JsonPrimitive("type")
    private val TYPED = setOf("text")
    private val MEMORY_WORDS = setOf("content", "keywords", "quote")
    private val NOTICE_WORDS = setOf("chat", "sender", "text")
}
