package com.shlok.ezer.core.self

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

interface SelfPort {
    
    suspend fun status(): SelfStatus

    
    suspend fun openScreen(screen: SelfScreen, note: String? = null): SelfResult

    
    suspend fun openFile(path: String, name: String? = null): SelfResult

    
    suspend fun notify(title: String, body: String, screen: SelfScreen? = null): SelfResult

    
    suspend fun copy(text: String): Boolean

    
    suspend fun browserState(): SelfBrowserState = SelfBrowserState()

    
    suspend fun openInBrowser(url: String, show: Boolean, reason: String?): SelfResult =
        SelfResult(ok = false, reason = "not_supported")

    
    suspend fun searchInBrowser(query: String, show: Boolean): SelfResult =
        SelfResult(ok = false, reason = "not_supported")

    
    suspend fun sites(): List<SelfSite> = emptyList()

    
    suspend fun loginSite(host: String): SelfResult = SelfResult(ok = false, reason = "not_supported")

    
    suspend fun confirmLogin(): SelfResult = SelfResult(ok = false, reason = "not_supported")

    
    suspend fun favorites(op: String, host: String?): List<SelfFavorite> = emptyList()
}

data class SelfBrowserState(
    val pageOpen: Boolean = false,
    val host: String? = null,
    val title: String? = null,
    val url: String? = null,
    
    val loaned: Boolean = false,
    
    val multiTab: Boolean = false,
)

data class SelfSite(val host: String, val loggedIn: Boolean, val challenged: Boolean = false)

data class SelfFavorite(val host: String, val loggedIn: Boolean)

enum class SelfScreen(val wire: String) {
    Chat("chat"),
    Settings("settings"),
    Memory("memory"),
    Plans("plans"),
    Browser("browser"),
    Models("models"),
    Usage("usage"),
    About("about"),
    ;

    companion object {
        fun of(wire: String?): SelfScreen? = entries.firstOrNull { it.wire == wire }
    }
}

data class SelfResult(
    val ok: Boolean,
    val opened: Boolean = false,
    
    val requested: Boolean = false,
    
    val notified: Boolean = false,
    val foreground: Boolean = false,
    val reason: String? = null,
)

fun SelfResult.toJson(): JsonObject = buildJsonObject {
    put("ok", ok)
    if (opened) put("opened", true)
    if (requested) put("requested", true)
    if (notified) put("notified", true)
    put("foreground", foreground)
    reason?.let { put("reason", it) }
}

data class SelfStatus(
    val appVersion: String = "",
    val appBuild: String = "",
    val beta: Boolean = false,
    val sdk: Int = 0,
    val foreground: Boolean = false,
    val mainModel: String? = null,
    val accessibility: String = "",
    val builtinShell: String = "",
    val notificationsAllowed: Boolean = false,
    val batteryUnrestricted: Boolean? = null,
    val browserAvailable: Boolean = false,
    val webSearchConfigured: Boolean = false,
    
    val userPageHost: String? = null,
    val userPageTitle: String? = null,
    val keptPages: Int = 0,
    
    val taskState: String? = null,
    val taskStep: Int? = null,
    
    val otherRuns: Int = 0,
    
    val plans: Int = 0,
    
    val updateVersion: String? = null,
    val sandbox: String = "",
    val mcpInbound: Boolean = false,
    
    val mcpServers: List<String> = emptyList(),
    val relayEnabled: Boolean = false,
)

fun SelfStatus.toJson(): JsonObject = buildJsonObject {
    putJsonObject("app") {
        put("version", appVersion)
        put("build", appBuild)
        put("beta", beta)
        put("sdk", sdk)
    }
    putJsonObject("self") {
        put("foreground", foreground)
    }
    putJsonObject("model") {
        mainModel?.let { put("main", it) }
        put("configured", mainModel != null)
    }
    putJsonObject("phone") {
        put("accessibility", accessibility)
        put("builtinShell", builtinShell)
        put("notifications", notificationsAllowed)
        batteryUnrestricted?.let { put("batteryUnrestricted", it) }
    }
    putJsonObject("web") {
        put("browser", browserAvailable)
        put("webSearch", webSearchConfigured)
        userPageHost?.let {
            putJsonObject("userPage") {
                put("host", it)
                put("title", userPageTitle.orEmpty())
            }
        }
        put("keptPages", keptPages)
    }
    putJsonObject("sandbox") { put("status", sandbox) }
    putJsonObject("mcp") {
        put("inbound", mcpInbound)
        putJsonArray("servers") { mcpServers.forEach { add(JsonPrimitive(it)) } }
    }
    putJsonObject("relay") { put("enabled", relayEnabled) }
    putJsonObject("tasks") {
        taskState?.let { put("thisConversation", it) }
        taskStep?.let { put("step", it) }
        put("otherConversations", otherRuns)
    }
    putJsonObject("plans") { put("thisConversation", plans) }
    updateVersion?.let { putJsonObject("update") { put("available", it) } }
}
