package com.shlok.ezer.core.engine.agent.context

import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.capability.PromptSections
import com.shlok.ezer.core.engine.action.ApprovalPolicy
import com.shlok.ezer.core.engine.agent.batch.DO_STEPS_TOOL
import com.shlok.ezer.core.engine.prompt.PersonaPrompt
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.run.RunProvenance

/** Puts the system prompt together: who Ezer is, how it speaks, what it may do and how its tools are used. */
object SystemPrompt {
    fun identity(assistant: String = PersonaPrompt.DEFAULT_NICKNAME): String {
        val name = PersonaPrompt.nickname(assistant)
        val vars = mapOf("assistant" to name)
        // A user may have given it another name. Then the words around it still say Ezer.
        val renamed = if (name == PersonaPrompt.DEFAULT_NICKNAME) null else Prompts.fill(Prompts.read("persona/renamed.md"), vars)
        return joined(Prompts.fill(Prompts.system("identity"), vars), renamed, Prompts.system("principles"), read("general"))
    }

    fun withPersona(base: String, layer: String?): String = joined(base, layer)
    fun languageDirective(languageTag: String?): String = LanguageDirective.of(languageTag)
    fun withLanguage(base: String, languageTag: String?): String = joined(base, languageDirective(languageTag))

    fun inGroup(base: String, owner: Boolean, member: String): String =
        joined(base, if (owner) Prompts.system("group_owner") else Prompts.fill(Prompts.system("group_member"), mapOf("member" to member)))

    fun asksFirst(mode: ApprovalMode, run: RunProvenance): Boolean = run.ownerTask && ApprovalPolicy.modeOf(mode, run) == ApprovalMode.Ask

    /** What [mode] changes for the model. Nothing in [ApprovalMode.Balanced], and nothing for tasks that a mode does not concern. */
    fun modeSections(mode: ApprovalMode, run: RunProvenance): List<String> = listOfNotNull(when {
        ApprovalPolicy.modeOf(mode, run) == ApprovalMode.Preview -> "mode-preview"
        asksFirst(mode, run) -> "mode-ask"
        mode == ApprovalMode.Autonomous && run.ownerTask && ApprovalPolicy.byUser(run) -> "mode-autonomous"
        else -> null
    }).map(::read)

    fun assemble(identity: String, sections: List<String>): String = joined(identity, *sections.toTypedArray())

    internal fun read(name: String): String = Prompts.capability(name)
    private fun joined(vararg parts: String?) = parts.filterNotNull().joinToString("\n\n")
}

/** What the model has to know about its tools as a whole, each part only while it matters. */
internal object CoreSections : PromptSections {
    override fun sections(env: PromptEnv): List<String> = buildList {
        fun add(name: String, on: Boolean) { if (on) add(env.gate(SystemPrompt.read(name))) }
        // Its first line is a title. Without a group on offer nothing else is left of it.
        env.gate(SystemPrompt.read("groups")).let { if ('\n' in it) add(env.gate(it)) }
        add("channels", env.screens > 1)
        add("handover", env.openScreens > 0)
        add("inline-screen", env.inlineScreen && env.openScreens > 0)
        add("batch", DO_STEPS_TOOL in env.offered)
    }
}
