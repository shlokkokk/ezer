package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role

enum class ContextLayer {
    Task,
    Knowledge,
    Skills,
    Runtime,
}

enum class Trust {
    Record,
    UserMemory,
    Observed,
    Ezer,
    Reference,
    Runtime,
    Screen,
}

enum class ContextKind(
    val wire: String,
    val layer: ContextLayer,
    val trust: Trust,
    val pinned: Boolean,
) {
    PriorTurns("prior_turns", ContextLayer.Task, Trust.Record, true),
    Memory("memory", ContextLayer.Task, Trust.UserMemory, true),
    Observed("observed", ContextLayer.Task, Trust.Observed, true),
    DeskNote("desk_note", ContextLayer.Task, Trust.Ezer, true),
    TaskSource("task_source", ContextLayer.Task, Trust.Ezer, true),
    AppKnowledge("app_knowledge", ContextLayer.Knowledge, Trust.Reference, true),
    SiteKnowledge("site_knowledge", ContextLayer.Knowledge, Trust.Reference, true),
    ScreenMap("screen_map", ContextLayer.Knowledge, Trust.Reference, true),
    MiniApps("miniapps", ContextLayer.Task, Trust.Reference, true),
    SkillsIndex("skills_index", ContextLayer.Skills, Trust.Reference, true),
    Channel("channel", ContextLayer.Runtime, Trust.Runtime, true),
    UserScreen("user_screen", ContextLayer.Runtime, Trust.Screen, true),
    RuntimeState("runtime_state", ContextLayer.Runtime, Trust.Runtime, false),
    Notice("notice", ContextLayer.Runtime, Trust.Ezer, false);

    companion object {
        fun ofWire(w: String): ContextKind? = entries.firstOrNull { it.wire == w }
    }
}

data class ContextBudget(
    val total: Int = DEFAULT_TOTAL,
    val layers: Map<ContextLayer, Int> = mapOf(
        ContextLayer.Task to DEFAULT_TASK,
        ContextLayer.Knowledge to DEFAULT_KNOWLEDGE,
    ),
    val knowledgeItem: Int = DEFAULT_KNOWLEDGE_ITEM,
    val maxKnowledge: Int = DEFAULT_MAX_KNOWLEDGE,
    val minKeep: Int = DEFAULT_MIN_KEEP,
) {
    companion object {
        const val DEFAULT_TOTAL = 8_000
        const val DEFAULT_TASK = 4_000
        const val DEFAULT_KNOWLEDGE = 5_000
        const val DEFAULT_KNOWLEDGE_ITEM = 2_000
        const val DEFAULT_MAX_KNOWLEDGE = 3
        const val DEFAULT_MIN_KEEP = 150

        fun forWindow(window: Int): ContextBudget {
            if (window <= 0) return ContextBudget()
            val scale = (window / 128_000.0).coerceIn(0.5, 2.0)
            return ContextBudget(
                total = (DEFAULT_TOTAL * scale).toInt(),
                layers = mapOf(
                    ContextLayer.Task to (DEFAULT_TASK * scale).toInt(),
                    ContextLayer.Knowledge to (DEFAULT_KNOWLEDGE * scale).toInt(),
                ),
                knowledgeItem = (DEFAULT_KNOWLEDGE_ITEM * scale).toInt(),
                maxKnowledge = DEFAULT_MAX_KNOWLEDGE,
                minKeep = DEFAULT_MIN_KEEP,
            )
        }
    }
}

data class ContextBlock(val kind: ContextKind, val text: String)

class ContextBuilder(
    val budget: ContextBudget = ContextBudget(),
) {
    private val blocks = mutableListOf<ContextBlock>()

    fun add(kind: ContextKind, text: String) {
        if (text.isBlank()) return
        blocks += ContextBlock(kind, text.trim())
    }

    fun pinnedMessages(): List<Message> =
        build(blocks.filter { it.kind.pinned })

    fun start(): List<Message> = build(blocks)

    fun build(items: List<ContextBlock> = blocks): List<Message> {
        if (items.isEmpty()) return emptyList()
        var remainingTotal = budget.total
        val layerRemaining = budget.layers.toMutableMap()
        var knowledgeCount = 0
        val messages = mutableListOf<Message>()

        for (item in items) {
            if (remainingTotal < budget.minKeep) break
            if (item.kind.layer == ContextLayer.Knowledge) {
                if (knowledgeCount >= budget.maxKnowledge) continue
            }

            val layerCap = layerRemaining[item.kind.layer] ?: remainingTotal
            val itemCap = if (item.kind.layer == ContextLayer.Knowledge) {
                minOf(budget.knowledgeItem, layerCap, remainingTotal)
            } else {
                minOf(layerCap, remainingTotal)
            }
            if (itemCap < budget.minKeep) continue

            val clipped = TokenEstimate.clip(item.text, itemCap)
            if (clipped.isBlank()) continue
            val used = TokenEstimate.of(clipped)
            remainingTotal = (remainingTotal - used).coerceAtLeast(0)
            layerRemaining[item.kind.layer] = (layerCap - used).coerceAtLeast(0)
            if (item.kind.layer == ContextLayer.Knowledge) knowledgeCount++

            messages += Message(Role.User, listOf(Part.Text(clipped)), Author.Ezer)
        }
        return messages
    }
}
