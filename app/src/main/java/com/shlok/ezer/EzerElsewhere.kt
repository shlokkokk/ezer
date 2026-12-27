package com.shlok.ezer

import android.content.Context
import com.shlok.ezer.chat.ChatTarget
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.FileLibrary
import com.shlok.ezer.chat.LibraryFile
import com.shlok.ezer.chat.ui.Elsewhere
import com.shlok.ezer.chat.ui.ElsewhereKind
import com.shlok.ezer.contracts.MiniAppsAccess
import com.shlok.ezer.core.engine.memory.MemoryStatus
import com.shlok.ezer.core.engine.skills.SkillMeta
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.memory.MemoryRuntime
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.ui.SettingsFinder
import com.shlok.ezer.task.TriggerRuntime
import com.shlok.ezer.ui.AppRoute
import com.shlok.ezer.ui.settingsOfOtherFeatures

/** What the search of the chats finds outside of them. Read again for every search, so what was deleted is not found. */
internal fun elsewhereOf(context: Context, open: (AppRoute) -> Unit, openChat: (String, ChatTarget) -> Unit): List<Elsewhere> {
    /** One part that cannot be read must not hide the others. */
    fun part(name: String, read: () -> List<Elsewhere>) = runCatching(read)
        .onFailure { EzerLog.w("Search", "$name cannot be searched: ${it.javaClass.simpleName}") }.getOrDefault(emptyList())

    val memory = MemoryRuntime.of(context)
    return part("files") {
        FileLibrary(ConversationStore.shared(context)).list().mapIndexed { i, file ->
            when (file) {
                is LibraryFile.Input -> file.sources.last().source.let { from ->
                    Elsewhere(ElsewhereKind.File, "$i", file.name) { openChat(from.conversationId, ChatTarget.Message(from.turnIndex, from.steerIndex)) }
                }
                is LibraryFile.Output -> file.sources.last().let { last ->
                    Elsewhere(ElsewhereKind.File, "$i", last.file.name) { openChat(last.source.conversationId, ChatTarget.Files(last.source.turnIndex)) }
                }
            }
        }
    } + part("schedules") {
        TriggerRuntime.snapshot(context).triggers.map { t ->
            Elsewhere(ElsewhereKind.Schedule, t.id, t.reminderText ?: t.goal, t.conditionGoal.orEmpty()) { open(AppRoute.Plans) }
        }
    } + part("skills") {
        memory.skills().list().map { s ->
            Elsewhere(ElsewhereKind.Skill, s.name, s.name.replace('-', ' '), SkillMeta.of(s.markdown).summary) { open(AppRoute.Skills) }
        }
    } + part("mini apps") {
        val apps = MiniAppsAccess.of(context)
        apps.namesById().map { (id, name) ->
            Elsewhere(ElsewhereKind.MiniApp, id, name, apps.manifestOf(id)?.description.orEmpty()) { apps.open(context, id) }
        }
    } + part("memories") {
        memory.store().items.value.filter { it.status == MemoryStatus.active }.map { m ->
            Elsewhere(ElsewhereKind.Memory, m.id, m.content, m.keywords.joinToString(", ")) { open(AppRoute.Memory) }
        }
    } + part("settings") {
        SettingsFinder.all(settingsOfOtherFeatures, personas = FeatureFlags.get(context).persona()).map { s ->
            Elsewhere(ElsewhereKind.Setting, s.id, s.title, (listOf(s.path) + s.aliases).filter(String::isNotEmpty).joinToString(" · ")) {
                SettingsFinder.ask(s.id)
                open(AppRoute.Settings())
            }
        }
    }
}
