package com.shlok.ezer.miniapp

import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.PageCaller
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

class MiniAppTaskPort(
    private val base: MiniAppPort,
    private val nameOf: (String) -> String?,
    private val onMark: (MiniAppMark) -> Unit,
    private val bound: (String) -> String? = base::boundTo,
) : MiniAppPort by base {
    override fun boundTo(conversationId: String): String? = bound(conversationId)

    override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult =
        base.run(id, action, params, source, allowAsk, page).also { r ->
            if (r is ActionResult.Wrote) mark { MiniAppMark(id, nameOf(id)?.takeIf { it.isNotBlank() } ?: id, r.batch) }
        }

    override suspend fun save(req: SaveRequest): SaveOutcome =
        base.save(req).also { r ->
            if (r is SaveOutcome.Saved) mark { MiniAppMark(r.entry.id, r.entry.name) }
        }

    private inline fun mark(make: () -> MiniAppMark) {
        try {
            onMark(make())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EzerLog.w(TAG, "could not note a mini app result for the chat", e)
        }
    }

    private companion object {
        const val TAG = "MiniAppTaskPort"
    }
}
