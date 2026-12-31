package com.shlok.ezer.core.engine.replay

import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

object RouteRecorder {
    private val NO_ROUTE_VERBS = setOf(
        Verb.AskUser,
        Verb.RequestConfirmation,
        Verb.AskForList,
        Verb.HandToUser,
    )
    private val WAITING_STATES = setOf("waiting_input", "waiting_takeover", "no_answer")
    private val PROTECTED = Regex("\"protected\"\\s*:\\s*true|\"state\"\\s*:\\s*\"protected\"")
    private val NOT_SECRET = Regex("\"secret\"\\s*:\\s*false")
    private val STRIP_ARGS = setOf("ref", "snapshotId", "target")
    private const val MIN_SLOT = 2

    fun record(goal: String, events: List<RunEvent>, nowMs: Long, tools: ToolIndex): Route? {
        val ended = events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull() ?: return null
        if (ended.outcome != "succeeded") return null

        val routedCaps = tools.names
            .mapNotNull { name -> tools[name]?.takeIf { it.routable }?.capability }
            .toSet()

        if (events.any { spoils(it, tools, routedCaps) }) return null

        val targets = events.filterIsInstance<RunEvent.ActionTarget>()
        if (targets.any { it.incomplete }) return null

        val eligible = targets.filter { it.effective && tools[it.tool]?.routable == true }
        if (eligible.isEmpty() || eligible.size > MAX_ROUTE_STEPS) return null
        if (eligible.any { it.protected }) return null

        val resultsByCall = events
            .filterIsInstance<RunEvent.ToolResult>()
            .mapNotNull { r -> r.callId?.let { it to r } }
            .toMap()

        val plainGoal = PageValues.plain(goal)
        val slots = LinkedHashMap<String, Int>()
        val slotRanges = mutableListOf<Pair<IntRange, String>>()

        fun bindSlot(value: String): String? {
            if (value.length < MIN_SLOT) return null
            val existing = slots[value]
            if (existing != null) return "{$existing}"
            val first = plainGoal.indexOf(value)
            if (first < 0) return null
            val second = plainGoal.indexOf(value, first + 1)
            if (second >= 0) return null
            val range = first until (first + value.length)
            if (slotRanges.any { (r, _) -> r.first <= range.last && range.first <= r.last }) return null
            val slotIndex = slots.size + 1
            slots[value] = slotIndex
            val token = "{$slotIndex}"
            slotRanges += range to token
            return token
        }

        val steps = mutableListOf<RouteStep>()
        val packages = LinkedHashSet<String>()

        for (at in eligible) {
            val argsObj = try {
                Json.parseToJsonElement(at.argsJson) as? JsonObject
            } catch (_: SerializationException) {
                return null
            } ?: return null

            val verb = tools.verb(at.tool)
            val cleanedArgs = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
            for ((k, v) in argsObj) {
                if (k in STRIP_ARGS) continue
                cleanedArgs[k] = v
            }

            if (verb == Verb.TypeText) {
                val text = (cleanedArgs["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                if (text == Redactor.MASK) return null
                val res = at.callId?.let { resultsByCall[it] } ?: return null
                if (!NOT_SECRET.containsMatchIn(res.resultJson)) return null
                val token = bindSlot(text) ?: return null
                cleanedArgs["text"] = JsonPrimitive(token)
            }

            val selector = at.target?.let { oldSel ->
                val sel = Selector(oldSel.role, oldSel.name, oldSel.resourceId, oldSel.bounds, oldSel.ordinal, oldSel.uniqueAtRecord)
                val name = sel.name
                if (name.isEmpty()) {
                    sel
                } else {
                    val slotToken = if (name in plainGoal) {
                        bindSlot(name) ?: return null
                    } else if (slots.keys.any { it in name }) {
                        null
                    } else {
                        name
                    }
                    when {
                        slotToken == null -> sel.copy(name = "", uniqueAtRecord = false)
                        slotToken != name -> sel.copy(name = slotToken)
                        else -> sel
                    }
                }
            }

            val targetName = at.target?.name?.trim()
            val beforeTexts = at.before.texts
                .filter { RouteAnchors.stable(it) && it != targetName && slots.keys.none { s -> s in it } }
                .take(RouteAnchors.MAX)
            val afterTexts = at.after.texts
                .filter { RouteAnchors.stable(it) && it != targetName && slots.keys.none { s -> s in it } }
                .take(RouteAnchors.MAX)

            at.before.packageName?.takeIf { it.isNotBlank() }?.let { packages += it }
            at.after.packageName?.takeIf { it.isNotBlank() }?.let { packages += it }

            steps += RouteStep(
                tool = at.tool,
                argsJson = JsonObject(cleanedArgs).toString(),
                target = selector,
                before = Anchors(at.before.packageName, beforeTexts),
                after = Anchors(at.after.packageName, afterTexts),
            )
        }

        val template = if (slotRanges.isEmpty()) goal else PageValues.replaceSpans(goal, slotRanges, ours = true)
        val route = Route(
            id = UUID.randomUUID().toString(),
            template = template,
            slots = slots.size,
            packages = packages.toList(),
            appVersions = emptyMap(),
            steps = steps,
            lastUsedMs = nowMs,
        )
        return if (RouteCodec.encode(route).toByteArray(Charsets.UTF_8).size > MAX_ROUTE_BYTES) null else route
    }

    private fun spoils(e: RunEvent, tools: ToolIndex, routedCaps: Set<String>): Boolean = when (e) {
        is RunEvent.Takeover -> true
        is RunEvent.Confirmation -> true
        is RunEvent.State -> e.name in WAITING_STATES
        is RunEvent.Barrier -> e.kind == "payment"
        is RunEvent.ToolResult -> {
            val info = tools[e.tool]
            val barred = info != null && (
                info.verb in NO_ROUTE_VERBS ||
                    (info.capability != null && info.capability !in routedCaps)
                )
            barred || PROTECTED.containsMatchIn(e.resultJson)
        }
        else -> false
    }
}
