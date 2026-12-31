package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.FrontMatter
import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.SkillDrafter
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.put

/** Writes down a skill the user asked for. It starts on trial. [tools] are the tools of this task, which the text may name. */
internal class SkillSaveTool(private val own: PersonalSkills, private val library: GuideCatalog, private val said: UserUtterances, private val tools: () -> Set<String>) :
    GeneralTool("skill_save", Verb.SkillSave, Risk.Read, Leaves.Phone, "Save skill") {
    override val sheet = sheet(
        "markdown" to textField("The whole skill document: front matter (name, display, description, aliases) and the five sections, at most 4000 characters."),
        "quote" to textField("The user's exact words from this task asking for this skill to be created or changed."),
        "version" to textField("Only when changing an existing personal skill: the version skill_read returned for it."),
        required = listOf("markdown", "quote"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val given = args.text("markdown")!!
        val quote = args.text("quote")!!
        val version = args.text("version")?.trim()
        if (!said.contains(quote)) return refused("quote_not_from_user")
        var text = SkillDrafter.stripFence(given.replace("\r\n", "\n"))
        val scriptTool = SCRIPTS.takeIf { it in tools() }
        SkillDrafter.validate(text, tools(), scriptTool, library.runnableScripts(), userAsked = true)?.let { return refused(it) }
        // Where a skill comes from is for the phone to say.
        for (field in listOf("learned_from", "updates")) text = PersonalSkills.withoutField(text, field)
        text = PersonalSkills.withField(text, "source", PersonalSkill.SOURCE_USER)
        val name = FrontMatter.parse(text).first["name"] as String
        if (library.items.any { it.name == name && it.kind != "personal" }) return refused("builtin_name", name)
        if (own.pending().any { it.name == name }) return refused("draft_pending", name)
        val before = own.get(name)
        if (before != null) {
            if (version == null) return refused("exists", name)
            if (version != PersonalSkills.version(before.markdown)) return refused("changed_since_read", name)
            if (before.imported) return failed("imported_skill", "'$name' is a skill the user imported from elsewhere and is kept as published; save what you learned as a new skill with another name.")
        }
        // What a task did with the old text says nothing about the new one.
        val skill = PersonalSkill(name, text, SkillStatus.trial, before?.learnedFrom, replacesDraftOf = null, before?.createdAt ?: System.currentTimeMillis(), outcomes = emptyList(), source = PersonalSkill.SOURCE_USER)
        try { own.put(skill) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { return failed("save_failed", Feedback["skill.save_failed"], recoverable = false) }
        return answer {
            put("name", name); put("action", if (before == null) "created" else "updated"); put("status", skill.status.name)
            put("version", PersonalSkills.version(text)); put("note", Feedback["skill.saved"])
        }
    }

    private fun refused(code: String, name: String = "") = failed(code, Feedback.format("skill.$code",
        *when (code) {
            "missing_section" -> arrayOf("sections" to SkillDrafter.SECTIONS.joinToString { "## $it" })
            "too_long" -> arrayOf("max" to SkillDrafter.MAX_CHARS)
            "builtin_name", "draft_pending", "exists", "changed_since_read" -> arrayOf("name" to name)
            else -> emptyArray()
        }))

    private companion object { const val SCRIPTS = "run_bundled_script" }
}
