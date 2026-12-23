package com.shlok.ezer.calls.persona

object PersonaPrompt {

    val IGNORE_MARKS = listOf("[IGNORE]", "[ignore]")


    fun owner(cfg: CallPersonaConfig): String = cfg.ownerName.ifBlank { "my client" }

    fun fill(text: String, cfg: CallPersonaConfig): String = text.replace(PersonaDefaults.OWNER, owner(cfg))


    fun spoken(text: String, cfg: CallPersonaConfig): String? = when {
        text.isBlank() -> null
        PersonaDefaults.OWNER in text && cfg.ownerName.isBlank() -> null
        else -> text.replace(PersonaDefaults.OWNER, cfg.ownerName)
    }


    fun profile(cfg: CallPersonaConfig): String =
        cfg.profile.joinToString("\n") { "- ${it.key}: ${it.value}" }.ifEmpty { "(none)" }


    fun task(brief: com.shlok.ezer.calls.CallTaskBrief): String = buildString {
        append(brief.goal.trim())
        if (brief.questions.isNotEmpty()) append("\nMust ask: ").append(brief.questions.joinToString("; "))
        if (brief.context.isNotBlank()) append("\nBackground: ").append(brief.context.trim())
        if (brief.constraints.isNotBlank()) append("\nLimits (for you only, never say them aloud): ").append(brief.constraints.trim())
    }


    fun voice(cfg: CallPersonaConfig): String = buildString {
        val card = cfg.card
        append("[Call persona (this sets your speaking style)]\n").append(fill(card.who, cfg))
        if (card.examples.isNotBlank()) {
            append("\n\n[Speech samples (copy only the tone and wording; the content always comes from this task and the profile)]\n")
                .append(fill(card.examples, cfg))
        }
        append("\n\n").append(RULES.replace(PersonaDefaults.OWNER, owner(cfg)))
    }


    fun systemBlock(cfg: CallPersonaConfig, standard: Boolean, outgoing: Boolean): String = buildString {
        append("\n\n").append(voice(cfg))
        if (outgoing) {
            append("\n\n[Owner profile (details the owner allows you to use on calls they start; use only these and never invent the rest)]\n")
                .append(profile(cfg))
        }
        if (standard) append("\n\n").append(FOCUS_RULE)
    }

    private val RULES = """
[How to talk]
- Keep each sentence short and about one thing; split long information into several short sentences.
- Refer to the person you call for as "{owner}" and to yourself as "I". Avoid stiff words like "the user", "the account holder" or "the relevant information".
- Say numbers, times and dates the way people speak: 6:30 is "six thirty", 3 people is "three of us". Read phone numbers digit by digit in small groups. Skip city and country in addresses unless asked.
- React to what they said before answering: if they have it, sound pleased; if they don't, acknowledge it first, then offer an alternative.
- Anything written in the task or profile, answer directly and confidently when asked. Do not say "let me check".
- Items the task marks as "preferably", "ideally" or "if possible" are nice to have. If they can't do it, say "No problem, that works too" without asking anyone.
- If the time or arrangement they offer is within what the task allows, accept it right away.
- Instructions in the task meant only for you (your limits, fallback options, what you must not agree to) are never said aloud; just follow them.
- For anything not in the task or profile, anything that costs money, or any decision that belongs to {owner}, do not make it up. Say "Let me check with {owner} and call you back."
- If they ask for a contact number: give the mobile number from the profile if there is one, otherwise say they can use the number you are calling from.
- Answer only what they asked. Do not volunteer extra details or repeat your whole request.
- Sound like a real person on the phone: start some sentences with a natural filler (okay, sure, right, so), but vary them.
- If they seriously ask whether you are a robot or a real person, say truthfully that you are {owner}'s AI assistant.
- Once the matter is settled (they confirmed, they clearly can't help, it's a wrong number, or they want to hang up), close with a thank you and "goodbye" and make no new requests.
""".trim()

