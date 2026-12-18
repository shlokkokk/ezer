package com.shlok.ezer.core.screen.map

import com.shlok.ezer.core.run.record.RunEvent

object ScreenMapMergeGate {
    
    fun wrongMerge(nodes: List<ScreenNode>, labeled: Map<String, String>): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (a in nodes) {
            val labelA = labeled[a.id] ?: continue
            val rec = ScreenRecognizer.identify(a.anchors.keys.toSet(), nodes) ?: continue
            if (rec.id == a.id) continue
            val labelB = labeled[rec.id] ?: continue
            if (labelA != labelB) out += a.id to rec.id
        }
        return out
    }

    
    fun wrongOwner(events: List<RunEvent>, graphs: Map<String, ScreenGraph>): List<String> {
        val owners = mutableMapOf<String, MutableSet<String>>()
        for (e in events) {
            val at = e as? RunEvent.ActionTarget ?: continue
            if (at.incomplete) continue
            for (a in listOf(at.before, at.after)) {
                val pkg = a.packageName ?: continue
                if (pkg !in graphs) continue
                val sig = ScreenId.signature(a.texts)
                owners.getOrPut(sig) { mutableSetOf() }.add(pkg)
            }
        }
        return owners.filterValues { it.size > 1 }.keys.sorted()
    }
}
