package com.shlok.ezer.capsule

import com.shlok.ezer.design.R as DesignR
import androidx.annotation.StringRes
import com.shlok.ezer.feature.capsule.R
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.i18n.trPlural
import com.shlok.ezer.settings.RecommendedTask
import com.shlok.ezer.settings.TaskTemplate

enum class LaunchEntry { AskScreen, Talk, Type, Favorites, NewChat, VoiceCall, Teach, OpenEzer, Saved, MiniApp;
    
    val hasId: Boolean get() = this == Saved || this == MiniApp
}

enum class SavedAction { Send, Fill }

data class SavedFill(val task: RecommendedTask, val values: List<String> = List(shownFields(task).size) { "" }) {
    val fields: List<String> get() = shownFields(task)
    val tooMany: Boolean get() = TaskTemplate.fields(task.prompt).size > TaskTemplate.MAX_FIELDS
    val text: String? get() = TaskTemplate.render(task.prompt, fields.zip(values).toMap())

    fun with(index: Int, value: String): SavedFill = copy(values = values.toMutableList().also { it[index] = value })
}

private fun shownFields(task: RecommendedTask) = TaskTemplate.fields(task.prompt).take(TaskTemplate.MAX_FIELDS)

data class LaunchSlot(val entry: LaunchEntry, val taskId: String? = null)

enum class CapsuleLongPress { Talk, Ignore, Tap }

sealed interface ArcItem {
    
    data class Status(val kind: CapsuleKind, val title: String?, val count: Int = 0) : ArcItem

    
    data class Result(val kind: CapsuleKind, val title: String?, val conversationId: String) : ArcItem {
        val status: Status get() = Status(kind, title)
    }

    
    data class Slot(val slot: LaunchSlot, val label: String) : ArcItem

    
    fun isAskScreen(): Boolean = this is Slot && slot.entry == LaunchEntry.AskScreen

    
    data object Settings : ArcItem

    
    data object Hide : ArcItem
}

object CapsuleLauncher {
    
    val DEFAULT: List<LaunchSlot> = listOf(LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Type, LaunchEntry.Favorites).map { LaunchSlot(it) }

    const val MIN_SLOTS = 1
    const val MAX_SLOTS = 4

    
    fun parse(raw: String?): List<LaunchSlot> {
        if (raw.isNullOrBlank()) return DEFAULT
        val slots = raw.split(',').map { slot(it) ?: return DEFAULT }
        return if (slots.size in MIN_SLOTS..MAX_SLOTS && slots.distinct().size == slots.size) slots else DEFAULT
    }

    
    fun format(slots: List<LaunchSlot>): String =
        slots.joinToString(",") { if (it.entry.hasId) "${it.entry.name}:${it.taskId}" else it.entry.name }

