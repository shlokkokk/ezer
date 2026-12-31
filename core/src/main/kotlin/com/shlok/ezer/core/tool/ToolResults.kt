package com.shlok.ezer.core.tool

import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.prompt.Feedback
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun okObj(b: JsonObjectBuilder.() -> Unit) = buildJsonObject { put("ok", true); b() }
internal fun ok(b: JsonObjectBuilder.() -> Unit) = ToolExecution(okObj(b))

internal fun fail(error: String, message: String, recoverable: Boolean = true) = ToolExecution(buildJsonObject {
    put("ok", false); put("error", error); put("message", message); put("recoverable", recoverable)
})

internal fun refExpired(message: String, cause: String) =
    ToolExecution(JsonObject(fail("ref_expired", message).content + ("cause" to JsonPrimitive(cause))))

internal fun invalid(e: ArgError) = fail("invalid_arguments", e.message ?: "invalid arguments")

internal fun failCode(code: String) = fail(code, FAILURE_MESSAGES.getValue(code))

internal fun switchHint(pkg: String, byTarget: Boolean) =
    if (byTarget) Feedback.format("switch.by_target", "pkg" to pkg)
    else Feedback.format("switch.interruption", "pkg" to pkg)

internal val HINT_TAP_UNCHANGED: String get() = Feedback["tap_unchanged"]
internal val HINT_PROTECTED: String get() = Feedback["protected"]
internal val HINT_DISPLAY_CAPTURE: String get() = Feedback["display_capture_unavailable"]
internal val HINT_PAYMENT_TAKEOVER: String get() = Feedback["payment_takeover"]
internal val HINT_UNSUPPORTED_BROWSER: String get() = Feedback["unsupported_browser"]
internal val HINT_NOT_SETTLED: String get() = Feedback["not_settled"]

internal val CAPTURE_UNTRUSTED: String get() = Feedback["capture_untrusted"]
internal val NOTE_CHANGED_DURING_READ: String get() = Feedback["changed_during_read"]

internal val DOWNLOAD_NAMES_UNTRUSTED: String get() = Feedback["download_names_untrusted"]

internal val FAILURE_MESSAGES: Map<String, String> by lazy { Feedback.section("failure.") }
