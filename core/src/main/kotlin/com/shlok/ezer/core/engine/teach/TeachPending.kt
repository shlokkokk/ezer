package com.shlok.ezer.core.engine.teach

import com.shlok.ezer.core.engine.skills.PersonalSkill

object TeachPending {
    fun find(drafts: Map<String, PersonalSkill>, traceId: String): Pair<String, PersonalSkill>? {
        val target = "${TeachSkill.PREFIX}$traceId"
        return drafts.entries.firstOrNull { it.value.learnedFrom == target }?.toPair()
    }
}
