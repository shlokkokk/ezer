package com.shlok.ezer.core.engine.agent.batch

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Finds the items of a list among the elements of a screen. */
internal class EachCursor {
    /** [contentKey]: what an item is recognised by after scrolling. [ordinal]: which one of several that look the same. */
    data class Item(val contentKey: String, val ordinal: Int, val role: String, val name: String, val ref: String)

    fun match(elements: List<JsonObject>, role: String?, text: String?): List<Item> {
        val same = HashMap<String, Int>()
        return elements.mapNotNull { e ->
            fun field(name: String) = (e[name] as? JsonPrimitive)?.contentOrNull
            val (its, name) = field("role").orEmpty() to field("name").orEmpty()
            if ((role != null && its != role) || (text != null && text !in name)) return@mapNotNull null
            val key = "$its|$name"
            val before = same.merge(key, 1, Int::plus)!! - 1
            Item(key, before, its, name, field("actionRef") ?: field("ref").orEmpty())
        }
    }
}

/** Says for each look at the screen what comes next: an item, scrolling on, or the end. */
internal class ScrollCursor(private val role: String?, private val text: String?) {
    sealed class Step {
        data class DoNext(val item: EachCursor.Item) : Step()
        object Scroll : Step()
        object End : Step()
    }

    private val each = EachCursor()
    val seen = mutableSetOf<String>()
    val done = mutableSetOf<String>()

    /** The end is where scrolling brings nothing new. */
    fun advance(elements: List<JsonObject>, justScrolled: Boolean): Step {
        val items = each.match(elements, role, text)
        val isNew = seen.addAll(items.map { it.contentKey })
        val next = items.find { it.contentKey !in done }
        return if (next != null) Step.DoNext(next) else if (justScrolled && !isNew) Step.End else Step.Scroll
    }

    fun finish(item: EachCursor.Item) { done += item.contentKey }
}

/** Does the same with every item of a list, also with those further down. */
internal class EachRunner(role: String?, text: String?, private val onError: OnError) {
    enum class OnError { Stop, Skip }
    data class Outcome(val contentKey: String, val ok: Boolean)

    /** [stoppedAt]: the item where it ended early, or [GUARD]. */
    data class Summary(val done: Int, val failed: Int, val stoppedAt: String?, val perItem: List<Outcome>)

    private val cursor = ScrollCursor(role, text)

    suspend fun run(
        read: suspend () -> List<JsonObject>, scroll: suspend () -> Unit, doItem: suspend (EachCursor.Item) -> Boolean, maxItems: Int = MAX_ITEMS,
    ): Summary {
        val outcomes = mutableListOf<Outcome>()
        fun summary(stoppedAt: String?) = outcomes.count { it.ok }.let { Summary(it, outcomes.size - it, stoppedAt, outcomes) }
        var scrolled = false
        while (outcomes.size < maxItems) {
            when (val next = cursor.advance(read(), scrolled)) {
                ScrollCursor.Step.End -> return summary(null)
                ScrollCursor.Step.Scroll -> { scroll(); scrolled = true }
                is ScrollCursor.Step.DoNext -> {
                    val ok = doItem(next.item)
                    outcomes += Outcome(next.item.contentKey, ok)
                    if (!ok && onError == OnError.Stop) return summary(next.item.contentKey)
                    cursor.finish(next.item)
                    scrolled = false
                }
            }
        }
        return summary(GUARD)
    }

    companion object {
        const val GUARD = "__guard__"
        private const val MAX_ITEMS = 100_000
    }
}
