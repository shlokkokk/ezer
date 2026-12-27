package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.engine.knowledge.SiteMatch
import com.shlok.ezer.core.engine.knowledge.SkillPlaces
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

object SkillFollow {
    private val json = Json { ignoreUnknownKeys = true }

    fun followed(
        events: List<RunEvent>,
        used: List<RunEvent.SkillUsed>,
        tools: ToolIndex,
        places: (String) -> SkillPlaces,
    ): Set<String> {
        if (used.isEmpty()) return emptySet()
        val earliest = LinkedHashMap<String, Long>()
        for (u in used) {
            val prev = earliest[u.name]
            if (prev == null || u.atMs < prev) earliest[u.name] = u.atMs
        }
        val results = events.filterIsInstance<RunEvent.ToolResult>()
        val out = LinkedHashSet<String>()
        for ((name, readAt) in earliest) {
            val p = places(name)
            val matched = results.any { r ->
                if (r.atMs <= readAt) return@any false
                val verb = tools.verb(r.tool) ?: return@any false
                if (verb !in ACTION_VERBS) return@any false
                val obj = parseObject(r.resultJson) ?: return@any false
                if ((obj["ok"] as? JsonPrimitive)?.booleanOrNull != true) return@any false
                if (!p.declared) return@any true
                matchesPlace(verb, obj, p)
            }
            if (matched) out.add(name)
        }
        return out
    }

    private fun matchesPlace(verb: Verb, obj: JsonObject, places: SkillPlaces): Boolean = when (verb) {
        Verb.Navigate, Verb.Upload, Verb.Tabs -> {
            val url = (obj["url"] as? JsonPrimitive)?.content
                ?: (obj["host"] as? JsonPrimitive)?.content
                ?: return false
            val host = hostOf(url) ?: return false
            SiteMatch.score(host, places.domains.toList()) != null
        }
        Verb.LaunchApp, Verb.Tap, Verb.Scroll, Verb.Swipe, Verb.TypeText,
        Verb.ClearText, Verb.Back, Verb.PressKey, Verb.ShareText,
        -> {
            val opened = obj["opened"] as? JsonObject
            val screen = obj["screen"] as? JsonObject
            val pkg = (obj["package"] as? JsonPrimitive)?.content
                ?: (obj["packageName"] as? JsonPrimitive)?.content
                ?: (obj["app"] as? JsonPrimitive)?.content
                ?: (opened?.get("package") as? JsonPrimitive)?.content
                ?: (screen?.get("currentApp") as? JsonPrimitive)?.content
                ?: return false
            pkg in places.packages
        }
        else -> true
    }

    private fun hostOf(url: String): String? {
        val noScheme = url.substringAfter("://", url)
        val hostPort = noScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = hostPort.substringBefore(':').lowercase().trim()
        return host.ifEmpty { null }
    }

    private fun parseObject(raw: String): JsonObject? = try {
        json.parseToJsonElement(raw) as? JsonObject
    } catch (_: Exception) {
        null
    }
}
