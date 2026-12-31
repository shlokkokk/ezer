package com.shlok.ezer.frontdesk

import android.content.Context
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.chat.ConversationTitler
import com.shlok.ezer.core.engine.assembly.DeskToolIndex
import com.shlok.ezer.core.engine.frontdesk.DeskBackground
import com.shlok.ezer.core.engine.frontdesk.DeskBrain
import com.shlok.ezer.core.engine.frontdesk.DeskPrompt
import com.shlok.ezer.core.engine.frontdesk.DeskToolSet
import com.shlok.ezer.core.engine.frontdesk.DeskTools
import com.shlok.ezer.core.engine.frontdesk.LlmBrain
import com.shlok.ezer.core.engine.model.ModelSession
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.settings.PersonaStore
import com.shlok.ezer.task.TaskEnvironment
import kotlinx.coroutines.withContext

fun textDeskBrain(
    app: Context, background: (String) -> DeskBackground, conversationId: String, mainOverride: ModelChoice?, via: String? = null,
): DeskBrain? {
    val session = ModelSession.of(conversationId)
    val model = deskModel(app, session, mainOverride, ConversationStore.shared(app).runReasoningEffort(conversationId)) ?: return null
    return LlmBrain(
        model,
        DeskPrompt.user(spoken = false, persona = deskPersona(app, PersonaStore.of(app)), toolIndex = DeskToolIndex.text, via = via),
        DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec),
        background = background(conversationId),
        log = { EzerLog.w("EzerDesk", it) },
        judge = TaskEnvironment.of(app).modelSnapshot(app, session, mainOverride).oneShotLight ?: model,
    )
}

suspend fun titleDeskConversation(app: Context, conversationId: String, first: String) {
    val conversations = ConversationStore.shared(app)
    withContext(conversations.meter(conversationId)) {
        ConversationTitler.ensure(conversations, conversationId, first, {
            val models = TaskEnvironment.of(app).modelSnapshot(session = ModelSession.of(conversationId), context = app,
                mainOverride = conversations.settings(conversationId).main)
            listOfNotNull(models.oneShotLight, models.oneShotMain)
        }, language = AppLanguage.resolvedTag(app))
    }
}
