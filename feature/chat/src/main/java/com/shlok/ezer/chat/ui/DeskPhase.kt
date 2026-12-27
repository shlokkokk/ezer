package com.shlok.ezer.chat.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase
import com.shlok.ezer.core.engine.frontdesk.DeskTaskView
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat

internal data class DeskPhaseStyle(val label: String, val fg: Color, val bg: Color, val dot: Color)

@Composable
internal fun deskPhaseStyle(view: DeskTaskView): DeskPhaseStyle = deskPhaseStyle(view.state, view.position)

@Composable
internal fun deskPhaseStyle(phase: DeskTaskPhase, position: Int? = null): DeskPhaseStyle {
    val c = EzerTheme.colors
    return when (phase) {
        DeskTaskPhase.Running -> DeskPhaseStyle(S.chat.deskPhaseRunning, c.accent, c.accentSoft, c.accent)
        DeskTaskPhase.Queued -> DeskPhaseStyle(
            position?.let { S.chat.deskPhaseQueuedAt(place = it) } ?: S.chat.deskPhaseQueued,
            c.ink2, c.fill, c.ink3,
        )
        DeskTaskPhase.NeedsYou -> DeskPhaseStyle(S.chat.deskPhaseNeedsYou, c.warn, c.warnSoft, c.warn)
        DeskTaskPhase.Done -> DeskPhaseStyle(S.chat.deskPhaseDone, c.ok, c.okSoft, c.ok)
        DeskTaskPhase.Failed -> DeskPhaseStyle(S.chat.deskPhaseFailed, c.bad, c.badSoft, c.bad)
        DeskTaskPhase.Cancelled -> DeskPhaseStyle(S.chat.deskPhaseCancelled, c.ink3, c.fill, c.ink3)
    }
}

internal val DeskTaskView.inProgress: Boolean
    get() = state == DeskTaskPhase.Running || state == DeskTaskPhase.Queued || state == DeskTaskPhase.NeedsYou
