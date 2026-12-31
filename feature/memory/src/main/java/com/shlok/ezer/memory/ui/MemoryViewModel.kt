package com.shlok.ezer.memory.ui

import com.shlok.ezer.core.engine.assembly.knownToolNames
import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.engine.knowledge.FrontMatter
import com.shlok.ezer.core.engine.memory.MemoryIndex
import com.shlok.ezer.core.engine.memory.MemoryItem
import com.shlok.ezer.core.engine.memory.MemoryKind
import com.shlok.ezer.core.engine.memory.MemoryRejected
import com.shlok.ezer.core.engine.memory.MemorySource
import com.shlok.ezer.core.engine.memory.MemoryStatus
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.SkillDrafter
import com.shlok.ezer.core.engine.skills.SkillMeta
import com.shlok.ezer.core.engine.skills.SkillRepair
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.memory.SkillImportFlow
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.memory
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

data class Row(
    val id: String, val kind: MemoryKind, val content: String, val keywords: List<String>, val source: String,
    val pinned: Boolean, val pending: Boolean, val replaces: String?,
)

data class MemoryUi(
    val query: String = "",
    val rows: List<Row> = emptyList(),
    val brokenNotice: String? = null,
    val message: String? = null,
    val skills: SkillsUi = SkillsUi(),
)

