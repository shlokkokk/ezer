package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.action.PREVIEWED
import com.shlok.ezer.core.engine.knowledge.FrontMatter
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.memory.SensitiveFilter
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.safety.verify.AnswerSource
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

val ACTION_VERBS: Set<Verb> = setOf(
    Verb.Tap,
    Verb.Scroll,
    Verb.Swipe,
    Verb.TypeText,
    Verb.ClearText,
    Verb.Back,
    Verb.PressKey,
    Verb.LaunchApp,
    Verb.ShareText,
    Verb.Navigate,
    Verb.Upload,
    Verb.Tabs,
    Verb.RunCommand,
    Verb.RunBundledScript,
    Verb.WriteFile,
    Verb.ShareFile,
)

object Eligibility {
    const val MIN_ACTIONS = 5
    private val DECLINED = setOf("declined", "declined_before", PREVIEWED)

    fun check(
        events: List<RunEvent>,
        followedPersonalSkill: String?,
        tools: ToolIndex,
        done: Boolean,
    ): String? {
        val ended = events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()
        if (ended == null || ended.outcome != "succeeded") return "not_succeeded"
        if (!done) return "not_done"
        if (events.any {
                it is RunEvent.ToolResult &&
                    tools.verb(it.tool) == Verb.SkillSave &&
                    it.resultJson.contains("\"ok\":true")
            }
        ) {
            return "skill_saved"
        }
        val actionCount = events.count { it is RunEvent.ToolResult && tools.verb(it.tool) in ACTION_VERBS }
        if (actionCount < MIN_ACTIONS) return "too_few_actions"
        interrupted(events)?.let { return it }
        if (followedPersonalSkill != null) return "followed_personal_skill"
        return null
    }

    fun interrupted(events: List<RunEvent>): String? {
        for (e in events) {
            if (e is RunEvent.Takeover && e.outcome == "skipped") return "takeover_skipped"
            if (e is RunEvent.Takeover && e.outcome == "user_finished") return "takeover_user_finished"
            if (e is RunEvent.Confirmation && e.decision in DECLINED) return "confirmation_declined"
        }
        return null
    }
}

data class ActionLine(
    val step: Int,
    val tool: String,
    val target: String? = null,
    val where: String? = null,
    val changed: Boolean? = null,
    val error: String? = null,
    val typed: Boolean = false,
)

object ActionDigest {
    private val json = Json { ignoreUnknownKeys = true }

    fun of(events: List<RunEvent>, tools: ToolIndex, maxLines: Int = 60): List<ActionLine> {
        val targetsByCall = LinkedHashMap<String, RunEvent.ActionTarget>()
        for (e in events) {
            if (e is RunEvent.ActionTarget && e.callId != null) {
                targetsByCall[e.callId] = e
            }
        }
        val out = mutableListOf<ActionLine>()
        var lastPlace: String? = null
        for (e in events) {
            if (e is RunEvent.Observed) {
                val p = e.place?.name?.takeIf { it.isNotBlank() }
                if (p != null) lastPlace = p
                continue
            }
            if (e !is RunEvent.ToolResult) continue
            val verb = tools.verb(e.tool) ?: continue
            if (verb !in ACTION_VERBS || out.size >= maxLines) continue
            val t = e.callId?.let(targetsByCall::get)
            val err = parseError(e.resultJson)
            out.add(
                ActionLine(
                    step = e.step,
                    tool = e.tool,
                    target = t?.target?.name?.takeIf { it.isNotBlank() },
                    where = t?.before?.packageName?.takeIf { it.isNotBlank() } ?: lastPlace,
                    changed = e.changed,
                    error = err,
                    typed = verb == Verb.TypeText,
                ),
            )
        }
        return out
    }

    fun render(lines: List<ActionLine>): String = lines.joinToString("\n") { l ->
        buildString {
            append("${l.step}. ${l.tool}")
            if (l.target != null) append(" \"${l.target}\"")
            if (l.typed) append(" type <input>")
            if (l.where != null) append(" in ${l.where}")
            when {
                l.error != null -> append(" error: ${l.error}")
                l.changed == true -> append(" applied")
                l.changed == false -> append(" screen unchanged")
            }
        }
    }

