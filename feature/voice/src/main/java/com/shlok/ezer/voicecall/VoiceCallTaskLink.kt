package com.shlok.ezer.voicecall

import com.shlok.ezer.core.agent.Turn as ChatTurn
import com.shlok.ezer.core.engine.frontdesk.DeskTaskPhase

object VoiceCallTaskLink {
    
    fun runFor(phase: DeskTaskPhase, liveRun: String?, savedTurns: () -> List<ChatTurn>): String? = when (phase) {
        DeskTaskPhase.Queued -> null
        DeskTaskPhase.Running, DeskTaskPhase.NeedsYou -> liveRun
        DeskTaskPhase.Done, DeskTaskPhase.Failed, DeskTaskPhase.Cancelled ->
            liveRun ?: savedTurns().lastOrNull { it.runId != null }?.runId
    }
}
