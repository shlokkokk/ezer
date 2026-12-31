package com.shlok.ezer.frontdesk

import android.content.Context
import com.shlok.ezer.core.engine.agent.model.RetryingChatModel
import com.shlok.ezer.core.engine.model.ModelSession
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.effectiveRoles
import com.shlok.ezer.settings.fallbackChain
import com.shlok.ezer.settings.modelForRoleConfig
import com.shlok.ezer.settings.primaryModelFor
import com.shlok.ezer.voice.model.ThinkModel
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceSelections

fun deskModel(
    context: Context,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val selections = VoiceModelEnvironment.get(context).catalog.state.value.selections
    val store = ProviderStore.get(context)
    return resolveDeskModel(store, selections, session, mainOverride, mainEffort, effortCap)
}

val phoneEffortCap: (String?) -> String? = { effort -> if (effort in FAST_EFFORTS) effort else "low" }

private val FAST_EFFORTS = setOf("none", "minimal", "low")

internal fun resolveDeskModel(
    store: ProviderStore,
    selections: VoiceSelections,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val models = resolveDeskModelList(store, selections, session, mainOverride, mainEffort, effortCap)
    return if (models.isEmpty()) null else RetryingChatModel(models)
}

internal fun resolveDeskModelList(
    store: ProviderStore,
    selections: VoiceSelections,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): List<ChatModel> {
    val useChain = selections.thinkUseFallbackChain
    val ownEffort = store.effectiveRoles(effortCap = effortCap).reasoningEffort(ModelRole.Main)
    return when (selections.think) {
        ThinkModel.Own -> {
            val primaryId = selections.thinkOwnConfigId ?: return emptyList()
            val primary = store.modelForRoleConfig(ModelRole.Main, primaryId, session, ownEffort) ?: return emptyList()
            if (!useChain) return listOf(primary)
            val backups = selections.thinkOwnFallbacks
                .asSequence()
                .filter { it != primaryId }
                .distinct()
                .mapNotNull { store.modelForRoleConfig(ModelRole.Main, it, session, ownEffort) }
                .toList()
            listOf(primary) + backups
        }
        ThinkModel.Main -> {
            val primary = store.primaryModelFor(ModelRole.Main, session, mainOverride, mainEffort, effortCap) ?: return emptyList()
            if (!useChain) return listOf(primary)
            listOf(primary) + store.fallbackChain(ModelRole.Main, session, mainOverride, mainEffort, effortCap)
        }
        ThinkModel.Light -> {
            val light = store.primaryModelFor(ModelRole.Light, session, mainOverride, mainEffort, effortCap)
            if (light != null) {
                if (!useChain) return listOf(light)
                listOf(light) + store.fallbackChain(ModelRole.Light, session, mainOverride, mainEffort, effortCap)
            } else {
                val main = store.primaryModelFor(ModelRole.Main, session, mainOverride, mainEffort, effortCap) ?: return emptyList()
                if (!useChain) return listOf(main)
                listOf(main) + store.fallbackChain(ModelRole.Main, session, mainOverride, mainEffort, effortCap)
            }
        }
    }
}