class MemoryViewModel(
    private val store: MemoryStore,
    private val skills: PersonalSkills?,
    scope: CoroutineScope,
    brokenNotice: StateFlow<String?> = MutableStateFlow(null),
    private val clock: () -> Long = System::currentTimeMillis,
    
    private val onForgotten: (String) -> Unit = {},
    
    private val toolNames: Set<String> = knownToolNames(),
    
    private val scriptTool: String? = knownTools().nameOf(Verb.RunBundledScript),
    
    private val runnableScripts: Set<String> = emptySet(),
    
    private val builtinSkillNames: Set<String> = emptySet(),
    
    private val onSkillRetired: (PersonalSkill) -> Unit = {},
) {
    private val local = MutableStateFlow(MemoryUi())
    private val skillsVersion = MutableStateFlow(0)

    val ui: StateFlow<MemoryUi> = combine(local, store.items, brokenNotice, skillsVersion) { l, items, broken, _ ->
        val all = filtered(items, l.query)
        l.copy(
            rows = all.filter { it.status == MemoryStatus.active }.map(::row),
            brokenNotice = broken,
            skills = skillsUi(),
        )
    }.stateIn(scope, SharingStarted.Eagerly, MemoryUi())

    fun search(q: String) = local.update { it.copy(query = q) }
    fun dismissMessage() = local.update { it.copy(message = null) }

    
    fun save(id: String?, kind: MemoryKind, content: String, keywords: List<String>): String? {
        val source = MemorySource("manual", atMs = clock())
        val result = if (id == null) store.add(kind, content, keywords, source, userAsked = true) else store.update(id, content, keywords, source, userAsked = true)
        return when ((result.exceptionOrNull() as? MemoryRejected)?.code) {
            null -> null
            "too_long" -> S.memory.tooLong
            "memory_full" -> S.memory.full
            "unavailable" -> S.memory.unavailable
            else -> S.memory.notChanged
        }
    }

    fun setPinned(id: String, pinned: Boolean) = store.setPinned(id, pinned)
    fun delete(id: String) {
        if (store.forget(id).isSuccess) onForgotten(id)
    }

    private fun filtered(items: List<MemoryItem>, query: String): List<MemoryItem> =
        if (query.isBlank()) items.sortedByDescending { it.updatedAt }
        else MemoryIndex(items).lookup(query, items.size.coerceAtLeast(1), includePending = true).map { it.first }

    private fun row(m: MemoryItem) = Row(m.id, m.kind, m.content, m.keywords, sourceLine(m.source), m.pinned, m.status == MemoryStatus.pending, m.replaces)

    private fun skillsUi(): SkillsUi = skills?.let { SkillsUi.of(it) } ?: SkillsUi()
    private fun skillsChanged() = skillsVersion.update { it + 1 }

    
    val importFlow: SkillImportFlow? by lazy {
        skills?.let { SkillImportFlow(it, builtinSkillNames, toolNames, scriptTool, runnableScripts, clock = clock) }
    }

    
    fun importedSkills(count: Int) {
        skillsChanged()
        if (count > 0) local.update { it.copy(message = S.memory.skillImportAdded(count = count)) }
    }

    fun skill(name: String): PersonalSkill? = skills?.get(name)

    fun say(message: String) = local.update { it.copy(message = message) }

    fun suspendSkill(name: String) = changeSkill(name) { it.copy(status = SkillStatus.suspended) }

    
    fun restoreSkill(name: String) = changeSkill(name) {
        it.copy(status = it.restoredStatus(), outcomes = emptyList())
    }

    fun deleteSkill(name: String) {
        val before = skills?.get(name)
        skills?.remove(name)
        skills?.let { all -> all.drafts().filterValues { it.replacesDraftOf == name }.keys.forEach(all::reject) }
        before?.let(onSkillRetired)
        skillsChanged()
    }

    /** The old text stays in the history, so "Restore previous version" brings it back. */
    fun acceptChange(id: String) {
        val p = skills ?: return
        val done = runCatching { p.approve(id) }.getOrNull() != null
        // The skill was edited or deleted since. A change made for the old text must not overwrite the new one.
        if (!done) p.reject(id)
        say(if (done) S.memory.skillChangeUsed else S.memory.skillChangeGone)
        skillsChanged()
    }

    fun declineChange(id: String) {
        skills?.reject(id)
        skillsChanged()
    }

    
    fun editSkill(name: String, text: String): String? {
        val p = skills ?: return S.memory.skillBadFormat
        if (p.get(name)?.standardImport == true) {
            p.update(name) { it.copy(markdown = text, origin = it.origin?.copy(edited = true)) } ?: return S.memory.skillChanged
            skillsChanged()
            return null
        }
        SkillDrafter.validate(text, toolNames, scriptTool, runnableScripts, userAsked = true)?.let { return SKILL_PROBLEMS[it] ?: S.memory.skillBadFormat }
        p.update(name) { it.copy(markdown = PersonalSkills.withName(text, name)) } ?: return S.memory.skillChanged
        skillsChanged()
        return null
    }

    fun restorePreviousSkill(name: String) {
        val p = skills ?: return
        val revision = p.revisions(name).firstOrNull() ?: return
        if (!p.restore(revision.id)) local.update { it.copy(message = S.memory.skillRestoreFailed) }
        skillsChanged()
    }

    private fun changeSkill(name: String, change: (PersonalSkill) -> PersonalSkill) {
        val p = skills ?: return
        p.get(name)?.let { p.put(change(it)) }
        skillsChanged()
    }

    companion object {
        private val SKILL_PROBLEMS get() = mapOf(
            "invalid_name" to S.memory.skillInvalidName,
            "missing_description" to S.memory.skillMissingDescription,
            "missing_section" to S.memory.skillMissingSection,
            "too_long" to S.memory.skillTooLong,
            "unknown_tool" to S.memory.skillUnknownTool,
            "builtin_name" to S.memory.skillBuiltinName,
            "draft_pending" to S.memory.skillDraftPending,
        )

        fun sourceLine(s: MemorySource): String =
            if (s.type == "manual") S.memory.manual
            else SimpleDateFormat(S.memory.datePatternMd, uiLocale()).format(Date(s.atMs)).let { day ->
                if (s.type == com.shlok.ezer.core.engine.memory.MemoryContext.INFERRED) S.memory.inferred(day = day, words = s.quote.orEmpty())
                else if (s.channel != null && s.channel != "Ui") S.memory.saidVia(day = day, channel = s.channel.orEmpty(), words = s.quote.orEmpty())
                else S.memory.said(day = day, words = s.quote.orEmpty())
            }
    }
}

