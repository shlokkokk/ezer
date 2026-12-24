package com.shlok.ezer.core.run

import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.action.ConfirmChoice
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.tool.Verb

@JvmInline value class RunId(val value: String) {
    init { require(value.isNotBlank()) }
    override fun toString(): String = value
}

data class RunSpec(
    val id: RunId,
    val goal: String,
    val threadId: String,
    val priorTurns: List<Turn> = emptyList(),
    val provenance: RunProvenance = RunProvenance(),
    
    val capabilities: Set<String>? = null,
    
    val readOnly: Boolean = false,
    val parent: RunId? = null,
    val stepBudget: Int? = null,
    
    val replay: Boolean = true,
    
    val parallelChild: Boolean = false,
    val preauthorizedCallNumber: String? = null,

    /** Whom a plan writes to. Everybody else who goes by the same name is somebody else. */
    val people: List<Person> = emptyList(),
    val sendsAllowed: Boolean = false,
    
    val miniappScope: String? = null,
    
    val miniappFeed: String? = null,
    
    val guest: Boolean = false,
) {
    init {
        require(goal.isNotBlank() && threadId.isNotBlank())
    }
}

val GUEST_VERBS: Set<Verb> = setOf(
    Verb.Wait, Verb.EndNotDone,
    Verb.WebSearch, Verb.WebFetch,
)

sealed interface RunInput {
    
    data class Steer(val messageId: String, val text: String) : RunInput
    
    data class Redirect(val messageId: String, val text: String) : RunInput
    data class Answer(val text: String, val askId: String? = null) : RunInput
    data class Confirm(val choice: ConfirmChoice, val askId: String? = null) : RunInput
    data class HandBack(val result: com.shlok.ezer.core.tool.HandBack, val askId: String? = null) : RunInput
    data object Cancel : RunInput
}

enum class InputReceipt { Accepted, NoPendingInteraction, NextTask, Closed }

sealed interface RunPhase {
    data object Queued : RunPhase
    data object Preparing : RunPhase
    data object Running : RunPhase
    data class WaitingUser(val askId: String? = null) : RunPhase
    data class Parked(val askId: String) : RunPhase
    data class Paused(val reason: String) : RunPhase
    data object Finishing : RunPhase
    data object Aftercare : RunPhase
    data object Ended : RunPhase
    data object Interrupted : RunPhase
}
