package com.shlok.ezer.core.learn.teach

import com.shlok.ezer.core.learn.skills.PersonalSkill

object TeachPending {
    fun find(drafts: Map<String, PersonalSkill>, traceId: String): Pair<String, PersonalSkill>? {
        val marker = TeachSkill.PREFIX + traceId
        return drafts.entries.firstOrNull { it.value.learnedFrom == marker }?.toPair()
    }
}
