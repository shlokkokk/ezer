package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.model.ChatModel

data class TriageTarget(val providerId: String, val providerName: String, val model: String)

/** What the background work asks a model for. [long]: the answer takes longer, so the connection has to wait longer. */
enum class ProactiveCall(val long: Boolean) { Triage(false), Learn(false), Notes(true), Day(true), Span(true) }

class TargetedModel(val target: TriageTarget, val model: ChatModel)

/** The user agreed that notifications go to a model, and saw this one when they did. */
data class TriageConsent(val providerId: String, val model: String) {
    /** The yes is to the feature. It still counts after the user picks another model for it. */
    fun covers(target: TriageTarget?): Boolean = target != null

    /** Whether it is still the model the user saw. */
    fun isFor(target: TriageTarget?): Boolean = target?.let(::of) == this

    companion object {
        fun of(target: TriageTarget) = TriageConsent(target.providerId, target.model)
    }
}

enum class TriageGate {
    Off, NoModel, NeedsConsent, Ready;

    companion object {
        fun of(on: Boolean, consent: TriageConsent?, target: TriageTarget?): TriageGate = when {
            !on -> Off
            target == null -> NoModel
            consent == null || !consent.covers(target) -> NeedsConsent
            else -> Ready
        }
    }
}
