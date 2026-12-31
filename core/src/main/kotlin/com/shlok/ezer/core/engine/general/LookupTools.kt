package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.engine.knowledge.BundledScripts
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.GuideView
import com.shlok.ezer.core.engine.knowledge.KNOWLEDGE_KINDS
import com.shlok.ezer.core.engine.knowledge.PERSONAL_KIND
import com.shlok.ezer.core.engine.knowledge.SKILL_KINDS
import com.shlok.ezer.core.engine.knowledge.toolsNote
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** The two halves of the library: how apps and sites are laid out, and how a kind of task is done. */
internal enum class Shelf(val search: String, val read: String, val kinds: Set<String>) {
    Knowledge("knowledge_search", "knowledge_read", KNOWLEDGE_KINDS),
    Skills("skill_search", "skill_read", SKILL_KINDS),
}

private val ATTACHMENT = textField("Optional relative path of an attachment listed in files, e.g. references/stations.md.")

internal class ShelfSearch(private val shelf: Shelf, private val library: GuideCatalog, label: String, verb: Verb, about: String, field: Pair<String, JsonObject>? = null) :
    GeneralTool(shelf.search, verb, Risk.Read, Leaves.Nothing, label) {
    override val sheet = sheet("query" to textField(about, max = 200), *listOfNotNull(field).toTypedArray(), required = listOf("query"))
    private val choosable = field != null

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val query = args.text("query", max = 200)!!
        val kind = if (choosable) args.choice("kind", shelf.kinds.toList()) else null
        return answer {
            putJsonArray("matches") {
                library.find(query, kind, among = shelf.kinds).forEach {
                    addJsonObject { put("name", it.name); put("display", it.display); put("kind", it.kind); put("description", it.description) }
                }
            }
        }
    }

    companion object {
        fun knowledge(library: GuideCatalog) = ShelfSearch(Shelf.Knowledge, library, "Look up app/site knowledge", Verb.KnowledgeSearch,
            "App or website name, alias or topic words, 1-200 characters.",
            "kind" to textField("Only this kind: app (a phone app) or site (a website).", Shelf.Knowledge.kinds.toList()))
        fun skills(library: GuideCatalog) = ShelfSearch(Shelf.Skills, library, "Look up skills", Verb.SkillSearch, "Words for the kind of task, 1-200 characters.")
    }
}

internal class ShelfRead(
    private val shelf: Shelf, private val library: GuideCatalog, private val own: PersonalSkills?, private val scripts: () -> BundledScripts?,
    label: String, verb: Verb, name: String,
) : GeneralTool(shelf.read, verb, Risk.Read, Leaves.Nothing, label) {
    override val sheet = sheet("name" to textField(name), "file_path" to ATTACHMENT, required = listOf("name"))

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val name = args.text("name")!!
        val runner = scripts()
        val found = when (val view = library.view(name, args.text("file_path"), toolsNote(runner?.offered() == true), shelf.kinds)) {
            is GuideView.Failed -> return failed(view.error, view.message)
            is GuideView.Found -> view
        }
        val mine = if (found.info.kind == PERSONAL_KIND) own?.get(found.info.name) else null
        val source = library.scriptSource(found.info)
        val shipped = if (source.isNotEmpty() && runner?.ready() == true) runner.scripts(source) else emptyList()
        return answer {
            put("name", found.info.name); put("kind", found.info.kind); put("file", found.file); put("content", found.content); put("truncated", found.truncated)
            put("files", JsonArray(found.info.files.map(::JsonPrimitive)))
            mine?.let { put("version", PersonalSkills.version(it.markdown)) }
            if (shipped.isNotEmpty()) {
                put("scriptSource", source)
                putJsonArray("scripts") { shipped.forEach { s -> addJsonObject { put("file", s.file); put("runnable", s.runnable); s.reason?.let { put("reason", it) } } } }
            }
        }
    }

    companion object {
        fun knowledge(library: GuideCatalog, scripts: () -> BundledScripts?) = ShelfRead(Shelf.Knowledge, library, null, scripts, "Read app/site knowledge", Verb.KnowledgeRead,
            "Name from knowledge_search or from the knowledge given to you, optionally as app:<name> or site:<domain>.")
        fun skills(library: GuideCatalog, own: PersonalSkills?, scripts: () -> BundledScripts?) = ShelfRead(Shelf.Skills, library, own, scripts, "Read skill", Verb.SkillRead,
            "Skill name from skill_search or from a skill list given to you, optionally as skill:<name> or personal:<name>.")
    }
}
