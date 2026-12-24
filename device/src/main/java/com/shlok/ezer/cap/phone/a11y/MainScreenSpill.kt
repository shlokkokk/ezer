package com.shlok.ezer.cap.phone.a11y

import android.view.accessibility.AccessibilityEvent

internal object MainScreenSpill {
    const val MAIN = 0
    const val NEW = -1

    
    data class Arrival(
        val taskId: Int,
        val packageName: String?,
        val userId: Int,
        val at: Long,
        val from: Int,
        val sameTask: Boolean,
        val standard: Boolean,
        val now: Int,
        val topActivity: String? = null,
    )

    
    data class Tap(val at: Long, val packageName: String?)

    sealed interface Verdict { val arrival: Arrival }
    
    data class PullBack(override val arrival: Arrival) : Verdict
    
    data class InUse(override val arrival: Arrival) : Verdict

    
    fun isUserTap(eventType: Int): Boolean = when (eventType) {
        AccessibilityEvent.TYPE_VIEW_CLICKED,
        AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
        AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
        AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        -> true
        else -> false
    }

    
    fun userActive(userActiveBefore: Boolean, baselineInteractions: Long, currentInteractions: Long): Boolean =
        userActiveBefore || (baselineInteractions >= 0 && currentInteractions != baselineInteractions)

    
    fun decide(
        arrivals: List<Arrival>,
        since: Long,
        windowMs: Long,
        topBefore: Int,
        excluded: Set<String>,
        userTaps: List<Tap>,
        homePackages: Set<String> = emptySet(),
        userActiveBefore: Boolean = false,
    ): List<Verdict> {
        val ordered = arrivals.sortedBy { it.at }
        val navReturns = ordered
            .filter { (it.packageName in homePackages || !it.standard) && (it.from == NEW || it.from == MAIN) }
            .map { it.at }
        val out = LinkedHashMap<Int, Verdict>()
        for (a in ordered) {
            val v = verdict(a, since, windowMs, topBefore, excluded, userTaps, navReturns, userActiveBefore) ?: continue
            out.remove(a.taskId)
            out[a.taskId] = v
        }
        return out.values.toList()
    }

    enum class Handling {
        
        Move,
        
        LeaveForUser,
    }

    
    fun handling(systemPackage: Boolean, systemPicker: Boolean, optionsMatch: Boolean): Handling =
        if (systemPackage && (systemPicker || optionsMatch)) Handling.LeaveForUser else Handling.Move

    
    fun picked(
        arrivals: List<Arrival>,
        chooserTask: Int,
        gone: Long,
        slackMs: Long,
        waitMs: Long,
        topBefore: Int,
        excluded: Set<String>,
        homePackages: Set<String> = emptySet(),
    ): Arrival? =
        decide(arrivals.filter { it.taskId != chooserTask }, gone - slackMs, waitMs + slackMs, topBefore, excluded, emptyList(), homePackages)
            .filterIsInstance<PullBack>().lastOrNull()?.arrival

    
    fun needsUser(passwordField: Boolean, readable: Boolean, secureWindow: Boolean): Boolean = passwordField || (!readable && secureWindow)

    
    fun authenticatorUi(pkg: String, authenticators: Set<String>, hasLauncher: Boolean): Boolean =
        pkg in authenticators && !hasLauncher

    
    data class LastStart(val packageName: String, val launchedFrom: String?)

    
    fun lastStart(dump: String): LastStart? {
        val block = dump.substringAfter("mLastStarter:", "").substringAfter("mStartActivity:", "")
        if (block.isEmpty()) return null
        val pkg = Regex("""\bpackageName=(\S+)""").find(block)?.groupValues?.get(1) ?: return null
        val from = Regex("""\blaunchedFromPackage=(\S+)""").find(block)?.groupValues?.get(1)?.takeIf { it != "null" }
        return LastStart(pkg, from)
    }

    
    fun userLaunched(pkg: String, last: LastStart?, launchSurfaces: Set<String>): Boolean =
        last != null && last.packageName == pkg && last.launchedFrom in launchSurfaces

    private fun verdict(
        a: Arrival,
        since: Long,
        windowMs: Long,
        topBefore: Int,
        excluded: Set<String>,
        userTaps: List<Tap>,
        homeReturns: List<Long>,
        userActiveBefore: Boolean,
    ): Verdict? {
        if (a.at < since || a.at > since + windowMs) return null
        val pkg = a.packageName ?: return null
        if (!a.standard || pkg in excluded) return null
        if (a.from != NEW && a.from != MAIN) return null
        if (a.now != MAIN) return null
        if (homeReturns.any { it in since..a.at }) return null
        if (userTaps.any { it.at in since..a.at }) return null
        if (userActiveBefore) return InUse(a)
        if (userTaps.any { it.at >= a.at && it.packageName == pkg }) return InUse(a)
        if (a.taskId == topBefore) return if (a.sameTask) InUse(a) else null
        return PullBack(a)
    }
}
