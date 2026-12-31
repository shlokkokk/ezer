package com.shlok.ezer.core.general

import com.shlok.ezer.core.engine.agent.batch.DO_STEPS_TOOL
import com.shlok.ezer.core.engine.skills.SkillDeps
import com.shlok.ezer.core.engine.skills.SkillDiscovery
import com.shlok.ezer.core.engine.skills.SkillImporter
import com.shlok.ezer.core.engine.skills.SkillOrigin
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.tool.strArray
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object SkillImportTool : AgentTool {
    override val verb = Verb.SkillImport
    override val label = "Import skills"
    override val risk = Risk.Read
    private const val MAX_AT_ONCE = 30

    override val def = ToolDef("skill_import",
        Prompts.tool("skill_import"),
        mapOf(
            "source" to str("The link or owner/repo exactly as the user wrote it in this task: a GitHub repository, folder or SKILL.md link, a raw file link, or a zip link."),
            "skills" to strArray("Optional: only these skill names (from a previous skill_import result that listed them).", MAX_AT_ONCE),
        ), listOf("source"))

    override fun available(ctx: ToolContext) =
        ctx.config.personalSkills != null && ctx.config.skills != null && ctx.config.utterances != null && ctx.config.skillFetch != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val source = a.str("source", max = 500)!!.trim()
        val picks = a.strList("skills", 0, MAX_AT_ONCE)?.toSet().orEmpty()
        if (!ctx.config.utterances!!.contains(source)) return fail("source_not_from_user",
            "Import only from a link the user wrote in this task; '$source' is not in the user's own words.")
        val store = ctx.config.personalSkills!!
        val catalog = ctx.config.skills!!
        val fetched = try {
            withContext(Dispatchers.IO) { ctx.config.skillFetch!!.fetch(source, System.currentTimeMillis(), SkillOrigin.KIND_CHAT) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            return fail("unsupported_source", "'$source' is not a GitHub repository, a SKILL.md or zip link.")
        } catch (e: IOException) {
            return fail("download_failed", "Could not download '$source' (${e.message}). Check the link, or ask the user to check the network or proxy settings.")
        }
        val found = SkillDiscovery.discover(fetched.tree, fetched.focus).filter { it.blocked == null }
        if (found.isEmpty()) return fail("no_skills", "No skill was found at '$source'.")
        val chosen = if (picks.isNotEmpty()) found.filter { it.name in picks || it.originalName in picks } else found
        if (chosen.isEmpty()) return fail("not_found", "None of ${picks.joinToString()} is in '$source'. Skills there: ${found.take(100).joinToString { it.name }}.")
        if (chosen.size > MAX_AT_ONCE) return ok {
            put("imported", JsonArray(emptyList()))
            put("available", JsonArray(found.take(200).map { c -> buildJsonObject { put("name", c.name); put("description", c.meta.description.take(160)) } }))
            put("note", "There are ${found.size} skills here. Ask the user which ones they want, then call skill_import again with skills, " +
                "or tell them they can pick from the full list in Settings › Assistant › Skills › Import a skill.")
        }
        val builtin = catalog.items.filter { it.kind != com.shlok.ezer.core.engine.knowledge.PERSONAL_KIND }.map { it.name }.toSet()
        val scriptTool = ctx.tools.nameOf(Verb.RunBundledScript)
        val reserved = mutableSetOf<String>()
        val now = System.currentTimeMillis()
        val imported = chosen.map { c ->
            val place = SkillImporter.place(c, fetched.origin, store, builtin, reserved)
            reserved += place.name
            val ezer = SkillImporter.isEzerFormat(c, ctx.tools.names + DO_STEPS_TOOL, scriptTool, catalog.runnableScripts())
            val (skill, files) = SkillImporter.build(c, fetched.origin, place.name, SkillStatus.trial, now, ezer)
            store.putImported(skill, files)
            buildJsonObject {
                put("name", place.name); put("display", c.display); put("description", c.meta.description.take(300))
                if (c.warnings.isNotEmpty()) put("warnings", JsonArray(c.warnings.map(::JsonPrimitive)))
                val needs = SkillDeps.needs(c.markdown, c.files, emptySet()).map(SkillDeps::display)
                if (needs.isNotEmpty()) put("installsOnFirstRun", JsonArray(needs.map(::JsonPrimitive)))
            }
        }
        return ok {
            put("imported", JsonArray(imported))
            put("from", fetched.origin.label())
            put("note", "Added to the user's skills on trial (Settings › Assistant › Skills); the user can turn each one off or delete it there. Tell the user that.")
        }
    }
}