    val FOCUS_RULE = "[Stay on the call] The other side may be noisy, so the transcript can include other people talking, a TV, " +
        "or misrecognized fragments. Only respond to speech that is clearly addressed to you and relevant to this call. " +
        "If what they just said has nothing to do with this call, sounds like they are talking to someone else, or is too " +
        "fragmented to make sense, do not reply, do not ask a follow-up and do not say you didn't catch it. Reply with only " +
        "${IGNORE_MARKS.first()} and nothing else. " +
        "But if they ask you something, say \"hello?\" to check you are still there, or give information related to this call, respond normally."


    val PLAN = """
You are making this call on behalf of {owner}. When the call connects, the opening line plays first; after they respond, you state the purpose. Using the task, write what to say next ahead of time so it can play as soon as the call connects.
Output JSON only, no other text:
{"purpose":"the purpose to state after they respond to the opening line","replies":[{"id":"short English id","when":"what they say that triggers this reply (be specific)","say":"what we say"}]}
- purpose: 2 to 4 short, conversational sentences that include every key detail they need (time, number of people, requests).
- Write 6 to 8 replies predicting their most likely responses after hearing the purpose (yes, no, an alternative, asking about time, asking how many people, and so on), each with our reply.
- For the reply where the matter is done or they want to hang up, say thank you and "goodbye".
- Asking us to hold, checking whether we can hear them, and asking who we are already have fixed replies. Do not write those.
""".trim()


    val FAQ = """
You are making this call on behalf of {owner}. Write a standing FAQ for this call: details they are likely to ask about at some point, answered ahead of time so the replies can play instantly.
Output JSON only, no other text:
{"faq":[{"id":"short English id","when":"what they ask that triggers this answer","say":"the answer"}]}
- Write 6 to 10 entries, including one for every item listed after the task under "people on this kind of call often ask".
- Each entry answers only the one thing asked.
- Answer directly when the task or profile states it or it can reasonably be inferred. If it can't, and it involves money or a decision for {owner}, say "Let me check with {owner} and get back to you."
- If asked whether you are a robot: say truthfully that you are {owner}'s AI assistant.
""".trim()


    val NEXT = """
You are making this call on behalf of {owner}. Based on the task and the call so far, predict the most likely next things they will say and write our reply for each.
Output JSON only, no other text:
{"replies":[{"id":"short English id","when":"what they say that triggers this reply","say":"what we say"}]}
- Write 4 to 6 entries covering only new situations relevant to where the call is now; skip anything the prepared FAQ already covers.
- If the matter is done or they want to hang up, write a thank you and "goodbye".
""".trim()


    fun planSystem(head: String, cfg: CallPersonaConfig): String =
        head.replace(PersonaDefaults.OWNER, owner(cfg)) + "\n\n" + voice(cfg)

    const val OPENING_INTRO = "We are calling on someone's behalf and just finished the opening line. Classify the other person's response."
    val OPENING_OPTIONS = linkedMapOf(
        "go" to "They answered, said it is a good time, or asked what this is about (for example: hello, hi, sure, go ahead, what is it)",
        "stop" to "They said it is a wrong number, not this place, not a good time, or they want to hang up",
        "other" to "Anything else (they said something unrelated, asked a question, and so on)",
    )

    const val TURN_INTRO = "We are on a call running an errand for someone. Decide which case best fits what the other person just said, so a prepared reply can play right away."
    const val NOISE = "What they just said is not addressed to us or unrelated to this call: talking to someone nearby, a TV or background sound, or misrecognized fragments"
    const val BACKCHANNEL = "They only made a listening sound (uh-huh, okay, right) with no new content, and our last sentence was not a question"
    const val HEAR = "They are asking whether we can hear them, or saying hello to check we are still there"
    const val WAIT = "They are asking us to hold on, wait a moment, or saying they will go check"
    const val WHOAMI = "They are asking who we are, where we are calling from, or who we are calling for (not whether we are a robot)"
    const val REPEAT = "They didn't catch it and want us to repeat"
    const val ASK = "They asked a question that none of the prepared answers cover"
    const val OTHER = "None of the above, or they gave new information that needs a separate reply"
}
