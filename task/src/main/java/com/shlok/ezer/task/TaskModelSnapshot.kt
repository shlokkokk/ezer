package com.shlok.ezer.task

import com.shlok.ezer.core.engine.agent.model.RetryingChatModel
import com.shlok.ezer.core.engine.model.ModelSession
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.effectiveRoles
import com.shlok.ezer.settings.lightFallbackChain
import com.shlok.ezer.settings.mainFallbackChain
import com.shlok.ezer.settings.mainProviderId
import com.shlok.ezer.settings.primaryModelFor
import com.shlok.ezer.settings.untestedMainProvider
import com.shlok.ezer.settings.usableMainChoice
import com.shlok.ezer.settings.visionFallbackChain

data class TaskModelSnapshot(
    val main: ChatModel?,
    val light: ChatModel?,
    val vision: ChatModel?,
    val mainFallbacks: List<ChatModel> = emptyList(),
    val lightFallbacks: List<ChatModel> = emptyList(),
    val visionFallbacks: List<ChatModel> = emptyList(),
    val retestProvider: Provider? = null,
    val routeLightSeparately: Boolean = true,
    val conversationChoice: ModelChoice? = null,
) {
    
    val oneShotMain: ChatModel? get() = main?.let { RetryingChatModel(listOf(it) + mainFallbacks) }
    val oneShotLight: ChatModel? get() = light?.let { RetryingChatModel(listOf(it) + lightFallbacks) }

    companion object {
        
        fun capture(
            store: ProviderStore,
            session: ModelSession,
            mainOverride: ModelChoice? = null,
            mainEffort: String? = null,
        ): TaskModelSnapshot =
            synchronized(store) {
                val choices = store.effectiveRoles(mainOverride, mainEffort)
                val mainFallbacks = store.mainFallbackChain(session, mainOverride, mainEffort)
                TaskModelSnapshot(
                    main = store.primaryModelFor(ModelRole.Main, session, mainOverride, mainEffort),
                    light = store.primaryModelFor(ModelRole.Light, session, mainOverride, mainEffort),
                    vision = store.primaryModelFor(ModelRole.Vision, session, mainOverride, mainEffort),
                    mainFallbacks = mainFallbacks.toList(),
                    lightFallbacks = store.lightFallbackChain(session, mainOverride, mainEffort).toList(),
                    visionFallbacks = store.visionFallbackChain(session, mainOverride, mainEffort).toList(),
                    retestProvider = store.untestedMainProvider(mainOverride),
                    routeLightSeparately = !choices.sameModel(ModelRole.Main, ModelRole.Light),
                    conversationChoice = store.usableMainChoice(mainOverride),
                )
            }
    }
}
