package com.shlok.ezer.calls.briefing

import com.shlok.ezer.calls.CallMsg
import com.shlok.ezer.calls.CallText
import com.shlok.ezer.calls.CallTextError

import com.shlok.ezer.calls.CallTaskBrief
import com.shlok.ezer.calls.LiveVoiceEvent

/** Control is recognized only from a complete current owner turn, never model text. */
internal object VoiceBriefingAuthorization {
    const val PHRASE = "I'm done, make the call"
    private val enPattern = Regex("(?i)(?:i['’]?m|i am)?\\s*done[,.!;\\s]+make the call[.!]?")
    fun matches(event: LiveVoiceEvent.UserTranscript): Boolean {
        if (!event.isFinal || !event.isCompleteFinal || !event.isCurrentTurn) return false
        // Ignore only ordinary whitespace and punctuation separating these two exact clauses.
        // Quotes, extra words, negation, conditional statements and quoted examples all fail closed.
        val text = event.text.trim()
        return text.matches(enPattern)
    }
}

internal class VoiceBriefingConversation(initialBrief: CallTaskBrief?) {
    private val initial = initialBrief?.validatedSnapshot()
    private val turns = mutableListOf<String>()
    private var terminal = false

    val ownerTranscript: String get() = turns.joinToString("\n")

    /** A null return means keep listening. A snapshot can be returned at most once. */
    fun accept(event: LiveVoiceEvent.UserTranscript): CallTaskBrief? {
        if (terminal || !event.isFinal) return null
        if (!event.isCompleteFinal) throw VoiceBriefingFailure(CallMsg.BRIEF_NOT_FULLY_RECOGNIZED())
        // The shared provider event deliberately has no turn identity/sequence. Never reorder
        // a late correction by arrival time, or silently lose it by discarding it.
        if (!event.isCurrentTurn) throw VoiceBriefingFailure(CallMsg.BRIEF_ORDER_CHANGED())
        if (VoiceBriefingAuthorization.matches(event)) {
            if (event.hasUnresolvedPriorTurn) {
                throw VoiceBriefingFailure(CallMsg.BRIEF_EARLIER_INCOMPLETE())
            }
            val brief = snapshot()
            terminal = true
            return brief
        }
        // The provider normally emits one final per item. Consecutive repeated finals add no
        // instruction and cannot consume the task capacity twice.
        if (event.text.isNotBlank() && event.text.trim() != turns.lastOrNull()) turns.add(event.text.trim())
        if (ownerTranscript.length > CallTaskBrief.MAX_CONTEXT_CHARS) {
            throw VoiceBriefingFailure(CallMsg.BRIEF_TOO_LONG())
        }
        return null
    }

    fun cancel() { terminal = true }

    private fun snapshot(): CallTaskBrief {
        if (turns.isEmpty()) return initial ?: throw VoiceBriefingFailure(CallMsg.BRIEF_NOTHING_HEARD())
        val original = initial?.let {
            buildString {
                append("Original briefing:\nGoal: ").append(it.goal)
                if (it.questions.isNotEmpty()) append("\nMust ask:\n").append(it.questions.joinToString("\n"))
                if (it.context.isNotEmpty()) append("\nBackground: ").append(it.context)
                if (it.constraints.isNotEmpty()) append("\nConstraints: ").append(it.constraints)
                append("\nSpoken additions (where they conflict, the owner's later words win):\n")
            }
        }.orEmpty()
        val full = original + ownerTranscript
        if (full.length > CallTaskBrief.MAX_CONTEXT_CHARS) {
            throw VoiceBriefingFailure(CallMsg.BRIEF_TOO_LONG())
        }
        // Keep every owner instruction verbatim, including corrections and boundaries. Model
        // clarifications never enter the task as if they were owner-confirmed facts.
        return CallTaskBrief(goal = "Handle this call exactly as the owner briefed it out loud", context = full).validatedSnapshot()
    }

    companion object {
        const val GREETING = "Tell me what this call needs to get done. I'm listening."

        
        fun promptFor(languageTag: String?, greeting: String = GREETING): String {
            val lang = languageTag?.takeIf { it.isNotBlank() }
                ?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage(java.util.Locale.ENGLISH) }
                ?.ifBlank { null } ?: "English"
            return "You are phone assistant Ezer. Right now you are only taking a pre-call briefing from the phone owner; no call has been dialed yet. " +
                "Speak concisely in $lang. Ask only one truly missing question at a time about the goal, must-ask questions, background, or what must not be promised. " +
                "Owner corrections override earlier statements. Label any suggestion of yours as a suggestion and never present a guess as fact. " +
                "The owner may speak in several parts, pause and continue, or revise the briefing; a pause, silence, your own understanding or your own summary never means the briefing is over. " +
                "Keep listening until the owner authorizes the call. Do not say the briefing is complete or hurry the owner to finish. " +
                "Never claim you already dialed or completed anything, and do not perform any phone control. " +
                "Only the owner saying \"$PHRASE_TEXT\" on its own authorizes dialing; never say it for them or accept another confirmation phrase instead. " +
                "Start by saying: $greeting"
        }

        
        fun briefContext(brief: CallTaskBrief, languageTag: String?): String =
            "\nThe owner has already filled in this briefing; use it only as context for this conversation:\nGoal: ${brief.goal}\n" +
                "Must ask: ${brief.questions.joinToString("; ")}\nBackground: ${brief.context}\nConstraints: ${brief.constraints}"

        private const val PHRASE_TEXT = VoiceBriefingAuthorization.PHRASE
    }
}

internal class VoiceBriefingFailure(val safeMessage: CallText) : Exception(safeMessage.model), CallTextError {
    override val text: CallText get() = safeMessage
}
