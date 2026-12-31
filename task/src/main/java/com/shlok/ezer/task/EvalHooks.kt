package com.shlok.ezer.task

import androidx.webkit.WebViewAssetLoader
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.engine.phone.OperatingPace

class EvalHooks {
    
    @Volatile var autoAnswer: ((prompt: String, options: List<String>?) -> String?)? = null

    
    @Volatile var onTakeover: String = "cancel"

    
    @Volatile var maxSteps: Int? = null

    
    @Volatile var skipReplay: Boolean = false

    
    @Volatile var autoDecideConfirmation: ((ConfirmationRequest) -> Boolean)? = null

    
    @Volatile var learnSkills: Boolean? = null

    
    @Volatile var rememberMemory: Boolean? = null

    
    @Volatile var operatingPace: OperatingPace? = null

    
    @Volatile var webAssetLoaders: List<WebViewAssetLoader> = emptyList()

    fun reset() {
        webAssetLoaders = emptyList()
        operatingPace = null
        learnSkills = null
        rememberMemory = null
        autoAnswer = null
        onTakeover = "cancel"
        maxSteps = null
        skipReplay = false
        autoDecideConfirmation = null
    }

    internal fun answerFor(state: TaskState): String? {
        val s = state as? TaskState.WaitingInput ?: return null
        return autoAnswer?.invoke(s.prompt, s.options)?.trim()?.takeIf { it.isNotEmpty() }
    }

    internal fun decisionFor(state: TaskState): Boolean? {
        val s = state as? TaskState.WaitingConfirmation ?: return null
        return autoDecideConfirmation?.invoke(s.request)
    }
}
