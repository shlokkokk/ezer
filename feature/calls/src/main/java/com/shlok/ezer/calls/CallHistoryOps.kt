package com.shlok.ezer.calls

import com.shlok.ezer.feature.calls.R
import com.shlok.ezer.contracts.ChannelTaskAccess
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.modelFor
import kotlinx.coroutines.CancellationException

suspend fun CallRuntime.setHistoryHandled(id: String, handled: Boolean): CallActionResult = onMain {
    historyResult(records.setHandled(id, handled), if (handled) CallMsg.HISTORY_MARKED_HANDLED() else CallMsg.HISTORY_MARKED_PENDING())
}

suspend fun CallRuntime.saveFollowUpDraft(id: String, text: String): CallActionResult = onMain {
    if (text.length > CallHistory.MAX_DRAFT_LENGTH) return@onMain fail(CallText.raw(app.getString(R.string.calls_draft_save_failed)))
    historyResult(records.saveFollowUpDraft(id, text), CallText.raw(app.getString(R.string.calls_draft_saved)))
}

suspend fun CallRuntime.deleteHistory(id: String): CallActionResult = onMain {
    historyResult(records.delete(id), CallMsg.HISTORY_DELETED())
}

suspend fun CallRuntime.clearHistory(): CallActionResult = onMain {
    historyResult(records.clear(), CallMsg.HISTORY_CLEARED())
}

internal fun CallRuntime.historyResult(result: CallHistory.Result, message: CallText): CallActionResult = when (result) {
    CallHistory.Result.SAVED -> ok(message)
    CallHistory.Result.NOT_FOUND -> fail(CallMsg.HISTORY_NOT_FOUND())
    CallHistory.Result.WRITE_FAILED -> fail(CallMsg.HISTORY_WRITE_FAILED())
}

suspend fun CallRuntime.retrySummary(id: String): CallActionResult {
    if (!settings.state.value.summaryEnabled) {
        return CallActionResult(false, CallText.raw(app.getString(R.string.calls_summary_cloud_consent)))
    }
    val record = records.state.value.firstOrNull { it.id == id }
        ?: return CallActionResult(false, CallMsg.HISTORY_MISSING())
    if (record.transcript.isEmpty()) return CallActionResult(false, CallMsg.SUMMARY_NO_TRANSCRIPT())
    return if (records.retryFailedSummary(id) { summarizeCall(id, it.transcript) }) CallActionResult(true, CallMsg.SUMMARY_UPDATED())
    else CallActionResult(false, CallText.raw(app.getString(R.string.calls_summary_failed)))
}

internal suspend fun CallRuntime.summarizeCall(id: String, transcript: List<CallTranscriptLine>): Boolean {
    val direction = records.state.value.firstOrNull { it.id == id }?.direction ?: CallDirection.INCOMING
    val summary = try {
        if (!settings.state.value.summaryEnabled) null
        else ProviderStore.get(app).modelFor(ModelRole.Main)?.let {
            CallSummaryGenerator.generate(
                it,
                transcript,
                direction,
                languageTag = callLanguageTag(),
            ) { settings.state.value.summaryEnabled }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
    return if (summary == null) {
        records.setSummary(id, null, SummaryStatus.FAILED)
        records.state.value.firstOrNull { it.id == id }?.let { notifications.updateCompletedSummary(id, it.number, it.direction, null, failed = true) }
        false
    } else {
        val saved = records.setSummary(id, summary, SummaryStatus.READY) == CallHistory.Result.SAVED
        if (saved) records.state.value.firstOrNull { it.id == id }?.let {
            notifications.updateCompletedSummary(id, it.number, it.direction, summary, failed = false)
            callSummaryText(app, summary)?.let { text ->
                ChannelTaskAccess.of(app).pushToOwnerChannel(app, "call-summary:$id",
                    "${callCompletedTitle(app, it.number, it.direction)}\n$text", null)
            }
        }
        saved
    }
}
