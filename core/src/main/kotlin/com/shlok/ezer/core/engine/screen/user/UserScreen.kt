package com.shlok.ezer.core.engine.screen.user

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** A line of text and its middle, 0 to 999. */
data class ScreenLine(val text: String, val x: Int, val y: Int)

/** A screen the user sent. [blocked]: the app allows no pictures, so there is neither picture nor text. */
data class UserScreen(
    val id: String, val takenAt: Long, val packageName: String?, val appLabel: String?, val blocked: Boolean = false, val lines: List<ScreenLine> = emptyList(), val fromOcr: Boolean = false,
) {
    val app: String get() = appLabel?.ifBlank { null } ?: packageName ?: UNKNOWN_APP

    companion object {
        const val UNKNOWN_APP: String = "an app"
    }
}

interface UserScreenSource {
    suspend fun screen(id: String): UserScreen?

    suspend fun image(id: String): ByteArray?
}

/** [sourcePackages]: every app that was visible. */
class CapturedScreen(val jpeg: ByteArray?, val screen: UserScreen, val sourcePackages: Set<String> = emptySet())

/** The form in which a screen is saved. */
object UserScreenJson {
    fun encode(s: UserScreen): String = buildJsonObject {
        put("id", s.id)
        put("takenAt", s.takenAt)
        s.packageName?.let { put("package", it) }
        s.appLabel?.let { put("label", it) }
        if (s.blocked) put("blocked", true)
        if (s.fromOcr) put("ocr", true)
        putJsonArray("lines") { s.lines.forEach { l -> addJsonObject { put("t", l.text); put("x", l.x); put("y", l.y) } } }
    }.toString()

    /** Null when it cannot be read. */
    fun decode(text: String): UserScreen? = runCatching {
        val o = Json.parseToJsonElement(text).jsonObject
        UserScreen(
            o.text("id")!!, o.getValue("takenAt").jsonPrimitive.long, o.text("package"), o.text("label"), o.flag("blocked"),
            o["lines"]?.jsonArray.orEmpty().mapNotNull { l ->
                val o = l as? JsonObject ?: return@mapNotNull null
                ScreenLine(o.text("t") ?: return@mapNotNull null, o.number("x") ?: 0, o.number("y") ?: 0)
            }, o.flag("ocr"),
        )
    }.getOrNull()

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull == true
}

/** How a sent screen stands in a message: a line of its own with its id. */
object UserScreenMessage {
    private val LINE = Regex("^\\[\\[screen:([A-Za-z0-9_-]{1,64})]]$")

    /** [words]: what the user wrote besides. */
    data class Parsed(val screens: List<String>, val words: String) {
        val hasScreen: Boolean get() = screens.isNotEmpty()
    }

    fun line(id: String): String = "[[screen:$id]]".also { require(LINE.matches(it)) { "bad screen id" } }

    fun compose(id: String, words: String): String = listOf(line(id), words.trim()).filter { it.isNotEmpty() }.joinToString("\n")

    fun parse(text: String): Parsed {
        val (screens, words) = text.lines().partition { LINE.matches(it.trim()) }
        return if (screens.isEmpty()) Parsed(emptyList(), text.trim()) else Parsed(screens.map { LINE.find(it.trim())!!.groupValues[1] }, words.joinToString("\n").trim())
    }

    fun has(text: String): Boolean = text.lines().any { LINE.matches(it.trim()) }
}
