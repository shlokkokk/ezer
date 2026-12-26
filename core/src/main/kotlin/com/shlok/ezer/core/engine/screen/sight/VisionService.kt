package com.shlok.ezer.core.engine.screen.sight

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.screen.vision.ImageOps

/** Asks the first model of [chain] that can answer about pictures. [onModelSwitch] hears from which to which it went, and why. */
class VisionService(val chain: List<ChatModel>, val ops: ImageOps, private val onModelSwitch: (ChatModel, ChatModel, ModelError) -> Unit = { _, _, _ -> }) {
    constructor(model: ChatModel, ops: ImageOps, fallbacks: List<ChatModel> = emptyList(), onModelSwitch: (ChatModel, ChatModel, ModelError) -> Unit = { _, _, _ -> }) :
        this(listOf(model) + fallbacks, ops, onModelSwitch)

    init {
        require(chain.isNotEmpty()) { "no vision model" }
    }

    /** [groundingVerified]: the model that answered is known to mark places well. */
    class Answer(val text: String, val groundingVerified: Boolean)

    val groundingVerified: Boolean get() = chain.all { it.capabilities.groundingVerified }

    suspend fun ask(system: String, text: String, images: List<ByteArray>): String = askWithGrounding(system, text, images).text

    suspend fun askWithGrounding(system: String, text: String, images: List<ByteArray>): Answer {
        val question = listOf(Message(Role.User, listOf(Part.Text(text)) + images.map { ModelImage.part(it, ops) }, Author.Ezer))
        for ((i, model) in chain.withIndex()) {
            try {
                val answer = model.complete(system, question, emptyList()).parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim()
                if (answer.isEmpty()) throw ModelError.BadResponse("The vision model returned no answer")
                return Answer(answer, model.capabilities.groundingVerified)
            } catch (e: ModelError) {
                onModelSwitch(model, chain.getOrNull(i + 1) ?: throw e, e)
            }
        }
        error("the last model answers or fails")
    }
}
