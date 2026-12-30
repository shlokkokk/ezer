package com.shlok.ezer.core.screen.uistate

import com.shlok.ezer.core.engine.run.SKIPPED_FOR_NEW_MESSAGE
import com.shlok.ezer.core.tool.FAILURE_MESSAGES
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.fail
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val PAGE_LIMIT = "page_limit"

internal sealed class DwellStop(message: String) : Exception(message) {
    abstract val code: String
    
    open val detail: String? get() = null
}

internal class PageLimitReached(val site: String, val pages: Int, val cap: Int, val scope: Scope) :
    DwellStop("Ezer reached its per-task ${scope.label} budget for $site ($pages/$cap).") {
    enum class Scope(val wireName: String, val label: String) {
        APP_SCREENS("app_screens", "app screen"),
        WEB_PAGES("web_pages", "web page"),
    }

    override val code get() = PAGE_LIMIT
    override val detail get() = message
}

internal class DwellInterrupted : DwellStop("The pause before this action was cut short by a new message from the user.") {
    override val code get() = SKIPPED_FOR_NEW_MESSAGE
}

internal fun dwellStopped(e: DwellStop): ToolExecution {
    val failure = fail(e.code, listOfNotNull(FAILURE_MESSAGES.getValue(e.code), e.detail).joinToString(" "))
    if (e !is PageLimitReached) return failure
    val budget = buildJsonObject {
        put("scope", e.scope.wireName)
        put("target", e.site)
        put("used", e.pages)
        put("limit", e.cap)
    }
    return failure.with(content = JsonObject(failure.content + ("navigationBudget" to budget)))
}
