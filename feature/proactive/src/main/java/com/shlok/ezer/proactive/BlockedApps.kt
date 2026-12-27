package com.shlok.ezer.proactive

import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.engine.proactive.NoticeDecision
import com.shlok.ezer.core.engine.proactive.NoticeFilter
import com.shlok.ezer.core.engine.proactive.NoticeInbox
import com.shlok.ezer.core.engine.proactive.NoticeRecord

/** [known] is false while the saved list cannot be read. No notification is taken in then, and nothing kept is thrown away. */
data class AppGate(val blocked: Set<String>, val known: Boolean = true) {
    companion object {
        
        fun of(state: AppAccessState) = AppGate(state.blocked, state.available)
    }
}

internal object BlockedApps {
    
    fun readable(pkg: String, allowed: Set<String>, gate: AppGate): Boolean =
        gate.known && NoticeFilter.decidePackage(pkg, allowed, gate.blocked) == NoticeDecision.Keep

    
    fun admits(r: NoticeRecord, allowed: Set<String>, gate: AppGate): Boolean =
        gate.known && NoticeFilter.decide(r, allowed, gate.blocked) == NoticeDecision.Keep

    
    fun learnEligible(pkg: String, allowed: Set<String>, blocked: Set<String>): Boolean =
        pkg in allowed && pkg !in blocked && !NoticeFilter.isSelf(pkg)

    
    fun purge(blocked: Set<String>, inbox: NoticeInbox, triage: TriageRunner, learn: LearnRunner) {
        inbox.removePackages { it !in blocked }
        triage.dropApps { it !in blocked }
        learn.forgetApps(blocked)
    }

    
    fun accessChanged(gate: AppGate, inbox: NoticeInbox, triage: TriageRunner, learn: LearnRunner) {
        purge(gate.blocked, inbox, triage, learn)
        triage.poke()
    }
}
