package com.shlok.ezer.core.agent

import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.core.action.ApprovalPolicy
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.capability.PromptSections
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.prompt.PersonaPrompt
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.record.RunEvent
import java.util.Locale

object SystemPrompt {
    
    fun identity(assistant: String = PersonaPrompt.DEFAULT_NICKNAME): String {
        val name = PersonaPrompt.nickname(assistant)
        return listOfNotNull(
            Prompts.fill(Prompts.system("identity"), mapOf("assistant" to name)),
            if (name == PersonaPrompt.DEFAULT_NICKNAME) null else Prompts.fill(Prompts.read("persona/renamed.md"), mapOf("assistant" to name)),
            Prompts.system("principles"),
            read(GENERAL),
        ).joinToString("\n\n")
    }

    
    fun withPersona(base: String, layer: String?): String = if (layer == null) base else "$base\n\n$layer"

    
    fun languageDirective(languageTag: String?): String {
        val tag = languageTag?.trim()?.lowercase()
        return when {
            tag == null || tag.isEmpty() || tag == "system" ->
                "## Communication & Reasoning Language\nAlways mirror the language of the user's prompt for all internal thinking, progress notes, tool call reasons, and final replies."
            tag.startsWith("en") ->
                "## Communication & Reasoning Language\nYou must think, formulate all progress notes, tool call reasons, and final replies in English."

            tag.startsWith("ug-latn") ->
                "## Til belgilimisi\nBarliq oylinish, ilgirilesh xatirisi, qoral ishlitish sewebi we axirqi jawabni Uyghur Latin Yëziqi (ULY) bilen Uyghurche yëzing. Ereb yëziqini ishletmeng."
            tag.startsWith("ug") ->
                "## تىل بەلگىلىمىسى\nبارلىق ئويلىنىش، ئىلگىرىلەش خاتىرىسى، قورال ئىشلىتىش سەۋەبى ۋە ئاخىرقى جاۋابنى ئۇيغۇرچە (ئەرەب يېزىقىدا) يېزىڭ."
            tag.startsWith("ja") ->
                "## Communication & Reasoning Language\nYou must think, formulate all progress notes, tool call reasons, and final replies in Japanese."
            tag.startsWith("es") ->
                "## Directiva de idioma\nDebes pensar, formular todas las notas de progreso, motivos de llamadas a herramientas y respuestas finales en español."
            tag.startsWith("ko") ->
                "## 언어 설정\n모든 생각, 진행 상황 메모, 도구 호출 이유 및 최종 답변은 한국어로 작성해야 합니다."
            tag.startsWith("ar") ->
                "## توجيه اللغة\nيجب عليك التفكير وكتابة جميع ملاحظات التقدم وأسباب استخدام الأدوات والردود النهائية باللغة العربية."
            tag.startsWith("fa") ->
                "## راهنمای زبان\nباید تمام افکار، یادداشت‌های پیشرفت، دلایل فراخوانی ابزارها و پاسخ‌های نهایی را به فارسی بنویسید."
            tag.startsWith("pt") ->
                "## Diretriz de idioma\nVocê deve pensar, formular todas as notas de progresso, motivos de chamada de ferramentas e respostas finais em português."
            tag.startsWith("id") || tag.startsWith("in") ->
                "## Arahan Bahasa\nAnda harus berpikir, menulis semua catatan kemajuan, alasan pemanggilan alat, dan balasan akhir dalam bahasa Indonesia."
            tag.startsWith("ru") ->
                "## Языковая директива\nВы должны думать, формулировать все заметки о ходе выполнения, причины вызова инструментов и окончательные ответы на русском языке."
            tag.startsWith("tr") ->
                "## Dil Yönergesi\nTüm düşünceleri, ilerleme notlarını, araç çağrı nedenlerini ve nihai yanıtları Türkçe olarak oluşturmalısınız."
            else -> {
                val name = Locale.forLanguageTag(tag).let { if (it.language.isEmpty()) "" else it.getDisplayLanguage(Locale.ENGLISH) }.takeIf { it.isNotEmpty() && !it.equals(Locale.forLanguageTag(tag).language, ignoreCase = true) }
                if (name == null) "## Communication & Reasoning Language\nAlways mirror the language of the user's prompt for all internal thinking, progress notes, tool call reasons, and final replies."
                else "## Communication & Reasoning Language\nYou must think, formulate all progress notes, tool call reasons, and final replies in $name."
            }
        }
    }

    
    fun withLanguage(base: String, languageTag: String?): String {
        val directive = languageDirective(languageTag)
        return if (directive.isBlank()) base else "$base\n\n$directive"
    }

    
    fun inGroup(base: String, owner: Boolean, member: String): String = "$base\n\n" +
        if (owner) Prompts.system("group_owner") else Prompts.fill(Prompts.system("group_member"), mapOf("member" to member))

    fun asksFirst(mode: ApprovalMode, run: RunProvenance): Boolean = run.ownerTask && ApprovalPolicy.modeOf(mode, run) == ApprovalMode.Ask

    /** What [mode] changes for the model. Nothing in [ApprovalMode.Balanced], and nothing for tasks a mode does not concern. */
    fun modeSections(mode: ApprovalMode, run: RunProvenance): List<String> = when {
        ApprovalPolicy.modeOf(mode, run) == ApprovalMode.Preview -> listOf(read("mode-preview"))
        asksFirst(mode, run) -> listOf(read("mode-ask"))
        run.ownerTask && mode == ApprovalMode.Autonomous && ApprovalPolicy.byUser(run) -> listOf(read("mode-autonomous"))
        else -> emptyList()
    }

    fun assemble(identity: String, sections: List<String>): String = (listOf(identity) + sections).joinToString("\n\n")

    private const val GENERAL = "general"

    
    internal fun read(name: String): String = Prompts.capability(name)
}

internal object CoreSections : PromptSections {
    override fun sections(env: PromptEnv): List<String> = listOfNotNull(
        env.gate(SystemPrompt.read("groups")).takeIf { it.lines().size > 1 },
        SystemPrompt.read("channels").takeIf { env.screens >= 2 },
        SystemPrompt.read("handover").takeIf { env.openScreens >= 1 },
        SystemPrompt.read("inline-screen").takeIf { env.inlineScreen && env.openScreens >= 1 },
        SystemPrompt.read("batch").takeIf { DO_STEPS_TOOL in env.offered },
    ).map(env::gate)
}

/** The whole system prompt for the tools on offer now. */
internal fun AgentLoop.systemPrompt(offered: List<ToolSpec>, all: Boolean = false): String =
    SystemPrompt.assemble(basePrompt, tools.promptSections(offered, all) + SystemPrompt.modeSections(approvals.mode(), provenance))

internal val AgentLoop.asksForLists: Boolean get() = confirmations != null && SystemPrompt.asksFirst(approvals.mode(), provenance)

/** The whole task is a preview: nothing of it stays or leaves the phone, so nothing is learned from it either. */
val AgentLoop.previewOnly: Boolean get() = approvals.previews && ApprovalPolicy.modeOf(ApprovalMode.Preview, provenance) == ApprovalMode.Preview

internal fun AgentLoop.noteStart() {
    personaLabel?.let { emit(RunEvent.State(now(), "persona", it)) }
    if (previewOnly) emit(RunEvent.State(now(), RunEvent.State.PREVIEW, ""))
}
