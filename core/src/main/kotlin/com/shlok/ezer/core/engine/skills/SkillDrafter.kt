package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.engine.action.PREVIEWED
import com.shlok.ezer.core.engine.knowledge.FrontMatter
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.PERSONAL_KIND
import com.shlok.ezer.core.engine.memory.SensitiveFilter
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.safety.verify.AnswerSource
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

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
        val actionCount = events.count { it is RunEvent.ToolResult && tools.verb(it.tool) in ACTION_VERBS && !it.resultJson.contains("\"ok\":false") }
        if (actionCount < MIN_ACTIONS) return "too_few_actions"
        interrupted(events)?.let { return it }
        if (followedPersonalSkill != null) return "followed_personal_skill"
        return null
    }

    /** Why a task is not one Ezer did by itself, so nothing can be learned from it. */
    fun interrupted(events: List<RunEvent>): String? {
        val takeovers = events.filterIsInstance<RunEvent.Takeover>().map { it.outcome }
        return when {
            "skipped" in takeovers -> "takeover_skipped"
            "user_finished" in takeovers -> "takeover_user_finished"
            events.any { it is RunEvent.Confirmation && it.decision in DECLINED } -> "confirmation_declined"
            else -> null
        }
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

/** Writes a skill from a task that went well, or repairs one that did not fit. What the user typed, named or paid stays out of both. */
class SkillDrafter(private val model: ChatModel) {
    suspend fun draft(input: DraftInput, existing: PersonalSkills, catalog: GuideCatalog): DraftResult {
        val private = Private(input, knownDigits(catalog))
        val answer = ask(PROMPT, private.clean(request(input)) + "\n" + existingSkills(existing)) ?: return DraftResult.Dropped("model_error")
        val redacted = private.redact(answer)
        if (SensitiveFilter.hit(redacted) != null) return DraftResult.Dropped("sensitive")
        val updates = (FrontMatter.parse(redacted).first["updates"] as? String)?.trim()?.ifEmpty { null }
        val text = PersonalSkills.withoutField(private.scrub(redacted), "updates")
        problem(text, input, catalog)?.let { return it }

        val draft = existing.drafts().entries.firstOrNull { it.value.name == updates }
        val changes = if (draft != null) draft.value.replacesDraftOf else updates?.takeIf { existing.get(it)?.standardImport == false }
        val ownName = FrontMatter.parse(text).first["name"] as String
        if (draft == null && changes == null && isTaken(ownName, existing, catalog)) return DraftResult.Dropped("name_taken")
        val name = draft?.value?.name ?: changes ?: ownName
        val skill = PersonalSkill(
            name = name,
            markdown = PersonalSkills.withField(PersonalSkills.withName(text, name), "learned_from", input.runId),
            status = SkillStatus.pending,
            learnedFrom = input.runId,
            replacesDraftOf = changes,
            createdAt = input.events.lastOrNull()?.atMs ?: 0L,
            outcomes = emptyList(),
            baseHash = changes?.let(existing::get)?.let { PersonalSkills.fingerprint(it.markdown) },
        )
        return DraftResult.Draft(skill, isUpdateOf = changes, replacesPending = draft?.key)
    }

    private fun isTaken(name: String, existing: PersonalSkills, catalog: GuideCatalog) =
        existing.get(name) != null || existing.pending().any { it.name == name } || catalog.items.any { it.name == name }

    suspend fun repair(input: DraftInput, skill: PersonalSkill, catalog: GuideCatalog): DraftResult {
        if (skill.standardImport) return DraftResult.Dropped("imported")
        val private = Private(input, knownDigits(catalog) + digits(skill.markdown))
        val run = "Goal: ${input.goal}\n${actions(input)}"
        val answer = ask(REPAIR_PROMPT, private.clean(run) + "\nThe skill:\n" + skill.markdown) ?: return DraftResult.Dropped("model_error")
        if (answer.trim('.', ' ', '\n') == SkillRepair.UNCHANGED) return DraftResult.Dropped("unchanged")
        val text = SkillRepair.keep(skill.markdown, private.clean(answer))
        problem(text, input, catalog)?.let { return it }
        val visited = input.events.filterIsInstance<RunEvent.Observed>().mapNotNull { it.place?.name }.toSet()
        if (SkillRepair.stranger(skill.markdown, text, visited) != null) return DraftResult.Dropped("stranger")
        if (written(text) == written(skill.markdown)) return DraftResult.Dropped("unchanged")
        return DraftResult.Draft(
            skill.copy(
                markdown = text,
                status = SkillStatus.pending,
                replacesDraftOf = skill.name,
                createdAt = input.events.lastOrNull()?.atMs ?: 0L,
                outcomes = emptyList(),
                baseHash = PersonalSkills.fingerprint(skill.markdown),
            ),
            isUpdateOf = skill.name,
        )
    }

    private fun written(text: String) = text.lines().map { it.trim() }.filter { it.isNotEmpty() }

    private fun problem(text: String, input: DraftInput, catalog: GuideCatalog) =
        validate(text, input.toolNames, input.tools.nameOf(Verb.RunBundledScript), catalog.runnableScripts())?.let(DraftResult::Dropped)

    private suspend fun ask(role: String, request: String): String? = try {
        val reply = model.complete(role, listOf(Message(Role.User, listOf(Part.Text(request)), Author.Ezer)), emptyList())
        stripFence(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Takes what belongs to this one user and task out of a text. Numbers that are part of an app's name stay. */
    private class Private(input: DraftInput, private val keep: Set<String>) {
        private val words = SkillRedactor.literals(input.goal, emptyList()) + SkillRedactor.textLiterals(typed(input))

        fun redact(text: String) = SkillRedactor.redact(text, words)
        fun scrub(text: String) = SkillRedactor.scrubNumbers(text, keep)
        fun clean(text: String) = scrub(redact(text))

        private fun typed(input: DraftInput): List<String> = input.events.filterIsInstance<RunEvent.ModelReply>()
            .filter { input.tools.verb(it.tool) == Verb.TypeText }
            .mapNotNull { (it.argsJson?.let(Json::jsonObjectOrNull)?.get("text") as? JsonPrimitive)?.contentOrNull }
            .filter { it != HIDDEN }
    }

    private fun digits(text: String) = DIGITS.findAll(SkillRedactor.norm(text)).map { it.value }.toSet()

    private fun knownDigits(catalog: GuideCatalog): Set<String> = catalog.items.filter { it.kind != PERSONAL_KIND }
        .flatMap { listOf(it.name, it.display) + it.aliases }.flatMapTo(HashSet(), ::digits)

    private fun existingSkills(existing: PersonalSkills): String {
        val lines = (existing.list().sortedBy { it.name } + existing.pending().sortedBy { it.name }).map { skill ->
            val fields = FrontMatter.parse(skill.markdown).first
            "\n- ${skill.name}(${fields["display"] as? String ?: skill.name}): ${(fields["description"] as? String).orEmpty()}"
        }
        return "Existing personal skills (including drafts awaiting user approval):" + lines.joinToString("").ifEmpty { " none" }
    }

    private fun request(input: DraftInput): String = buildString {
        appendLine("Run ID: ${input.runId}\nGoal: ${input.goal}\nFinal answer: ${input.answer}")
        if (input.sources.isNotEmpty()) appendLine("Answer sources:")
        for (s in input.sources) appendLine("- Step ${s.step} ${s.kind} ${s.place.orEmpty()}" + s.title?.let { " \"$it\"" }.orEmpty())
        append(actions(input))
    }

    private fun actions(input: DraftInput) =
        "Actions:\n${ActionDigest.render(ActionDigest.of(input.events, input.tools))}\nAvailable tools: ${input.toolNames.sorted().joinToString(", ")}"

    companion object {
        const val MAX_CHARS = 4000
        private const val FENCE = "```"

        val SECTIONS: List<String> = listOf(
            "Entry point",
            "Steps",
            "Common pitfalls",
            "What counts as done",
            "When to stop and hand over to the user",
        )

        /** What stands in the record for text that was typed into a password field. */
        private const val HIDDEN = "***"
        private val DIGITS = Regex("\\d{2,}")
        private val TOOL_MENTION = Regex("`([a-z][a-z0-9_]*)`")
        private val SCRIPT_PATH = Regex("[A-Za-z0-9_./-]*scripts/[A-Za-z0-9_./-]+\\.(?:py|mjs|js|sh)(?![A-Za-z0-9_])")

        val PROMPT: String by lazy { Prompts.role("skill_draft") }
        val REPAIR_PROMPT: String by lazy { Prompts.role("skill_repair") }

        /**
         * Strips a surrounding markdown code fence, including single-line fences
         * such as ```` ```foo``` ```` (fixes Sure bug 1).
         */
        /** The text inside a code fence, or all of it. A model that ran out of room leaves the fence open. */
        fun stripFence(text: String): String {
            val whole = text.trim()
            if (!whole.startsWith(FENCE)) return whole
            val inside = if ('\n' in whole) whole.substringAfter('\n') else whole.removePrefix(FENCE)
            return inside.removeSuffix(FENCE).trim()
        }

        fun validate(md: String, toolNames: Set<String>, scriptTool: String?, runnableScripts: Set<String> = emptySet(), userAsked: Boolean = false): String? {
            val (fields, body) = FrontMatter.parse(md)
            val headings = body.lines().filter { it.startsWith("## ") }.map { it.removePrefix("## ").trim() }
            val mentioned = TOOL_MENTION.findAll(md).map { it.groupValues[1] }.toSet()
            return when {
                (fields["name"] as? String)?.matches(PersonalSkills.NAME) != true -> "invalid_name"
                (fields["description"] as? String).isNullOrBlank() -> "missing_description"
                SECTIONS.any { section -> headings.none { it.startsWith(section) } } -> "missing_section"
                md.length > MAX_CHARS -> "too_long"
                !toolNames.containsAll(mentioned) -> "unknown_tool"
                scriptTool in mentioned && !scriptsRun(md, runnableScripts) -> "unrunnable_script"
                !userAsked && SensitiveFilter.hit(md) != null -> "sensitive"
                else -> null
            }
        }

        private fun scriptsRun(md: String, runnable: Set<String>): Boolean {
            val named = SCRIPT_PATH.findAll(md).map { it.value }.toList()
            return named.isNotEmpty() && named.all { path -> runnable.any { it == path || it.endsWith("/$path") } }
        }
    }
}