    private fun slot(token: String): LaunchSlot? {
        val name = token.substringBefore(':')
        val id = token.substringAfter(':', missingDelimiterValue = "")
        val entry = LaunchEntry.entries.firstOrNull { it.name == name } ?: return null
        return when {
            entry.hasId -> if (id.isBlank()) null else LaunchSlot(entry, id)
            ':' in token -> null
            else -> LaunchSlot(entry)
        }
    }

    
    fun tapLabel(kind: CapsuleKind, noteOpensEzer: Boolean): String = when {
        noteOpensEzer -> tr(R.string.capsule_voice_open)
        opensArc(kind) -> tr(R.string.capsule_arc_open_shortcuts)
        else -> tr(R.string.capsule_expand)
    }

    
    fun opensArc(kind: CapsuleKind): Boolean = !kind.needsYou && kind != CapsuleKind.HandedOver

    
    fun items(view: CapsuleView.Shown, statusTitle: String?, slots: List<LaunchSlot>, saved: List<RecommendedTask>, canTalk: Boolean,
              miniApps: Map<String, String>? = null, unseen: List<CardRun> = emptyList()): List<ArcItem> {
        val status = if (view.kind == CapsuleKind.Idle) null
        else ArcItem.Status(view.kind, statusTitle, if (view.kind == CapsuleKind.Notice) view.count else 0)
        val results = unseen.filter { it.run.key != view.runKey }
            .map { ArcItem.Result(it.kind, oneLineTitle(it.run.goal), it.run.conversationId) }
        val four = resolve(slots, saved, canTalk, miniApps).mapNotNull { slot ->
            when (slot.entry) {
                LaunchEntry.Saved -> saved.firstOrNull { it.id == slot.taskId }?.let { ArcItem.Slot(slot, it.title) }
                LaunchEntry.MiniApp -> ArcItem.Slot(slot, miniApps?.get(slot.taskId)?.takeIf { it.isNotBlank() } ?: label(slot.entry))
                else -> ArcItem.Slot(slot, label(slot.entry))
            }
        }.filter { canTalk || it.slot.entry != LaunchEntry.Talk }
        return listOfNotNull(status) + results + four + ArcItem.Settings + ArcItem.Hide
    }

    
    fun oneLineTitle(goal: String): String? = goal.replace(Regex("\\s+"), " ").trim().takeIf { it.isNotEmpty() }

    
    fun resolve(slots: List<LaunchSlot>, saved: List<RecommendedTask>, canTalk: Boolean, miniApps: Map<String, String>? = null): List<LaunchSlot> {
        fun gone(slot: LaunchSlot) = when (slot.entry) {
            LaunchEntry.Saved -> saved.none { it.id == slot.taskId }
            LaunchEntry.MiniApp -> miniApps != null && slot.taskId !in miniApps
            else -> false
        }
        val taken = slots.filterNot(::gone).toMutableSet()
        return slots.map { slot ->
            if (!gone(slot)) slot
            else (DEFAULT + EXTRA).firstOrNull { it !in taken && (canTalk || it.entry != LaunchEntry.Talk) }?.also { taken += it } ?: slot
        }
    }

    
    fun unpin(slots: List<LaunchSlot>, appId: String, canTalk: Boolean): List<LaunchSlot> {
        val mine = LaunchSlot(LaunchEntry.MiniApp, appId)
        if (mine !in slots) return slots
        val taken = slots.filter { it != mine }.toMutableSet()
        return slots.map { slot ->
            if (slot != mine) slot
            else (DEFAULT + EXTRA).firstOrNull { it !in taken && (canTalk || it.entry != LaunchEntry.Talk) }?.also { taken += it } ?: slot
        }
    }

    
    fun statusLabel(item: ArcItem.Status): String {
        val title = item.title?.takeIf { it.isNotBlank() }
        fun progress() = if (title == null) tr(R.string.capsule_arc_progress_untitled) else tr(R.string.capsule_arc_progress, title)
        fun result(@StringRes state: Int) = if (title == null) tr(R.string.capsule_arc_result_untitled, tr(state))
            else tr(R.string.capsule_arc_result, title, tr(state))
        return when (item.kind) {
            CapsuleKind.Running, CapsuleKind.Held -> progress()
            CapsuleKind.Done -> result(R.string.capsule_done)
            CapsuleKind.Failed -> result(DesignR.string.capsule_failed)
            CapsuleKind.Cancelled -> result(R.string.capsule_stopped)
            CapsuleKind.KeptPage -> tr(R.string.capsule_arc_kept_page)
            CapsuleKind.Notice -> trPlural(R.plurals.capsule_arc_notices, item.count)
            CapsuleKind.HandedOver, CapsuleKind.NeedTakeover, CapsuleKind.NeedConfirm, CapsuleKind.NeedAnswer,
            CapsuleKind.NeedStep, CapsuleKind.Idle -> progress()
        }
    }

    
    fun closesOnChange(open: Boolean, kind: CapsuleKind): Boolean = open && !opensArc(kind)

    
    fun target(runs: List<CardRun>, idle: CardView.Chat): CardView.Chat = busyTarget(runs) ?: idle

    
    fun busyTarget(runs: List<CardRun>): CardView.Chat? =
        if (runs.any { it.kind.active }) CardView.Chat(null, fresh = true) else null

    
    fun keepsLaunch(kind: CapsuleKind?): Boolean = kind != null && opensArc(kind)

    
    fun savedAction(task: RecommendedTask): SavedAction =
        if (task.fillIn && TaskTemplate.fields(task.prompt).isNotEmpty()) SavedAction.Fill else SavedAction.Send

    
    private val EXTRA = listOf(LaunchEntry.NewChat, LaunchEntry.VoiceCall, LaunchEntry.Teach, LaunchEntry.OpenEzer).map { LaunchSlot(it) }

    
    fun candidates(slots: List<LaunchSlot>, saved: List<RecommendedTask>): List<LaunchSlot> =
        (EXTRA + saved.map { LaunchSlot(LaunchEntry.Saved, it.id) } + DEFAULT).filter { it !in slots }.distinct()

    
    fun candidatesForAdd(slots: List<LaunchSlot>, saved: List<RecommendedTask>): List<LaunchSlot> =
        (DEFAULT + EXTRA + saved.map { LaunchSlot(LaunchEntry.Saved, it.id) }).filter { it !in slots }.distinct()

    
    fun addSlot(slots: List<LaunchSlot>, slot: LaunchSlot): List<LaunchSlot> =
        if (slots.size >= MAX_SLOTS || slot in slots) slots else slots + slot

    
    fun removeSlot(slots: List<LaunchSlot>, index: Int): List<LaunchSlot> =
        if (slots.size <= MIN_SLOTS || index !in slots.indices) slots else slots.filterIndexed { i, _ -> i != index }

    
    fun replace(slots: List<LaunchSlot>, index: Int, slot: LaunchSlot): List<LaunchSlot> {
        if (index !in slots.indices || slots.withIndex().any { (i, s) -> i != index && s == slot }) return slots
        return slots.toMutableList().also { it[index] = slot }
    }

    
    fun key(slot: LaunchSlot): String = format(listOf(slot))

    
    fun reorder(slots: List<LaunchSlot>, keys: List<String>): List<LaunchSlot> {
        val byKey = slots.associateBy(::key)
        if (keys.size != slots.size || keys.toSet() != byKey.keys) return slots
        return keys.map(byKey::getValue)
    }

    
    fun longPress(canTalk: Boolean, holdToTalk: Boolean): CapsuleLongPress = when {
        !canTalk -> CapsuleLongPress.Tap
        holdToTalk -> CapsuleLongPress.Talk
        else -> CapsuleLongPress.Ignore
    }

    
    fun label(entry: LaunchEntry): String = when (entry) {
        LaunchEntry.AskScreen -> tr(R.string.capsule_arc_ask_screen)
        LaunchEntry.Talk -> tr(R.string.capsule_arc_talk)
        LaunchEntry.Type -> tr(R.string.capsule_arc_type)
        LaunchEntry.Favorites -> tr(DesignR.string.recommendations_title)
        LaunchEntry.NewChat -> tr(R.string.capsule_arc_new_chat)
        LaunchEntry.VoiceCall -> tr(R.string.capsule_arc_voice_call)
        LaunchEntry.Teach -> tr(R.string.capsule_arc_teach)
        LaunchEntry.OpenEzer -> tr(R.string.capsule_arc_open_ezer)
        LaunchEntry.Saved -> tr(DesignR.string.recommendations_title)
        LaunchEntry.MiniApp -> tr(DesignR.string.miniapp_flag_title)
    }
}
