package com.shlok.ezer.core.learn.replay

import com.shlok.ezer.core.miniapp.PageValues

interface RouteStore {
    fun all(): List<Route>
    fun put(r: Route)
    fun remove(id: String)
    fun clear()
    fun count(): Int

    
    fun update(id: String, change: (Route) -> Route?) {
        all().firstOrNull { it.id == id }?.let(change)?.let(::put)
    }

    
    fun putReplacing(r: Route) {
        val old = all().filter { sameTemplate(it, r) }
        put(replacing(r, old))
        old.filter { it.id != r.id }.forEach { remove(it.id) }
    }
}

fun Route.restored(): Route = copy(disabled = false, consecutiveMisses = 0, missStep = null, consecutiveBlocked = 0, blockedStep = null)

const val ROUTE_DISABLED_STATE = "route_disabled"

fun sameTemplate(a: Route, b: Route): Boolean = PageValues.plain(a.template) == PageValues.plain(b.template)

fun samePath(a: Route, b: Route): Boolean =
    a.steps.size == b.steps.size && a.steps.zip(b.steps).all { (x, y) -> x.tool == y.tool && x.argsJson == y.argsJson && x.target == y.target }

fun replacing(r: Route, old: List<Route>): Route {
    val successes = maxOf(r.successes, old.maxOfOrNull { it.successes } ?: 0)
    val title = r.title ?: old.firstNotNullOfOrNull { it.title }
    val same = old.firstOrNull { samePath(it, r) } ?: return r.copy(successes = successes, title = title)
    return r.copy(successes = successes, consecutiveMisses = same.consecutiveMisses, missStep = same.missStep,
        consecutiveBlocked = same.consecutiveBlocked, blockedStep = same.blockedStep, disabled = same.disabled, title = title)
}
