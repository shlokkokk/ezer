package com.shlok.ezer.core.engine.self

import com.shlok.ezer.core.self.SelfResult
import com.shlok.ezer.core.self.SelfStatus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** What the model reads about the state of Ezer. Something that is not known is left out, and there is nothing secret in it. */
internal fun SelfStatus.words(): JsonObject = buildJsonObject {
    putJsonObject("app") { put("version", appVersion); put("build", appBuild); put("beta", beta); put("sdk", sdk) }
    putJsonObject("self") { put("foreground", foreground) }
    putJsonObject("model") { mainModel?.let { put("main", it) }; put("configured", mainModel != null) }
    putJsonObject("phone") {
        put("accessibility", accessibility); put("builtinShell", builtinShell); put("notifications", notificationsAllowed)
        batteryUnrestricted?.let { put("batteryUnrestricted", it) }
    }
    putJsonObject("web") {
        put("browser", browserAvailable); put("webSearch", webSearchConfigured)
        userPageHost?.let { putJsonObject("userPage") { put("host", it); put("title", userPageTitle.orEmpty()) } }
        put("keptPages", keptPages)
    }
    putJsonObject("sandbox") { put("status", sandbox) }
    putJsonObject("mcp") { put("inbound", mcpInbound); putJsonArray("servers") { mcpServers.forEach { add(JsonPrimitive(it)) } } }
    putJsonObject("relay") { put("enabled", relayEnabled) }
    putJsonObject("tasks") { taskState?.let { put("thisConversation", it) }; taskStep?.let { put("step", it) }; put("otherConversations", otherRuns) }
    putJsonObject("plans") { put("thisConversation", plans) }
    updateVersion?.let { putJsonObject("update") { put("available", it) } }
}

/** Only what happened is named. */
internal fun SelfResult.words(): JsonObject = buildJsonObject {
    put("ok", ok)
    for ((name, done) in listOf("opened" to opened, "requested" to requested, "notified" to notified)) if (done) put(name, true)
    put("foreground", foreground)
    reason?.let { put("reason", it) }
}
