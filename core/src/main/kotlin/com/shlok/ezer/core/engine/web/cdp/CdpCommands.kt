package com.shlok.ezer.core.engine.web.cdp

import com.shlok.ezer.core.engine.web.text
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A script of ours threw in the page. */
class CdpEvaluationException(val details: JsonObject) : RuntimeException(errorText(details))

/** What a page script says went wrong, with the most telling part first. */
internal fun errorText(details: JsonObject): String =
    (details["exception"] as? JsonObject)?.let { it.text("description") ?: it.text("value") } ?: details.text("text") ?: "script failed"

suspend fun CdpSession.evaluate(
    expression: String, sessionId: String? = null, awaitPromise: Boolean = true, returnByValue: Boolean = true, timeoutMs: Long = CdpSession.DEFAULT_TIMEOUT_MS,
): JsonObject {
    val answer = send("Runtime.evaluate", buildJsonObject { put("expression", expression); put("awaitPromise", awaitPromise); put("returnByValue", returnByValue) }, sessionId, timeoutMs)
    (answer["exceptionDetails"] as? JsonObject)?.let { throw CdpEvaluationException(it) }
    return answer["result"] as? JsonObject ?: JsonObject(emptyMap())
}

/** One raw mouse event, for what is no gesture. */
suspend fun CdpSession.dispatchMouseEvent(type: String, x: Double, y: Double, button: String = "none", clickCount: Int = 0) {
    send("Input.dispatchMouseEvent", buildJsonObject {
        put("type", type); put("x", x * inputScale); put("y", y * inputScale); put("button", button); put("clickCount", clickCount)
    })
}

/** Whether a `Page.frameNavigated` event means that the page itself is gone, and not a frame in it. */
fun mainFrameNavigated(params: JsonObject, mainFrameId: String?): Boolean {
    val frame = params["frame"] as? JsonObject ?: return false
    return frame.text("parentId") == null && mainFrameId != null && frame.text("id") == mainFrameId
}