    private fun parseError(raw: String): String? = try {
        val obj = json.parseToJsonElement(raw) as? JsonObject ?: return null
        val ok = (obj["ok"] as? JsonPrimitive)?.booleanOrNull
        if (ok == false) {
            (obj["error"] as? JsonPrimitive)?.content ?: "failed"
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }
}

data class DraftInput(
    val runId: String,
    val goal: String,
    val answer: String,
    val sources: List<AnswerSource>,
    val events: List<RunEvent>,
    val toolNames: Set<String>,
    val tools: ToolIndex,
)

sealed interface DraftResult {
    data class Draft(
        val skill: PersonalSkill,
        val isUpdateOf: String?,
        val replacesPending: String? = null,
    ) : DraftResult

    data class Dropped(val reason: String) : DraftResult
}

class SkillDrafter(private val model: ChatModel) {
    suspend fun draft(
        input: DraftInput,
        existing: PersonalSkills,
        catalog: GuideCatalog,
    ): DraftResult {
        val literals = SkillRedactor.literals(input.goal, emptyList()) +
            SkillRedactor.textLiterals(listOf(input.answer) + input.sources.flatMap { listOfNotNull(it.place, it.title, it.source) })
        val keepDigits = SkillRedactor.digitRuns(existingSkills(existing, catalog))
        val digest = ActionDigest.render(ActionDigest.of(input.events, input.tools))
        val userPrompt = buildString {
            appendLine("Goal: ${SkillRedactor.redact(input.goal, literals)}")
            appendLine()
            appendLine("Final answer: ${SkillRedactor.redact(input.answer, literals)}")
            appendLine()
            appendLine("Available tools: ${input.toolNames.sorted().joinToString(", ")}")
            appendLine()
            appendLine("Existing personal skills:")
            appendLine(existingSkills(existing, catalog).ifEmpty { "(none)" })
            appendLine()
            appendLine("Action list:")
            appendLine(digest)
        }
        val raw = try {
            model.complete(PROMPT, listOf(Message(Role.User, listOf(Part.Text(userPrompt)), Author.Ezer)), emptyList())
                .parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return DraftResult.Dropped("model_error")
        }
        var md = stripFence(raw)
        md = SkillRedactor.redact(md, literals)
        md = SkillRedactor.scrubNumbers(md, keepDigits)
        if (SensitiveFilter.hit(md) != null) return DraftResult.Dropped("sensitive")
        val problem = validate(md, input.toolNames, scriptTool = null, runnableScripts = emptySet())
        if (problem != null) return DraftResult.Dropped(problem)

        val (fm, _) = FrontMatter.parse(md)
        val name = (fm["name"] as? String)?.trim().orEmpty()
        val updates = (fm["updates"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        md = PersonalSkills.withField(md, "learned_from", input.runId)

        val targetName = updates ?: name
        val existingSkill = existing.get(targetName)
        if (updates == null && existingSkill != null) {
            return DraftResult.Dropped("name_taken")
        }
        val replacesPending = existing.drafts().entries.firstOrNull { it.value.name == targetName }?.key
        val isUpdateOf = if (existingSkill != null) updates else null
        val skill = PersonalSkill(
            name = targetName,
            markdown = md,
            status = SkillStatus.pending,
            learnedFrom = input.runId,
            replacesDraftOf = if (existingSkill != null) updates else replacesPending,
            createdAt = 0L,
            outcomes = emptyList(),
            baseHash = existingSkill?.let { PersonalSkills.fingerprint(it.markdown) },
        )
        return DraftResult.Draft(skill = skill, isUpdateOf = isUpdateOf, replacesPending = replacesPending)
    }

    suspend fun repair(
        input: DraftInput,
        skill: PersonalSkill,
        catalog: GuideCatalog,
    ): DraftResult {
        if (skill.standardImport) return DraftResult.Dropped("imported")
        val keepDigits = SkillRedactor.digitRuns(skill.markdown)
        val digest = ActionDigest.render(ActionDigest.of(input.events, input.tools))
        val userPrompt = buildString {
            appendLine("Available tools: ${input.toolNames.sorted().joinToString(", ")}")
            appendLine()
            appendLine("Current skill:")
            appendLine(skill.markdown)
            appendLine()
            appendLine("Action list:")
            appendLine(digest)
        }
        val raw = try {
            model.complete(REPAIR_PROMPT, listOf(Message(Role.User, listOf(Part.Text(userPrompt)), Author.Ezer)), emptyList())
                .parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return DraftResult.Dropped("model_error")
        }
        val stripped = stripFence(raw).trim()
        if (stripped.equals(SkillRepair.UNCHANGED, ignoreCase = true)) {
            return DraftResult.Dropped("unchanged")
        }
        var repaired = SkillRepair.keep(skill.markdown, stripped)
        repaired = SkillRedactor.scrubNumbers(repaired, keepDigits)
        val problem = validate(repaired, input.toolNames, scriptTool = null, runnableScripts = emptySet())
        if (problem != null) return DraftResult.Dropped(problem)

        val visited = input.sources.mapNotNull { it.place }.toSet()
        if (SkillRepair.stranger(skill.markdown, repaired, visited) != null) {
            return DraftResult.Dropped("stranger")
        }
        if (repaired.trim() == skill.markdown.trim()) {
            return DraftResult.Dropped("unchanged")
        }
        return DraftResult.Draft(
            skill = skill.copy(
                markdown = repaired,
                status = SkillStatus.pending,
                learnedFrom = input.runId,
                replacesDraftOf = skill.name,
                baseHash = PersonalSkills.fingerprint(skill.markdown),
            ),
            isUpdateOf = skill.name,
            replacesPending = null,
        )
    }

    private fun existingSkills(existing: PersonalSkills, catalog: GuideCatalog): String {
        val active = existing.list().sortedBy { it.name }.map { "- ${it.name}" }
        val pending = existing.pending().sortedBy { it.name }.map { "- ${it.name} (pending)" }
        val bundled = catalog.items.filter { it.kind == "skill" }.sortedBy { it.name }.map { "- ${it.name}" }
        return (active + pending + bundled).distinct().joinToString("\n")
    }

    companion object {
        const val MAX_CHARS = 4000

        val SECTIONS: List<String> = listOf(
            "Entry point",
            "Steps",
            "Common pitfalls",
            "What counts as done",
            "When to stop and hand over to the user",
        )

        private val TOOL_MENTION = Regex("`([a-z][a-z0-9_]*)`")
        private val SCRIPT_PATH = Regex("[A-Za-z0-9_./-]*scripts/[A-Za-z0-9_./-]+\\.(?:py|mjs|js|sh)(?![A-Za-z0-9_])")

        val PROMPT: String by lazy { Prompts.role("skill_draft") }
        val REPAIR_PROMPT: String by lazy { Prompts.role("skill_repair") }

        /**
         * Strips a surrounding markdown code fence, including single-line fences
         * such as ```` ```foo``` ```` (fixes Sure bug 1).
         */
        fun stripFence(text: String): String {
            val t = text.trim()
            if (!t.startsWith("```")) return t
            val firstNewline = t.indexOf('\n')
            if (firstNewline < 0) {
                if (t.length >= 6 && t.endsWith("```")) {
                    return t.substring(3, t.length - 3).trim()
                }
                return t
            }
            val lastFence = t.lastIndexOf("\n```")
            if (lastFence <= firstNewline) return t
            val after = t.substring(lastFence + 4).trim()
            if (after.isNotEmpty()) return t
            return t.substring(firstNewline + 1, lastFence).trim()
        }

        /**
         * Validates a skill markdown document.
         * Note: intentionally preserves Sure bug 3 (backticked `scriptTool` in prose
         * triggers `unrunnable_script`) as specified in the JOB 5 brief.
         */
        fun validate(
            md: String,
            toolNames: Set<String>,
            scriptTool: String?,
            runnableScripts: Set<String> = emptySet(),
            userAsked: Boolean = false,
        ): String? {
            if (md.length > MAX_CHARS) return "too_long"
            val (fm, body) = FrontMatter.parse(md)
            val name = (fm["name"] as? String)?.trim().orEmpty()
            if (name.isEmpty() || !PersonalSkills.NAME.matches(name)) return "invalid_name"
            val desc = (fm["description"] as? String)?.trim().orEmpty()
            if (desc.isEmpty()) return "missing_description"

            val headings = body.lineSequence()
                .filter { it.startsWith("## ") }
                .map { it.removePrefix("## ").trim() }
                .toList()
            for (req in SECTIONS) {
                if (headings.none { it.startsWith(req) }) return "missing_section"
            }

            if (toolNames.isNotEmpty()) {
                for (m in TOOL_MENTION.findAll(body)) {
                    val tok = m.groupValues[1]
                    if (tok !in toolNames) return "unknown_tool"
                }
            }

            if (scriptTool != null && "`$scriptTool`" in body && runnableScripts.isEmpty()) {
                return "unrunnable_script"
            }
            for (m in SCRIPT_PATH.findAll(body)) {
                if (m.value !in runnableScripts) return "unrunnable_script"
            }

            if (!userAsked && SensitiveFilter.hit(md) != null) return "sensitive"
            return null
        }
    }
}
