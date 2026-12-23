package com.shlok.ezer.proactive

import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.proactive.NoticeDecision
import com.shlok.ezer.core.proactive.NoticeFilter
import com.shlok.ezer.core.proactive.NoticeInbox
import com.shlok.ezer.core.proactive.NoticeRecord

data class AppGate(val blocked: Set<String>) {
    companion object {
        
        fun of(state: AppAccessState) = AppGate(state.blocked)
    }
}

internal object BlockedApps {
    
    fun readable(pkg: String, allowed: Set<String>, gate: AppGate): Boolean =
        NoticeFilter.decidePackage(pkg, allowed, gate.blocked) == NoticeDecision.Keep

    
    fun admits(r: NoticeRecord, allowed: Set<String>, gate: AppGate): Boolean =
        NoticeFilter.decide(r, allowed, gate.blocked) == NoticeDecision.Keep

    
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
