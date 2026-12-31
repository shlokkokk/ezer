package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.tool.FormerNames
import com.shlok.ezer.core.learn.replay.Route
import com.shlok.ezer.core.tool.ToolIndex
import kotlinx.serialization.json.Json

/** The ways that worked. One request has one way: a newer one takes its place. */
interface RouteStore {
    fun all(): List<Route>
    fun put(r: Route)
    fun remove(id: String)
    fun clear()
    fun count(): Int

    fun update(id: String, change: (Route) -> Route?) {
        val changed = all().firstOrNull { it.id == id }?.let(change) ?: return
        put(changed)
    }

    fun putReplacing(r: Route) {
        val before = all().filter { sameRequest(it, r) }
        put(inPlaceOf(before, r))
        for (old in before) if (old.id != r.id) remove(old.id)
    }

    companion object {
        const val MAX_STEPS = 60
        const val MAX_BYTES = 64 * 1024

        /** What the record says when a way is not tried any more. */
        const val SWITCHED_OFF = "route_disabled"
    }
}

object RouteCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(r: Route): String = json.encodeToString(Route.serializer(), r)
    fun decode(s: String): Route = json.decodeFromString(Route.serializer(), s)
}

fun sameRequest(a: Route, b: Route): Boolean = PageValues.plain(a.template) == PageValues.plain(b.template)

/** The same steps on the same elements. What stood around them may be different. */
private fun sameSteps(a: Route, b: Route) = a.steps.map { Triple(it.tool, it.argsJson, it.target) } == b.steps.map { Triple(it.tool, it.argsJson, it.target) }

/** [r] keeps what is known from [before]. When it is the same way once more, that it failed is known too. */
fun inPlaceOf(before: List<Route>, r: Route): Route {
    val kept = r.copy(successes = (before + r).maxOf { it.successes }, title = r.title ?: before.firstNotNullOfOrNull { it.title })
    val same = before.firstOrNull { sameSteps(it, r) } ?: return kept
    return kept.copy(
        consecutiveMisses = same.consecutiveMisses, missStep = same.missStep, consecutiveBlocked = same.consecutiveBlocked, blockedStep = same.blockedStep, disabled = same.disabled,
    )
}

/** Without the failures so far. */
fun Route.afresh(): Route = copy(disabled = false, consecutiveMisses = 0, missStep = null, consecutiveBlocked = 0, blockedStep = null)

/** A way that was saved before a tool got its present name. */
fun Route.withPresentNames(former: FormerNames, tools: ToolIndex): Route {
    if (steps.all { tools[it.tool] != null }) return this
    fun present(name: String) = if (tools[name] != null) name else former.resolve(name) { tools[it]?.routable == true } ?: name
    return copy(steps = steps.map { it.copy(tool = present(it.tool)) })
}
