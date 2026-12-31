package com.shlok.ezer.core.engine.screen.map

import com.shlok.ezer.core.run.record.RunEvent

/** Draws the map of each app a task was in from what it recorded. */
class ScreenMapBuilder {
    fun apply(runId: String, events: List<RunEvent>): Map<String, ScreenGraph> {
        val apps = LinkedHashMap<String, LinkedHashMap<String, ScreenNode>>()
        fun visit(app: String, texts: List<String>): ScreenNode {
            val nodes = apps.getOrPut(app) { LinkedHashMap() }
            val id = ScreenId.of(app, ScreenId.signature(texts))
            val seen = nodes[id]
            val anchors = LinkedHashMap(seen?.anchors.orEmpty()).also { all -> texts.distinct().forEach { all[it] = (all[it] ?: 0) + 1 } }
            return (seen?.copy(anchors = anchors, visits = seen.visits + 1) ?: ScreenNode(id, app, anchors = anchors)).also { nodes[id] = it }
        }
        for (e in events) {
            if (e !is RunEvent.ActionTarget || e.incomplete) continue
            val from = e.before.packageName ?: continue
            val here = visit(from, e.before.texts)
            val to = e.after.packageName ?: continue
            val there = visit(to, e.after.texts)
            val effect = when {
                to != from -> TransitionEffect.LEFT_APP
                there.id != here.id -> TransitionEffect.NAVIGATED
                e.effective -> TransitionEffect.STATE_CHANGED
                else -> TransitionEffect.NONE
            }
            val way = Transition(e.tool, e.target?.name?.ifBlank { null }, effect, there.id.takeIf { to == from })
            val nodes = apps.getValue(from)
            val node = nodes.getValue(here.id)
            nodes[here.id] = node.copy(transitions = node.transitions + (way.key() to (node.transitions[way.key()]?.let { it.copy(count = it.count + 1) } ?: way)))
        }
        return apps.mapValues { (app, nodes) -> ScreenGraph(app, nodes.mapValues { (_, n) -> n.copy(status = if (n.visits > 1) ScreenNode.CONFIRMED else ScreenNode.PROVISIONAL) }) }
    }
}
