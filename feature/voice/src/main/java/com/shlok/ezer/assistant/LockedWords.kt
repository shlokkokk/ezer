package com.shlok.ezer.assistant

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.settings.ApprovalPrefs
import com.shlok.ezer.settings.DeviceAccessSettings
import com.shlok.ezer.settings.WakePrefs

/**
 * What somebody said to the locked phone. A voice does not prove who it is, so the words wait here until the phone is unlocked,
 * unless the owner allowed Ezer to unlock it for them. In memory only: after a restart they are gone.
 */
object LockedWords {
    private const val STAYS_MS = 2 * 60_000L
    private var held: Pair<String, Long>? = null

    fun hold(words: String, now: Long = SystemClock.elapsedRealtime()) { held = words.trim().takeIf { it.isNotEmpty() }?.to(now) }

    /** Once, and only soon after: words from an hour ago would surprise the user. */
    fun take(now: Long = SystemClock.elapsedRealtime()): String? = held.also { held = null }?.takeIf { now - it.second in 0..STAYS_MS }?.first

    /** A swipe opens a phone without a screen lock, so there is nothing to protect there. */
    fun locked(context: Context): Boolean = runCatching { context.getSystemService(KeyguardManager::class.java).isDeviceLocked }.getOrDefault(true)

    fun maySend(context: Context): Boolean =
        !locked(context) || WakePrefs.get(context).mayUnlock(unlockKey(context)) && mayUnlockIn(ApprovalPrefs.get(context).mode())

    /**
     * Unlocking for a voice is only allowed while Ezer still asks before calls, uninstalling and clearing data. In [ApprovalMode.Autonomous]
     * anybody near the phone could have Ezer send and delete in the owner's name, so the words wait for the owner instead.
     */
    internal fun mayUnlockIn(mode: ApprovalMode): Boolean = mode != ApprovalMode.Autonomous

    /** Names the saved screen lock, or null when Ezer could not use it. Another PIN is another name, so the owner is asked again. */
    fun unlockKey(context: Context): String? = DeviceAccessSettings.ofOrNull(context)?.config?.value
        ?.takeIf { it.enabled && it.kind != null && !it.blocked && !it.localBlocked }?.revision?.ifBlank { null }
}
