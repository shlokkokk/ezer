package com.shlok.ezer.cap.phone.display

import com.shlok.ezer.core.engine.run.ManualControl
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow

interface PipInput {
    
    val controlState: StateFlow<ManualControl.State>
    
    val controlVersion: Long

    
    suspend fun beginControl(session: ManualControl.Session): Boolean

    
    fun endControl(): Deferred<Unit>

    
    fun releaseControl(session: ManualControl.Session)

    
    suspend fun tap(version: Long, fx: Float, fy: Float)

    
    suspend fun swipe(version: Long, points: List<Pair<Float, Float>>, durationMs: Long)

    
    suspend fun back(version: Long)

    
    suspend fun injectTouch(
        version: Long,
        action: Int,
        downTime: Long,
        eventTime: Long,
        pointerIds: IntArray,
        normXs: FloatArray,
        normYs: FloatArray,
    ): Boolean

    
    suspend fun cancelTouch(version: Long, downTime: Long)

    
    fun onInteractiveChanged(interactive: Boolean)
}