/** A change of a skill that waits for the user, line by line. */
data class SkillChange(val id: String, val display: String, val lines: List<String>)

data class SkillsUi(val installed: List<SkillRow> = emptyList(), val changes: List<SkillChange> = emptyList()) {
    companion object {
        fun of(skills: PersonalSkills): SkillsUi =
            SkillsUi(skills.list().sortedBy { it.status == SkillStatus.suspended }.map { row(it.name, it, skills) }, changes(skills))

        // A skill that is being shown to Ezer waits as a draft as well, but on its own page.
        private fun changes(skills: PersonalSkills): List<SkillChange> =
            skills.drafts().filter { (id, d) -> d.replacesDraftOf != null && id.startsWith(SkillRepair.ID_PREFIX) }.map { (id, d) ->
                val old = skills.get(d.replacesDraftOf!!)
                val display = FrontMatter.parse((old ?: d).markdown).first["display"] as? String ?: d.name
                SkillChange(id, display, changedLines(FrontMatter.parse(old?.markdown.orEmpty()).second, FrontMatter.parse(d.markdown).second))
            }

        private fun row(id: String, s: PersonalSkill, skills: PersonalSkills? = null): SkillRow {
            val origin = s.origin
            if (s.standardImport && origin != null) {
                val meta = SkillMeta.of(s.markdown)
                return SkillRow(
                    id, s.name, origin.display ?: meta.display ?: meta.name?.takeIf { it != s.name } ?: s.name, meta.description,
                    s.markdown, suspended = s.status == SkillStatus.suspended, trial = s.status == SkillStatus.trial,
                    canRestore = skills?.revisions(s.name)?.isNotEmpty() == true,
                    recent = s.outcomes.takeLast(3).map(::outcomeLabel), imported = true,
                    standard = true, origin = origin.label().takeIf { origin.url != null }, fixes = origin.adapters, edited = origin.edited,
                    files = skills?.files(s.name).orEmpty(), canUpdate = origin.url?.startsWith("http") == true,
                )
            }
            val meta = FrontMatter.parse(s.markdown).first
            return SkillRow(
                id, s.name, (meta["display"] as? String)?.takeIf { it.isNotBlank() } ?: s.name, meta["description"] as? String ?: "",
                s.markdown, suspended = s.status == SkillStatus.suspended, trial = s.status == SkillStatus.trial,
                canRestore = skills?.revisions(s.name)?.isNotEmpty() == true,
                recent = s.outcomes.takeLast(3).map(::outcomeLabel),
                userCreated = s.createdByUser,
                imported = s.imported,
                origin = origin?.label()?.takeIf { origin.url != null },
                canUpdate = origin?.url?.startsWith("http") == true,
            )
        }

        
        fun changedLines(old: String, new: String): List<String> {
            val before = old.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            val after = new.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            return after.filter { it !in before }.map { "+ $it" } + before.filter { it !in after }.map { "- $it" }
        }

        private fun outcomeLabel(o: String) = when (o) {
            "verified" -> S.design.verifyPassed
            "unverified" -> S.design.verifyUnverified
            "verifier_rejected" -> S.memory.verifyReturned
            else -> S.design.capsuleFailed
        }
    }
}

data class SkillRow(
    val id: String, val name: String, val display: String, val description: String, val markdown: String,
    val suspended: Boolean = false, val trial: Boolean = false, val canRestore: Boolean = false,
    val recent: List<String> = emptyList(), val changedLines: List<String> = emptyList(),
    
    val userCreated: Boolean = false,
    
    val imported: Boolean = false,
    
    val standard: Boolean = false,
    
    val origin: String? = null,
    
    val fixes: List<String> = emptyList(),
    
    val edited: Boolean = false,
    
    val files: List<String> = emptyList(),
    
    val canUpdate: Boolean = false,
)
