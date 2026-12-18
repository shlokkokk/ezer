package com.shlok.ezer.device

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display

class MainScreen(context: Context) {
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    private fun state(): Int? = runCatching { displays?.getDisplay(Display.DEFAULT_DISPLAY)?.state }.getOrNull()

    val on: Boolean get() = isOn(state()) { power?.isInteractive == true }

    
    fun watch(onChange: () -> Unit): () -> Unit {
        val dm = displays ?: return {}
        var last = state()
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != Display.DEFAULT_DISPLAY) return
                val now = state()
                if (now != last) { last = now; onChange() }
            }
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
        }
        runCatching { dm.registerDisplayListener(listener, Handler(Looper.getMainLooper())) }.onFailure { return {} }
        return { runCatching { dm.unregisterDisplayListener(listener) } }
    }

    companion object {
        
        internal fun isOn(state: Int?, interactive: () -> Boolean): Boolean = when (state) {
            Display.STATE_ON, Display.STATE_VR, Display.STATE_ON_SUSPEND -> true
            Display.STATE_OFF, Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND -> false
            else -> interactive()
        }
    }
}
