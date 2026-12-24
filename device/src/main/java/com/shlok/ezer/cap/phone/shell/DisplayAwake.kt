package com.shlok.ezer.cap.phone.shell

import java.lang.reflect.Method

internal class DisplayAwake(
    
    private val poke: (Int) -> Boolean,
    
    private val repeat: (Runnable) -> () -> Unit,
    
    private val wake: (Int) -> Boolean = { false },
    
    private val mainOn: () -> Boolean = { true },
    private val now: () -> Long = { 0L },
    private val pause: (Long) -> Unit = {},
) {
    private val running = HashMap<Int, () -> Unit>()
    
    private val woken = HashMap<Int, Long>()
    @Volatile private var unavailable = false

    fun start(displayId: Int) {
        if (unavailable) return
        val cancel = repeat(Runnable {
            if (!mainOn()) wakeGroup(displayId) else synchronized(running) { woken.clear() }
            if (!poke(displayId)) giveUp()
        })
        synchronized(running) { running.put(displayId, cancel) }?.invoke()
        if (unavailable) stopAll()
    }

    
    fun beforeUse(displayId: Int) {
        if (displayId <= DEFAULT_DISPLAY || synchronized(running) { displayId !in running }) return
        if (mainOn()) { synchronized(running) { woken.clear() }; return }
        val at = synchronized(running) { woken[displayId] } ?: (if (wakeGroup(displayId)) now() else return)
        val left = at + SETTLE_MS - now()
        if (left > 0) pause(left)
    }

    private fun wakeGroup(displayId: Int): Boolean {
        if (!wake(displayId)) return false
        val t = now()
        synchronized(running) { if (displayId in running) woken.putIfAbsent(displayId, t) }
        return true
    }

    fun stop(displayId: Int) {
        synchronized(running) { woken.remove(displayId); running.remove(displayId) }?.invoke()
    }

    fun stopAll() {
        synchronized(running) { woken.clear(); running.values.toList().also { running.clear() } }.forEach { it() }
    }

    private fun giveUp() {
        unavailable = true
        stopAll()
    }

    companion object {
        const val PERIOD_MS = 4_000L
        
        const val SETTLE_MS = 500L
        private const val DEFAULT_DISPLAY = 0
        // PowerManager.USER_ACTIVITY_EVENT_TOUCH
        const val EVENT_TOUCH = 2
        private const val DEFAULT_DISPLAY_GROUP = 0

        
        fun needed(flags: Int, ownGroupFlag: Int, groupId: Int?): Boolean =
            flags and ownGroupFlag != 0 && groupId != DEFAULT_DISPLAY_GROUP

        
        fun userActivityMethod(cls: Class<*>): Method? = cls.methods.firstOrNull {
            it.name == "userActivity" && it.parameterTypes.contentEquals(PER_DISPLAY)
        }

        private val PER_DISPLAY = arrayOf<Class<*>>(Int::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
    }
}
