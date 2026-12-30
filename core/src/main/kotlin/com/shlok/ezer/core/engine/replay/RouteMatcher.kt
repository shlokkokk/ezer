package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.decision.DecisionModel
import com.shlok.ezer.core.model.decision.DecisionPolicy
import com.shlok.ezer.core.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

data class RouteChoice(
    val route: Route,
    val slots: List<String>,
)

class RouteMatcher(
    private val model: ChatModel,
    val store: RouteStore,
    private val knowledge: KnowledgeStore,
    private val decision: DecisionModel? = null,
    private val onDecision: (String) -> Unit = {},
) {
    fun candidates(goal: String, limit: Int = 5): List<Route> {
        val goalBigrams = bigrams(PageValues.plain(goal))
        val matchedPkgs = knowledge.matchTask(goal).flatMap { it.packages }.toSet()
        return store.all()
            .asSequence()
            .filter { !it.disabled }
            .map { route ->
                val sim = jaccard(goalBigrams, bigrams(SLOT_N.replace(PageValues.plain(route.template), "\u0000")))
                val pkgMatch = route.packages.any { it in matchedPkgs }
                Triple(route, sim, pkgMatch)
            }
            .filter { (_, sim, pkgMatch) -> sim >= MIN_SIMILARITY || pkgMatch }
            .sortedByDescending { (_, sim, _) -> sim }
            .take(limit)
            .map { (route, _, _) -> route }
            .toList()
    }

    suspend fun choose(goal: String): RouteChoice? {
        val cands = candidates(goal)
        if (cands.isEmpty()) return null

        val extracted = cands.mapNotNull { route ->
            val slots = RouteSlots.extract(route, goal) ?: return@mapNotNull null
            validated(route, slots, goal)
        }

        if (extracted.size == 1 && extracted.single().route.slots == 0) {
            onDecision("single")
            return extracted.single()
        }

        if (decision != null && extracted.isNotEmpty()) {
            val state = buildJsonObject {
                put("currentRequest", PageValues.plain(goal))
                put(
                    "routes",
                    buildJsonObject {
                        extracted.forEachIndexed { idx, choice ->
                            val key = "route_${idx + 1}"
                            put(
                                key,
                                buildJsonObject {
                                    put("template", PageValues.plain(choice.route.template))
                                    put("boundParameters", JsonArray(choice.slots.map { JsonPrimitive(it) }))
                                    put("tools", JsonArray(choice.route.steps.map { JsonPrimitive(it.tool) }))
                                },
                            )
                        }
                    },
                )
            }
            val options = LinkedHashMap<String, String>()
            extracted.forEachIndexed { idx, choice ->
                options["route_${idx + 1}"] = PageValues.plain(choice.route.template)
            }
            options["skip"] = "Do not reuse a route; let the main model plan this request."
            val instructions = Prompts.role("route_decision")
            val applicability =
                "Does at least one supplied route fulfill the entire currentRequest without adding an action, dropping a constraint, or changing its meaning?"

            val picked = try {
                withTimeoutOrNull(DECISION_TIMEOUT_MS) {
                    decision.choose(state, instructions, options, applicability)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

            if (picked != null && picked.probability >= DecisionPolicy.MIN_PROBABILITY) {
                if (picked.choice == "skip") {
                    onDecision("skipped")
                    return null
                }
                val idx = picked.choice.removePrefix("route_").toIntOrNull()?.minus(1)
                val app = picked.applicable
                if (idx != null && idx in extracted.indices && app != null && app in DecisionPolicy.MIN_APPLICABLE..1.0) {
                    onDecision("selected")
                    return extracted[idx]
                }
            }
            onDecision("fallback")
        }

        val prompt = buildString {
            append("User request: ")
            append(PageValues.plain(goal))
            append("\n\nApproach templates:\n")
            cands.forEachIndexed { idx, route ->
                append("${idx + 1}. ${PageValues.plain(route.template)}\n")
            }
        }
        val reply = try {
            withTimeoutOrNull(TIMEOUT_MS) {
                model.complete(PROMPT, listOf(Message(Role.User, listOf(Part.Text(prompt)), com.shlok.ezer.core.model.Author.Ezer)), emptyList())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null

        val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        return parse(text, cands, goal)
    }

    companion object {
        const val MIN_SIMILARITY: Double = 0.3
        const val TIMEOUT_MS: Long = 20_000L
        private const val DECISION_TIMEOUT_MS: Long = 10_000L
        private val SLOT_N = Regex("\\{(\\d+)\\}")

        val PROMPT: String by lazy { Prompts.role("route_match") }

        internal fun parse(text: String, candidates: List<Route>, said: String): RouteChoice? {
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val obj = try {
                Json.parseToJsonElement(text.substring(start, end + 1)) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return null

            val routeEl = obj["route"] ?: return null
            if (routeEl is JsonNull) return null
            val index = (routeEl as? JsonPrimitive)?.intOrNull ?: return null
            val route = candidates.getOrNull(index - 1) ?: return null

            val slotsEl = obj["slots"] as? JsonArray ?: return null
            val slots = mutableListOf<String>()
            for (item in slotsEl) {
                val prim = item as? JsonPrimitive ?: return null
                if (!prim.isString) return null
                slots += prim.content
            }
            return validated(route, slots, said)
        }

        internal fun validated(route: Route, slots: List<String>, said: String): RouteChoice? {
            if (slots.size != route.slots) return null
            if (slots.any { it.isBlank() }) return null
            val goal = PageValues.plain(said)
            for (slot in slots) {
                val first = goal.indexOf(slot)
                if (first < 0) return null
                if (goal.indexOf(slot, first + 1) >= 0) return null
            }
            val filled = SLOT_PLACEHOLDER.replace(PageValues.plain(route.template)) { match ->
                val idx = match.groupValues[1].toIntOrNull()?.minus(1) ?: return@replace match.value
                slots.getOrNull(idx) ?: match.value
            }
            if (filled.filterNot(Char::isWhitespace) != goal.filterNot(Char::isWhitespace)) return null
            return RouteChoice(route, slots)
        }

        private val SLOT_PLACEHOLDER = Regex("""\{(\d+)\}""")

        internal fun bigrams(s: String): Set<String> =
            s.lowercase()
                .filterNot { it.isWhitespace() }
                .windowed(2)
                .filter { '\u0000' !in it }
                .toSet()

        internal fun jaccard(a: Set<String>, b: Set<String>): Double =
            if (a.isEmpty() || b.isEmpty()) 0.0 else a.intersect(b).size.toDouble() / a.union(b).size
    }
}
