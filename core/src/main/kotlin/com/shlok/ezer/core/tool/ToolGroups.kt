package com.shlok.ezer.core.tool

import com.shlok.ezer.core.model.ToolSpec

internal object ToolGroups {
    
    const val SCREENS = "screens"

    
    class Slot(val full: ToolSpec, val entry: ToolSpec?, val group: String?)

    
    fun layout(slots: List<Slot>, expanded: Set<String>, extra: Map<String, List<ToolSpec>> = emptyMap()): List<ToolSpec> =
        order(slots).flatMap { g ->
            val members = slots.filter { it.group == g }
            if (g == null || g in expanded) members.map { it.full } + extra[g].orEmpty()
            else members.mapNotNull { it.entry }
        }

    
    fun order(slots: List<Slot>): List<String?> = listOf(null, SCREENS) + slots.mapNotNull { it.group }.filter { it != SCREENS }.distinct()
}
