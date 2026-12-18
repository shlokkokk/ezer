package com.shlok.ezer.core.cap.web

import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.screen.uistate.tools.ScreenTool
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ToolContext

internal interface WebTool : AgentTool {
    override val capability: String get() = WEB
    override fun available(ctx: ToolContext) = ctx.web != null
}

const val WEB = "web"

private val KEYS = setOf(66, 160, 67, 112, 61, 19, 20, 21, 22, 92, 93)
private const val KEYS_HINT = "on a web page only Enter, Backspace, Delete, Tab, arrow and page keys are allowed"

internal val WEB_FAMILY = ScreenFamily(
    WEB, snapshotPrefix = "w", placeKey = ScreenFamily.SITE_PLACE, keys = KEYS, keysHint = KEYS_HINT,
    ownPrompts = setOf("observe", "back"), emptyHint = "empty_page",
)

internal object WebGroup {
    val tools: List<AgentTool> = ScreenTool.of(WEB_FAMILY) + listOf(
        Navigate, ReadPage, EvaluateJs, RunSiteCommand, Tabs, Downloads, Upload, SiteMode, WebScriptTool, Interact, Capture, WebWaitFor, KeepOpen,
    )
}
