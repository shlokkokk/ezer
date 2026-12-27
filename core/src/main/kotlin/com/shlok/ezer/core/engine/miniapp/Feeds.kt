package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.NoticeHit
import com.shlok.ezer.core.model.ModelJson
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.screen.observation.Untrusted
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSource
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneId

/** Builds trigger definitions, prompts, and parameter payloads for mini app feeds. */
object Feeds {
    fun trigger(
        appId: String,
        feed: FeedDecl,
        threadId: String,
        triggerId: String,
        nowMs: Long,
        zone: ZoneId,
    ): TriggerDefinition? {
        val goalText = goal(appId, feed)
        val sched = feed.on.schedule
        if (sched != null) {
            return if (sched.dailyAt.isNotEmpty()) {
                val sortedClocks = sched.dailyAt.sorted()
                TriggerDefinition(
                    id = triggerId,
                    threadId = threadId,
                    goal = goalText,
                    nextAtMs = nowMs + 60_000L,
                    calendarTime = sortedClocks.first(),
                    calendarTimes = sortedClocks,
                    calendarZone = zone.id,
                    calendarDays = sched.weekdays.distinct().sorted(),
                    source = TriggerSource.Model,
                    miniappId = appId,
                    miniappFeed = feed.id,
                )
            } else {
                val every = (sched.everyMinutes ?: 15).coerceAtLeast(15) * 60_000L
                TriggerDefinition(
                    id = triggerId,
                    threadId = threadId,
                    goal = goalText,
                    nextAtMs = nowMs + every,
                    intervalMs = every,
                    source = TriggerSource.Model,
                    miniappId = appId,
                    miniappFeed = feed.id,
                )
            }
        }
        val web = feed.on.webCheck ?: return null
        val every = web.everyMinutes.coerceAtLeast(15) * 60_000L
        return TriggerDefinition(
            id = triggerId,
            threadId = threadId,
            goal = goalText,
            nextAtMs = nowMs + every,
            intervalMs = every,
            conditionGoal = web.condition,
            source = TriggerSource.Model,
            miniappId = appId,
            miniappFeed = feed.id,
        )
    }

    fun goal(appId: String, feed: FeedDecl): String {
        val base = feed.goal.orEmpty()
        return if (Feedback.has("miniapp.feed_goal")) {
            Feedback.format("miniapp.feed_goal", "goal" to base, "id" to appId, "then" to feed.then)
        } else {
            "$base\n\nCall miniapp_run on app $appId action ${feed.then} with its parameters."
        }
    }

    private const val MARK = "\u0000"

    fun ownGoal(text: String): String {
        val ending = Feedback.format("miniapp.feed_goal", "goal" to MARK, "id" to MARK, "then" to MARK)
            .split(MARK).getOrNull(1)?.takeIf { it.isNotBlank() } ?: return text
        return if (ending in text) text.substringBeforeLast(ending) else text
    }

    fun runTitle(appId: String, manifest: MiniAppManifest?, text: String): String {
        val name = manifest?.name ?: appId
        val short = text.lineSequence().firstOrNull()?.trim().orEmpty().take(40)
        return if (short.isNotEmpty()) "$name: $short" else name
    }

    fun planTitle(plan: TriggerDefinition, manifest: MiniAppManifest?): String? {
        val feedId = plan.miniappFeed ?: return null
        val feed = manifest?.feeds?.firstOrNull { it.id == feedId }
        return if (feed != null && manifest != null) "${manifest.name}: ${feed.title}" else plan.goal.take(40)
    }

    fun matchNotice(
        feeds: List<Pair<FeedDecl, FeedState>>,
        packageName: String,
        text: String,
        manifest: MiniAppManifest,
    ): List<NoticeHit> {
        val hits = mutableListOf<NoticeHit>()
        for ((feed, state) in feeds) {
            val notice = feed.on.notification ?: continue
            if (!state.enabled) continue
            if (state.apps.isNotEmpty() && packageName !in state.apps) continue
            val regex = runCatching { Regex(notice.match) }.getOrNull() ?: continue
            val m = regex.find(text) ?: continue

            val captured = LinkedHashMap<String, String>()
            for (g in groupNames(notice.match)) {
                val value = runCatching { m.groups[g]?.value }.getOrNull()
                if (value != null) captured[g] = value
            }

            val params = LinkedHashMap<String, JsonElement>()
            feed.fill.forEach { (k, v) ->
                params[k] = if (v is JsonPrimitive && v.isString) {
                    JsonPrimitive(fillTemplate(v.content, captured))
                } else {
                    v
                }
            }
            captured.forEach { (k, v) ->
                params.putIfAbsent(k, JsonPrimitive(v))
            }

            val missing = missingRequired(manifest, feed, params)
            hits += NoticeHit(feed, JsonObject(params), complete = missing.isEmpty(), missing = missing)
        }
        return hits
    }

    fun extractPrompt(action: ActionDecl, manifest: MiniAppManifest, noticeText: String): String {
        val table = action.table?.let { manifest.tables[it] }
        val fieldsDesc = table?.columns?.entries?.joinToString("\n") { (name, col) ->
            val req = if (col.required && col.default == null) "*" else ""
            val vals = if (col.values.isNotEmpty()) " (${col.values.joinToString("|")})" else ""
            "- $name$req: ${col.type}$vals"
        }.orEmpty()
        val wrapped = Untrusted.wrap(noticeText, "notification")
        return Prompts.fill(
            Prompts.role("miniapp_extract"),
            mapOf("fields" to fieldsDesc, "notice" to wrapped),
        )
    }

    fun parseExtract(reply: String): JsonObject? = ModelJson.firstObject(reply)

    fun fillExtracted(hit: NoticeHit, extracted: JsonObject, manifest: MiniAppManifest): NoticeHit {
        val merged = LinkedHashMap<String, JsonElement>(hit.params)
        extracted.forEach { (k, v) ->
            if (k !in merged && k !in SchemaSql.INTERNAL_COLUMNS) {
                merged[k] = v
            }
        }
        val missing = missingRequired(manifest, hit.feed, merged)
        return hit.copy(params = JsonObject(merged), complete = missing.isEmpty(), missing = missing)
    }

    private fun groupNames(pattern: String): List<String> =
        Regex("\\(\\?<([a-zA-Z][a-zA-Z0-9]*)>").findAll(pattern).map { it.groupValues[1] }.distinct().toList()

    private fun missingRequired(manifest: MiniAppManifest, feed: FeedDecl, params: Map<String, JsonElement>): List<String> {
        val action = manifest.actions[feed.then] ?: return emptyList()
        val table = action.table?.let { manifest.tables[it] } ?: return emptyList()
        if (action.kind == ActionKind.update || action.kind == ActionKind.delete) {
            return if ("_id" in params) emptyList() else listOf("_id")
        }
        val allowed = action.params?.toSet() ?: table.columns.keys
        return table.columns.entries
            .filter { (k, col) -> k in allowed && col.required && col.default == null && k !in params }
            .map { it.key }
    }
}
