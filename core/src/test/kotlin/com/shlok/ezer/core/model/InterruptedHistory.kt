package com.shlok.ezer.core.model

import com.shlok.ezer.core.engine.agent.AgentLoop

internal object InterruptedHistory {
    const val ASK = "Explain photosynthesis in detail"
    const val PARTIAL = "Photosynthesis is how green plants use light to turn carbon dioxide and water"
    val STEER = "${AgentLoop.STEER_MARKER}\nKeep it short"
    const val RUNTIME = "Current place: no screen or page read yet"

    val messages = listOf(
        Message(Role.User, listOf(Part.Text(ASK)), Author.User),
        Message(Role.Assistant, listOf(Part.Text(PARTIAL)), Author.Ezer),
        Message(Role.User, listOf(Part.Text(STEER)), Author.User),
        Message(Role.User, listOf(Part.Text(RUNTIME)), Author.Ezer),
    )
}
