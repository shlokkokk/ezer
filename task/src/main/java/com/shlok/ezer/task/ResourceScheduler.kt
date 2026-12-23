package com.shlok.ezer.task

import com.shlok.ezer.cap.web.TabBudget
import com.shlok.ezer.core.screen.uistate.AppWait
import com.shlok.ezer.takeover.TakeoverQueue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.locks.ReentrantLock

class ResourceScheduler(
    val tabBudget: TabBudget = TabBudget(),
    val takeoverQueue: TakeoverQueue = TakeoverQueue(),
    val clipboard: ReentrantLock = ReentrantLock(true),
) {
    
    private val apps = HashMap<String, String>()
    
    private val waiting = HashMap<String, String>()
    
    private val released = MutableStateFlow(0L)

    
    @Synchronized
    fun reserveApp(packageName: String, owner: String, holderActive: (String) -> Boolean, stillUsed: () -> Boolean): Boolean {
        if (!appFree(packageName, owner, holderActive, stillUsed)) return false
        apps[packageName] = owner
        return true
    }

    
    @Synchronized
    fun appFree(packageName: String, owner: String, holderActive: (String) -> Boolean, stillUsed: () -> Boolean): Boolean {
        val holder = apps[packageName]
        return holder == null || holder == owner || !holderActive(holder) || !stillUsed()
    }

    @Synchronized fun releaseOwner(owner: String) {
        waiting.remove(owner)
        if (apps.values.removeAll { it == owner }) released.value++
    }

    @Synchronized fun appHolder(packageName: String): String? = apps[packageName]

    
    suspend fun awaitApp(
        packageName: String, owner: String, timeoutMs: Long,
        holderActive: (String) -> Boolean, free: suspend () -> Boolean, pollMs: Long = POLL_MS,
    ): AppWait {
        if (!startWaiting(owner, packageName, holderActive)) return AppWait.WouldDeadlock
        try {
            return withTimeoutOrNull(timeoutMs) {
                while (!free()) {
                    val seen = released.value
                    withTimeoutOrNull(pollMs) { released.first { it != seen } }
                }
                AppWait.Free
            } ?: AppWait.TimedOut
        } finally {
            stopWaiting(owner)
        }
    }

    @Synchronized private fun startWaiting(owner: String, packageName: String, holderActive: (String) -> Boolean): Boolean {
        if (wouldDeadlock(owner, packageName, holderActive)) return false
        waiting[owner] = packageName
        return true
    }

    @Synchronized private fun stopWaiting(owner: String) {
        waiting.remove(owner)
    }

    
    private fun wouldDeadlock(owner: String, packageName: String, holderActive: (String) -> Boolean): Boolean {
        fun holderOf(pkg: String) = apps[pkg]?.takeIf(holderActive)
        var holder = holderOf(packageName)?.takeIf { it != owner } ?: return false
        val seen = HashSet<String>()
        while (seen.add(holder)) {
            val next = holderOf(waiting[holder] ?: return false) ?: return false
            if (next == owner) return true
            holder = next
        }
        return false
    }

    interface Owner {
        val resources: ResourceScheduler
    }

    companion object {
        fun of(context: android.content.Context): ResourceScheduler =
            (context.applicationContext as? Owner)?.resources
                ?: error("Application (${context.applicationContext.javaClass.name}) must implement ResourceScheduler.Owner")

        const val POLL_MS = 1_000L
    }
}
