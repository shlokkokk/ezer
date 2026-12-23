package com.shlok.ezer.frontdesk

import com.shlok.ezer.EzerApp
import com.shlok.ezer.chat.ConversationTitler
import com.shlok.ezer.core.assembly.DeskToolIndex
import com.shlok.ezer.core.frontdesk.DeskBrain
import com.shlok.ezer.core.frontdesk.DeskPrompt
import com.shlok.ezer.core.frontdesk.DeskToolSet
import com.shlok.ezer.core.frontdesk.DeskTools
import com.shlok.ezer.core.frontdesk.LlmBrain
import com.shlok.ezer.core.model.ModelSession
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.settings.ModelChoice
import kotlinx.coroutines.withContext

fun textDeskBrain(app: EzerApp, conversationId: String, mainOverride: ModelChoice?, via: String? = null): DeskBrain? {
    val session = ModelSession.of(conversationId)
    val model = deskModel(app, session, mainOverride, app.conversations.runReasoningEffort(conversationId)) ?: return null
    return LlmBrain(
        model,
        DeskPrompt.user(spoken = false, persona = deskPersona(app, app.personas), toolIndex = DeskToolIndex.text, via = via),
        DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec),
        background = app.desks.background(conversationId),
        log = { EzerLog.w("EzerDesk", it) },
        judge = app.tasks.modelSnapshot(app, session, mainOverride).oneShotLight ?: model,
    )
}

suspend fun titleDeskConversation(app: EzerApp, conversationId: String, first: String) {
    val conversations = app.conversations
    withContext(conversations.meter(conversationId)) {
        ConversationTitler.ensure(conversations, conversationId, first, {
            val models = app.tasks.modelSnapshot(session = ModelSession.of(conversationId), context = app,
                mainOverride = conversations.settings(conversationId).main)
            listOfNotNull(models.oneShotLight, models.oneShotMain)
        }, language = AppLanguage.resolved(app).tag)
    }
}
