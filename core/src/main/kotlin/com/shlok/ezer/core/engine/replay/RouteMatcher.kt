package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.learn.replay.Route
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.decision.DecisionModel
import com.shlok.ezer.core.model.decision.DecisionPolicy
import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.engine.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** A route, and what stands in its places this time. */
data class RouteChoice(val route: Route, val slots: List<String>)

/**
 * Finds the way that does exactly what was asked, or none. A model may pick one, but what it picks has to
 * give the request word by word: a way that is only similar would do something the user did not say.
 */
class RouteMatcher(
    private val model: ChatModel,
    val store: RouteStore,
    private val knowledge: KnowledgeStore?,
    /** A small model that is asked first. */
    private val decision: DecisionModel? = null,
    private val onDecision: (String) -> Unit = {},
) {
    /** Those worth a look: worded alike, or for an app the request is about. */
    fun candidates(goal: String, limit: Int = 5): List<Route> {
        val words = PageValues.plain(goal)
        val apps = knowledge?.matchTask(words, Int.MAX_VALUE)?.flatMap { it.packages }?.toSet().orEmpty()
        val said = pairs(words)
        return store.all().filterNot { it.disabled }
            .map { it to alike(said, pairs(Slots.blanked(PageValues.plain(it.template), HOLE))) }
            .filter { (route, alike) -> alike >= ALIKE_ENOUGH || route.packages.any { it in apps } }
            .sortedByDescending { (_, alike) -> alike }.take(limit).map { (route, _) -> route }
    }

    suspend fun choose(goal: String): RouteChoice? {
        val routes = candidates(goal).ifEmpty { return null }
        val fitting = routes.mapNotNull { route -> Slots.read(route, goal)?.let { RouteChoice(route, it) } }
        // The very same request once more leaves nothing to decide.
        fitting.singleOrNull()?.takeIf { it.route.slots == 0 }?.let { onDecision("single"); return it }
        if (decision != null && fitting.isNotEmpty()) when (val said = decide(decision, goal, fitting)) {
            is Decided.Take -> { onDecision("selected"); return said.choice }
            Decided.None -> { onDecision("skipped"); return null }
            Decided.Unsure -> onDecision("fallback")
        }
        return ask(goal, routes)
    }

    private sealed interface Decided {
        class Take(val choice: RouteChoice) : Decided
        data object None : Decided
        data object Unsure : Decided
    }

    private suspend fun decide(model: DecisionModel, goal: String, fitting: List<RouteChoice>): Decided {
        val byId = fitting.withIndex().associate { (i, choice) -> "route_$i" to choice }
        val state = buildJsonObject {
            put("currentRequest", goal)
            put("routes", buildJsonObject {
                for ((id, choice) in byId) put(id, buildJsonObject {
                    put("template", choice.route.template)
                    put("boundParameters", strings(choice.slots.map { PageValues.excerpt(goal, it) }))
                    put("tools", strings(choice.route.steps.map { it.tool }))
                })
            })
        }
        val picked = orNothing(DECISION_MS) { model.choose(state, Prompts.role("route_decision"), byId.mapValues { it.value.route.template } + (SKIP to SKIP_MEANS), WHOLE_REQUEST) }
        if (picked == null || picked.probability !in DecisionPolicy.MIN_PROBABILITY..1.0) return Decided.Unsure
        if (picked.choice == SKIP) return Decided.None
        val whole = picked.applicable?.let { it in DecisionPolicy.MIN_APPLICABLE..1.0 } == true
        return byId[picked.choice]?.takeIf { whole }?.let { Decided.Take(it) } ?: Decided.Unsure
    }

    private suspend fun ask(goal: String, routes: List<Route>): RouteChoice? {
        val list = routes.withIndex().joinToString("\n") { (i, route) -> "${i + 1}. ${route.template}" }
        val question = Message(Role.User, listOf(Part.Text("User request: $goal\n\nApproach templates:\n$list")), Author.Ezer)
        val reply = orNothing(MODEL_MS) { model.complete(Prompts.role("route_match"), listOf(question), emptyList()) } ?: return null
        return read(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }, routes, goal)
    }

    companion object {
        private const val ALIKE_ENOUGH = 0.3
        private const val DECISION_MS = 10_000L
        private const val MODEL_MS = 20_000L
        private const val HOLE = "\u0000"
        private const val SKIP = "skip"
        private const val SKIP_MEANS = "Do not reuse a route; let the main model plan this request."
        private const val WHOLE_REQUEST =
            "Does at least one supplied route fulfill the entire currentRequest without adding an action, dropping a constraint, or changing its meaning?"

        /** The answer `{"route": 2, "slots": ["..."]}`, wherever in [text] it stands. */
        internal fun read(text: String, routes: List<Route>, goal: String): RouteChoice? {
            val from = text.indexOf('{')
            val to = text.lastIndexOf('}')
            if (from < 0 || to < from) return null
            val json = Json.jsonObjectOrNull(text.substring(from, to + 1)) ?: return null
            val number = (json["route"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull ?: return null
            val route = routes.getOrNull(number - 1) ?: return null
            val given = json["slots"] as? JsonArray ?: emptyList<JsonElement>()
            val slots = given.map { value -> (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return null }
            return RouteChoice(route, slots).takeIf { Slots.fits(route, slots, goal) }
        }

        /** A model that fails or takes too long only means that nobody helps. */
        private suspend fun <T : Any> orNothing(limitMs: Long, ask: suspend () -> T): T? = try {
            withTimeoutOrNull(limitMs) { ask() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        private fun strings(all: List<String>) = JsonArray(all.map(::JsonPrimitive))

        /** Every two letters that stand together, which works for languages without spaces too. */
        private fun pairs(text: String): Set<String> = text.lowercase().filterNot(Char::isWhitespace).windowed(2).filterNot { HOLE in it }.toSet()

        private fun alike(a: Set<String>, b: Set<String>): Double = if (a.isEmpty() || b.isEmpty()) 0.0 else a.count { it in b }.let { both -> both.toDouble() / (a.size + b.size - both) }
    }
}
