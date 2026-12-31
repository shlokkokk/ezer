package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.PERSONAL_KIND
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.skills.ImportCandidate
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.SkillDeps
import com.shlok.ezer.core.engine.skills.SkillDiscovery
import com.shlok.ezer.core.engine.skills.SkillFetch
import com.shlok.ezer.core.engine.skills.SkillImporter
import com.shlok.ezer.core.engine.skills.SkillOrigin
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Skills someone else published, from a link the user wrote. They start on trial. */
internal class SkillImportTool(
    private val own: PersonalSkills, private val library: GuideCatalog, private val fetch: SkillFetch, private val said: UserUtterances, private val tools: () -> Set<String>,
) : GeneralTool("skill_import", Verb.SkillImport, Risk.Read, Leaves.Phone, "Import skills") {
    override val sheet = sheet(
        "source" to textField("The link or owner/repo exactly as the user wrote it in this task: a GitHub repository, folder or SKILL.md link, a raw file link, or a zip link."),
        "skills" to textsField("Optional: only these skill names (from a previous skill_import result that listed them).", max = AT_ONCE),
        required = listOf("source"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val source = args.text("source")!!.trim()
        val wanted = args.texts("skills", 0..AT_ONCE, NAME_LENGTH).orEmpty()
        if (!said.contains(source)) return failed("source_not_from_user", "Import only from a link the user wrote in this task; '$source' is not in the user's own words.")
        val loaded = try { runInterruptible(Dispatchers.IO) { fetch.fetch(source, System.currentTimeMillis(), SkillOrigin.KIND_CHAT) } }
        catch (e: CancellationException) { throw e }
        catch (_: IllegalArgumentException) { return failed("unsupported_source", "'$source' is not a GitHub repository, a SKILL.md or zip link.") }
        catch (e: Exception) { return failed("download_failed", "Could not download '$source' (${e.message ?: e.javaClass.simpleName}). Check the link, or ask the user to check the network or proxy settings.") }
        val all = SkillDiscovery.discover(loaded.tree, loaded.focus).filter { it.blocked == null }
        if (all.isEmpty()) return failed("no_skills", "No skill was found at '$source'.")
        val chosen = if (wanted.isEmpty()) all else all.filter { it.name in wanted || it.originalName in wanted }
        if (chosen.isEmpty()) return failed("not_found", "None of ${wanted.joinToString()} is in '$source'. Skills there: ${all.joinToString { it.name }}.")
        if (chosen.size > AT_ONCE) return answer {
            putJsonArray("imported") {}
            putJsonArray("available") { chosen.forEach { addJsonObject { put("name", it.name); put("description", it.meta.summary.takeWhole(IN_LIST)) } } }
            put("note", "There are ${chosen.size} skills here. Ask the user which ones they want, then call skill_import again with skills, or tell them they can pick from the full list in Settings › Assistant › Skills › Import a skill.")
        }
        return bringIn(chosen, loaded.origin)
    }

    private fun bringIn(chosen: List<ImportCandidate>, origin: SkillOrigin): ToolExecution {
        val builtIn = library.items.filter { it.kind != PERSONAL_KIND }.mapTo(HashSet()) { it.name }
        val taken = HashSet<String>()
        val done = ArrayList<Pair<String, ImportCandidate>>()
        val broken = ArrayList<String>()
        for (candidate in chosen) {
            // One that cannot be kept must not hide that the others are there.
            try {
                val place = SkillImporter.place(candidate, origin, own, builtIn, taken)
                val plain = SkillImporter.isEzerFormat(candidate, tools(), SCRIPTS.takeIf { it in tools() }, library.runnableScripts())
                val (skill, files) = SkillImporter.build(candidate, origin, place.name, SkillStatus.trial, System.currentTimeMillis(), plain)
                own.putImported(skill, files)
                taken += place.name
                done += place.name to candidate
            } catch (e: CancellationException) { throw e } catch (_: Exception) { broken += candidate.name }
        }
        if (done.isEmpty()) return failed("save_failed", "None of these skills could be saved on the phone: ${broken.joinToString()}. Tell the user nothing was imported.")
        return answer {
            putJsonArray("imported") {
                for ((name, from) in done) addJsonObject {
                    put("name", name); put("display", from.meta.display ?: from.codexDisplay ?: from.name); put("description", from.meta.summary.takeWhole(LISTED))
                    if (from.warnings.isNotEmpty()) put("warnings", JsonArray(from.warnings.map(::JsonPrimitive)))
                    val needs = SkillDeps.manifest(from.markdown, from.files).flatMap { it.needs }.map(SkillDeps::display).distinct()
                    if (needs.isNotEmpty()) put("installsOnFirstRun", JsonArray(needs.map(::JsonPrimitive)))
                }
            }
            if (broken.isNotEmpty()) put("notImported", JsonArray(broken.map(::JsonPrimitive)))
            put("from", origin.label())
            put("note", "Added to the user's skills on trial (Settings › Assistant › Skills); the user can turn each one off or delete it there. Tell the user that.")
        }
    }

    private companion object {
        const val SCRIPTS = "run_bundled_script"
        const val AT_ONCE = 30
        const val NAME_LENGTH = 200
        const val IN_LIST = 160
        const val LISTED = 300
    }
}
