package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.engine.net.UrlHost
import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.PlaceKind
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.argStr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class ActionLine(
    val step: Int,
    val tool: String,
    val target: String?,
    val where: String?,
    val changed: Boolean?,
    val error: String?,
    val typed: Boolean = false,
)

/** What a task did, one line for each action, with the names on the screen instead of its private references. What was typed is never in it. */
object ActionDigest {
    private val ELEMENT = Regex(""""ref":"(@e\d+)","role":"[^"]*","name":("(?:[^"\\]|\\.)*")""")
    private val APP_NOW = Regex(""""currentApp":"([^"]+)"""")
    private val SITE_NOW = Regex(""""currentSite":"([^"]+)"""")
    private val LOOKS = setOf(Verb.Observe, Verb.ListElements)
    private val NO_TARGET = setOf(Verb.RunCommand, Verb.RunBundledScript, Verb.WriteFile, Verb.ShareFile, Verb.Upload)

    /** Follows a task through its events. The answers can be cut short, so they are searched and not read as JSON. */
    private class Walk(private val tools: ToolIndex) {
        private val asked = HashMap<Int, JsonObject>()
        private var names = emptyMap<String, String>()
        private var place: Place? = null

        fun see(e: RunEvent) {
            when (e) {
                is RunEvent.ModelReply -> e.argsJson?.let(Json::jsonObjectOrNull)?.let { asked[e.step] = it }
                is RunEvent.Observed -> if (e.kind == ObsKind.Read.wire) place = standsFor(e.place) ?: place
                is RunEvent.ToolResult -> {
                    val looked = tools.verb(e.tool) in LOOKS
                    if (looked) names = ELEMENT.findAll(e.resultJson).associate { it.groupValues[1] to unquoted(it.groupValues[2]) }
                    val app = APP_NOW.find(e.resultJson)?.let { Place.app(it.groupValues[1]) }
                    val site = SITE_NOW.find(e.resultJson)?.let { Place.site(it.groupValues[1]) }
                    place = site ?: app ?: place
                }
                else -> Unit
            }
        }

        fun line(e: RunEvent.ToolResult, verb: Verb): ActionLine {
            val args = asked[e.step]
            fun arg(name: String) = (args?.get(name) as? JsonPrimitive)?.contentOrNull
            val host = if (verb == Verb.Navigate) arg("url")?.let(UrlHost::of) else null
            when (verb) {
                Verb.LaunchApp, Verb.ShareText -> arg("package")?.let { place = Place.app(it) }
                Verb.Navigate -> host?.let { place = Place.site(it) }
                else -> Unit
            }
            val target = when (verb) {
                Verb.LaunchApp, Verb.ShareText -> arg("package")
                Verb.PressKey -> arg("key") ?: arg("keys")
                Verb.Navigate -> host
                Verb.Tabs -> arg("action")
                in NO_TARGET -> null
                else -> arg("ref")?.let(names::get)?.takeIf { it.isNotBlank() }
            }
            val where = place?.let { if (it.kind == PlaceKind.Site) "Site ${it.name}" else it.name }
            val error = (Json.jsonObjectOrNull(e.resultJson)?.get("error") as? JsonPrimitive)?.contentOrNull
            return ActionLine(e.step, e.tool, target, where, e.changed, error, typed = verb == Verb.TypeText)
        }

        private fun standsFor(place: Place?): Place? = when (place?.kind) {
            PlaceKind.App, PlaceKind.Site -> place
            PlaceKind.Page -> UrlHost.of(place.name)?.let(Place::site)
            else -> null
        }

        private fun unquoted(text: String) = Json.jsonObjectOrNull("{\"name\":$text}")?.argStr("name").orEmpty()
    }

    fun of(events: List<RunEvent>, tools: ToolIndex, maxLines: Int = 60): List<ActionLine> {
        val walk = Walk(tools)
        val lines = ArrayList<ActionLine>()
        for (e in events) {
            walk.see(e)
            val verb = (e as? RunEvent.ToolResult)?.let { tools.verb(it.tool) }?.takeIf { it in ACTION_VERBS } ?: continue
            if (lines.size == maxLines) break
            lines += walk.line(e, verb)
        }
        return lines
    }

    fun render(lines: List<ActionLine>): String = lines.joinToString("\n") { l ->
        listOfNotNull(
            "${l.step}. ${l.tool}",
            l.target?.let { "\"$it\"" },
            "type <input>".takeIf { l.typed },
            l.where?.let { "in $it" },
            when {
                l.error != null -> "error: ${l.error}"
                l.changed == true -> "applied"
                l.changed == false -> "screen unchanged"
                else -> null
            },
        ).joinToString(" ")
    }
}
