package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.LegacyNames
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

const val MAX_ROUTE_STEPS: Int = 60
const val MAX_ROUTE_BYTES: Int = 64 * 1024

val OPENS: Set<Verb> = setOf(Verb.LaunchApp, Verb.OpenLink)

@Serializable
data class Selector(
    val role: String,
    val name: String,
    val resourceId: String?,
    val bounds: List<Int>,
    val ordinal: Int,
    val uniqueAtRecord: Boolean = false,
)

@Serializable
data class Anchors(
    val packageName: String?,
    val texts: List<String>,
)

@Serializable
data class RouteStep(
    val tool: String,
    val argsJson: String,
    val target: Selector?,
    val before: Anchors,
    val after: Anchors,
)

@Serializable
data class Route(
    val id: String,
    val template: String,
    val slots: Int,
    val packages: List<String>,
    val appVersions: Map<String, String>,
    val steps: List<RouteStep>,
    val successes: Int = 0,
    val consecutiveMisses: Int = 0,
    val missStep: Int? = null,
    val consecutiveBlocked: Int = 0,
    val blockedStep: Int? = null,
    val disabled: Boolean = false,
    val lastUsedMs: Long,
    val title: String? = null,
)

fun Route.withCurrentToolNames(legacy: LegacyNames, tools: ToolIndex): Route {
    var changed = false
    val mapped = steps.map { step ->
        val resolved = legacy.resolve(step.tool)
        if (resolved != null && resolved != step.tool && tools[resolved] != null) {
            changed = true
            step.copy(tool = resolved)
        } else {
            step
        }
    }
    return if (changed) copy(steps = mapped) else this
}

fun effectiveWrite(verb: Verb?, result: JsonObject): Boolean {
    if (result["ok"] != JsonPrimitive(true)) return false
    if (result["changed"] == JsonPrimitive(true)) return true
    if (result["verification"] == JsonPrimitive("match")) return true
    return verb in OPENS && result["changed"] != JsonPrimitive(false)
}

object RouteCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(r: Route): String = json.encodeToString(Route.serializer(), r)
    fun decode(s: String): Route = json.decodeFromString(Route.serializer(), s)
}

object RouteAnchors {
    const val MAX: Int = 3
    private const val MAX_LEN = 24
    private val VOLATILE = Regex("[0-9¥$€£%]")
    private val LIST_ROLES = setOf("list", "grid", "recycler", "scroll")

    fun stable(text: String): Boolean {
        val t = text.trim()
        return t.length in 1..MAX_LEN && !VOLATILE.containsMatchIn(t)
    }

    fun texts(s: ScreenSnapshot): List<String> {
        val containers = s.elements.filter { isContainer(it) && it.bounds.size == 4 }
        return s.elements
            .asSequence()
            .filter { !it.editable && !isContainer(it) }
            .filter { el -> containers.none { c -> inside(el.bounds, c.bounds) && el !== c } }
            .filter { stable(it.name) }
            .sortedBy { if (it.resourceId != null) 0 else 1 }
            .map { it.name.trim() }
            .distinct()
            .toList()
    }

    fun before(s: ScreenSnapshot, target: UiElement?): Anchors {
        val skip = target?.name?.trim()
        val picked = texts(s).filterNot { skip != null && it == skip }.take(MAX)
        return Anchors(packageName = s.packageName, texts = picked)
    }

    fun after(before: ScreenSnapshot, after: ScreenSnapshot): Anchors {
        val prev = texts(before).toSet()
        val picked = texts(after).filter { it !in prev }.take(MAX)
        return Anchors(packageName = after.packageName, texts = picked)
    }

    fun storedName(e: UiElement): String {
        if (e.editable) {
            return if (e.hint && stable(e.name)) e.name.trim() else ""
        }
        return if (stable(e.name)) e.name.trim() else ""
    }

    fun selector(s: ScreenSnapshot, e: UiElement): Selector {
        val name = storedName(e)
        val matches = s.elements.filter { cand ->
            cand.role == e.role &&
                cand.resourceId == e.resourceId &&
                (name.isEmpty() || cand.name.trim() == name)
        }
        val ordinal = matches.indexOfFirst { it.ref == e.ref }.let { if (it >= 0) it else 0 }
        val unique = matches.size == 1 && (name.isNotEmpty() || e.resourceId != null)
        return Selector(
            role = e.role,
            name = name,
            resourceId = e.resourceId,
            bounds = e.bounds,
            ordinal = ordinal,
            uniqueAtRecord = unique,
        )
    }

    fun elementAt(s: ScreenSnapshot, x: Int, y: Int): UiElement? {
        return s.elements
            .filter { el ->
                val b = el.bounds
                b.size == 4 && x in b[0]..b[2] && y in b[1]..b[3]
            }
            .minWithOrNull(
                compareBy<UiElement> { el ->
                    val b = el.bounds
                    (b[2] - b[0]).toLong() * (b[3] - b[1]).toLong()
                }.thenBy { el -> if (el.clickable) 0 else 1 },
            )
    }

    private fun isContainer(e: UiElement): Boolean =
        e.scrollable || e.role.lowercase() in LIST_ROLES

    private fun inside(inner: List<Int>, outer: List<Int>): Boolean {
        if (inner.size != 4 || outer.size != 4) return false
        return inner[0] >= outer[0] &&
            inner[1] >= outer[1] &&
            inner[2] <= outer[2] &&
            inner[3] <= outer[3]
    }
}
