package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.engine.knowledge.SiteMatch
import com.shlok.ezer.core.engine.knowledge.SkillPlaces
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.PlaceKind
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.argStr
import com.shlok.ezer.core.tool.parseArgs
import com.shlok.ezer.core.tool.placeAfter
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Which of the skills a task read it also went by: something was done after reading, in an app or site the skill is for. */
object SkillFollow {
    private val TRUE = JsonPrimitive(true)

    fun followed(events: List<RunEvent>, used: List<RunEvent.SkillUsed>, tools: ToolIndex, places: (String) -> SkillPlaces?): Set<String> {
        val done = events.filterIsInstance<RunEvent.ToolResult>().filter { tools.verb(it.tool) in ACTION_VERBS }
            .map { Triple(it.atMs, tools.verb(it.tool), parseArgs(it.resultJson)) }
            .filter { (_, _, answer) -> answer["ok"] == TRUE }
        return used.groupBy({ it.name }, { it.atMs }).filter { (name, readAt) ->
            val meant = places(name) ?: SkillPlaces()
            done.any { (at, verb, answer) -> at > readAt.min() && (!meant.declared || meant.has(placeOf(verb, answer))) }
        }.keys
    }

    private fun SkillPlaces.has(place: Place?): Boolean = when (place?.kind) {
        PlaceKind.App -> place.name in packages
        PlaceKind.Site -> SiteMatch.score(place.name, domains.toList()) != null
        else -> false
    }

    /** Where the action was done. An action that led somewhere else says only where it ended, so it names no place. */
    private fun placeOf(verb: Verb?, answer: JsonObject): Place? {
        answer.argStr("actionApp")?.let { return Place.app(it) }
        answer.argStr("actionSite")?.let { return Place.site(it) }
        if (verb == Verb.LaunchApp) {
            // With a list to choose from, or a question to the user, the app is not open yet.
            (answer["opened"] as? JsonObject)?.takeIf { it["picker"] != TRUE && it["needsUser"] != TRUE }?.argStr("package")?.let { return Place.app(it) }
        } else if (verb != Verb.Navigate && (answer["effect"] as? JsonObject)?.argStr("kind") == "place_changed") {
            return null
        }
        return placeAfter(verb, answer)
    }
}
