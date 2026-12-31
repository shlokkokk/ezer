package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.engine.trigger.nextCalendarAt
import com.shlok.ezer.core.engine.trigger.normalizedCalendarTimes
import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.NoticeHit
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSource
import java.time.ZoneId
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What brings new data into a mini app by itself: a plan with a goal, or a notification that is written down. */
object Feeds {
    private const val MINUTE_MS = 60_000L
    private const val GAP = "\u0000"

    /** `(?<name>`, but not one with a backslash in front of it. */
    private val NAMED_GROUP = Regex("(?<!\\\\)\\(\\?<([a-zA-Z][a-zA-Z0-9]*)>")

    /** The plan of [feed]. A feed for notifications has none. */
    fun trigger(appId: String, feed: FeedDecl, threadId: String, id: String, nowMs: Long, zone: ZoneId): TriggerDefinition {
        val plan = TriggerDefinition(id = id, threadId = threadId, goal = goal(appId, feed), nextAtMs = nowMs, source = TriggerSource.User, miniappId = appId, miniappFeed = feed.id)
        fun every(minutes: Int) = (minutes * MINUTE_MS).let { plan.copy(nextAtMs = nowMs + it, intervalMs = it) }
        val schedule = feed.on.schedule
        val web = feed.on.webCheck
        return when {
            schedule != null && schedule.dailyAt.isNotEmpty() -> {
                val clocks = normalizedCalendarTimes(schedule.dailyAt)
                val days = schedule.weekdays.distinct().sorted()
                plan.copy(nextAtMs = nextCalendarAt(clocks, zone.id, days, nowMs), calendarTime = clocks.first(), calendarTimes = if (clocks.size > 1) clocks else emptyList(), calendarZone = zone.id, calendarDays = days)
            }
            schedule != null -> every(requireNotNull(schedule.everyMinutes) { "feed ${feed.id}: schedule needs everyMinutes or dailyAt" })
            web != null -> every(web.everyMinutes).copy(conditionGoal = web.condition, notifyWhen = ConditionNotify.EachTimeMet)
            else -> throw IllegalArgumentException("feed ${feed.id}: only schedule and webCheck feeds become plans")
        }
    }

    /** The goal of the task, with what the task has to do with its result. */
    fun goal(appId: String, feed: FeedDecl): String {
        require(!feed.goal.isNullOrBlank()) { "feed ${feed.id} has no goal" }
        return Feedback.format("miniapp.feed_goal", "goal" to feed.goal, "id" to appId, "then" to feed.then)
    }

    /** [text] without what [goal] put behind it, for people to read. */
    fun ownGoal(text: String): String {
        val added = Feedback.format("miniapp.feed_goal", "goal" to GAP, "id" to GAP, "then" to GAP).split(GAP).getOrNull(1).orEmpty()
        return if (added.isBlank()) text else text.substringBeforeLast(added, text)
    }

    /** The name of a task that a feed started, null when [text] is no goal of a feed. */
    fun runTitle(appId: String, manifest: MiniAppManifest?, text: String): String? =
        manifest?.feeds?.firstOrNull { !it.goal.isNullOrBlank() && goal(appId, it) == text }?.title?.ifBlank { null } ?: ownGoal(text).takeIf { it != text && it.isNotBlank() }

    fun planTitle(plan: TriggerDefinition, manifest: MiniAppManifest?): String? =
        if (plan.miniappId == null || plan.miniappFeed == null) null else manifest?.feeds?.firstOrNull { it.id == plan.miniappFeed }?.title?.ifBlank { null }

    /** The feeds that want this notification, with the values that are known without the model. The apps the user picked count before the ones the mini app names. */
    fun matchNotice(feeds: List<Pair<FeedDecl, FeedState>>, pkg: String, text: String, manifest: MiniAppManifest): List<NoticeHit> = feeds.mapNotNull { (feed, state) ->
        val on = feed.on.notification
        if (on == null || state.apps.ifEmpty { on.apps }.let { it.isNotEmpty() && pkg !in it }) return@mapNotNull null
        val match = runCatching { Regex(on.match) }.getOrNull()?.find(text) ?: return@mapNotNull null
        val then = manifest.actions[feed.then]
        val accepted = then?.let { acceptedColumns(it, manifest) }.orEmpty()
        val captured = groupNames(on.match).filter { it in accepted }.mapNotNull { name -> runCatching { match.groups[name] }.getOrNull()?.let { name to JsonPrimitive(it.value) } }
        hit(feed, then, manifest, feed.fill + captured)
    }

    private fun hit(feed: FeedDecl, then: ActionDecl?, manifest: MiniAppManifest, params: Map<String, JsonElement>) = NoticeHit(
        feed, JsonObject(params), then != null && requiredParams(then, manifest).all { present(params[it]) },
        // Only a new row has gaps. In a change the columns that are left out stay as they are.
        if (then?.kind != ActionKind.insert) emptyList() else acceptedColumns(then, manifest).filter { !present(params[it]) && columnsOf(then, manifest)[it]?.default == null },
    )

    /** Asks a model for the values [action] takes. */
    fun extractPrompt(action: ActionDecl, manifest: MiniAppManifest, text: String): String {
        val columns = columnsOf(action, manifest)
        val required = requiredParams(action, manifest)
        val fields = acceptedColumns(action, manifest).joinToString("\n") { name ->
            val c = columns[name]
            "- $name${if (name in required) "*" else ""} (${if (c?.type == ColType.enum) "enum: " + c.values.joinToString(" | ") else c?.type?.name ?: "text"})"
        }
        return Prompts.fill(Prompts.role("miniapp_extract"), mapOf("fields" to fields, "notice" to Untrusted.wrap(text, "notification")))
    }

    fun parseExtract(reply: String): JsonObject? = firstJsonObject(reply)

    /** [hit] with what the model found, only where nothing is known yet. */
    fun fillExtracted(hit: NoticeHit, extracted: JsonObject, manifest: MiniAppManifest): NoticeHit {
        val then = manifest.actions[hit.feed.then] ?: return hit
        val accepted = acceptedColumns(then, manifest)
        return hit(hit.feed, then, manifest, hit.params + extracted.filter { (name, v) -> name in accepted && present(v) && !present(hit.params[name]) })
    }

    internal fun groupNames(pattern: String): List<String> = NAMED_GROUP.findAll(pattern).map { it.groupValues[1] }.distinct().toList()

    private fun columnsOf(action: ActionDecl, manifest: MiniAppManifest): Map<String, ColumnDecl> = manifest.tables[action.table]?.columns.orEmpty()

    /** What [action] can be given. */
    internal fun acceptedColumns(action: ActionDecl, manifest: MiniAppManifest): List<String> =
        if (action.kind == ActionKind.insert || action.kind == ActionKind.update) action.params ?: columnsOf(action, manifest).keys.toList() else emptyList()

    /** What [action] cannot do without. */
    internal fun requiredParams(action: ActionDecl, manifest: MiniAppManifest): List<String> = when (action.kind) {
        ActionKind.insert -> columnsOf(action, manifest).filterValues { it.required && it.default == null }.keys.toList()
        ActionKind.update, ActionKind.delete -> listOf("_id")
        else -> emptyList()
    }

    internal fun present(v: JsonElement?): Boolean = v != null && v !is JsonNull && !(v is JsonPrimitive && v.isString && v.content.isBlank())
}
