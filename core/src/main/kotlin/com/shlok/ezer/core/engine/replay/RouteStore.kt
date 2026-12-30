package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.engine.miniapp.PageValues

const val ROUTE_DISABLED_STATE: String = "route_disabled"

interface RouteStore {
    fun all(): List<Route>
    fun put(r: Route)
    fun remove(id: String)
    fun clear()
    fun count(): Int

    fun update(id: String, change: (Route) -> Route?) {
        val current = all().firstOrNull { it.id == id } ?: return
        val next = change(current) ?: return
        put(next)
    }

    fun putReplacing(r: Route) {
        val existing = all().filter { sameTemplate(it, r) }
        val merged = replacing(r, existing)
        existing.forEach { remove(it.id) }
        put(merged)
    }
}

fun Route.restored(): Route = copy(
    disabled = false,
    consecutiveMisses = 0,
    missStep = null,
    consecutiveBlocked = 0,
    blockedStep = null,
)

fun sameTemplate(a: Route, b: Route): Boolean =
    PageValues.plain(a.template) == PageValues.plain(b.template)

fun samePath(a: Route, b: Route): Boolean {
    if (a.steps.size != b.steps.size) return false
    return a.steps.zip(b.steps).all { (x, y) ->
        x.tool == y.tool && x.argsJson == y.argsJson && x.target == y.target
    }
}

fun replacing(r: Route, old: List<Route>): Route {
    if (old.isEmpty()) return r
    val successes = maxOf(r.successes, old.maxOfOrNull { it.successes } ?: 0)
    val title = r.title ?: old.firstNotNullOfOrNull { it.title }
    val matchingPath = old.firstOrNull { samePath(it, r) }
    return if (matchingPath != null) {
        r.copy(
            successes = successes,
            title = title,
            consecutiveMisses = matchingPath.consecutiveMisses,
            missStep = matchingPath.missStep,
            consecutiveBlocked = matchingPath.consecutiveBlocked,
            blockedStep = matchingPath.blockedStep,
            disabled = matchingPath.disabled,
        )
    } else {
        r.copy(successes = successes, title = title)
    }
}
