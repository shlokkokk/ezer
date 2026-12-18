package com.shlok.ezer.proactive

class ProactiveLockPolicy(lockedAtMs: Long) {
    sealed interface Action {
        
        data class PersistLockedAt(val atMs: Long) : Action
        
        data object Unbind : Action
        
        data object Rebind : Action
        
        data object CatchUp : Action
    }

    var lockedAtMs: Long = lockedAtMs
        private set
    var inLockedSpell: Boolean = false
        private set
    
    var catchUpOwed: Boolean = true
        private set

    
    fun start(locked: Boolean, connected: Boolean): List<Action> {
        catchUpOwed = true
        if (locked) {
            inLockedSpell = true
            return if (connected) listOf(Action.Unbind) else emptyList()
        }
        inLockedSpell = false
        return listOf(if (connected) catchUp() else Action.Rebind)
    }

    fun locked(nowMs: Long, connected: Boolean): List<Action> {
        val out = mutableListOf<Action>()
        if (!inLockedSpell) {
            inLockedSpell = true
            if (!catchUpOwed) {
                catchUpOwed = true
                lockedAtMs = nowMs
                out += Action.PersistLockedAt(nowMs)
            }
        }
        if (connected) out += Action.Unbind
        return out
    }

    fun unlocked(connected: Boolean): List<Action> {
        if (!inLockedSpell) return emptyList()
        inLockedSpell = false
        return listOf(if (connected) catchUp() else Action.Rebind)
    }

    
    fun ignoredWhileLocked(postedAtMs: Long, connected: Boolean): List<Action> {
        val before = postedAtMs - 1
        val out = mutableListOf<Action>()
        if (!inLockedSpell) {
            inLockedSpell = true
            if (!catchUpOwed || before < lockedAtMs) {
                lockedAtMs = before
                out += Action.PersistLockedAt(before)
            }
            catchUpOwed = true
        } else if (before < lockedAtMs) {
            lockedAtMs = before
            out += Action.PersistLockedAt(before)
        }
        if (connected) out += Action.Unbind
        return out
    }

    
    fun connected(locked: Boolean, nowMs: Long): List<Action> =
        if (locked) locked(nowMs, connected = true) else listOf(catchUp())

    
    private fun catchUp(): Action = Action.CatchUp

    
    fun caughtUp() {
        catchUpOwed = false
    }

    
    fun retry(locked: Boolean, connected: Boolean): List<Action> =
        if (catchUpOwed && !locked && !inLockedSpell && connected) listOf(catchUp()) else emptyList()
}
