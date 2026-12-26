package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.action.Origin

internal enum class KeepPictures { All, WhenChanged, None }

/** What differs by who makes the call. Nothing here makes a decision freer. */
internal class CallerRules(
    val source: String,
    val showsCards: Boolean = false,
    /** A spot without a name is refused instead of noted. */
    val namedSpotsOnly: Boolean = true,
    val short: Boolean = false,
    /** Once started, the step is finished also after Stop, so that no finger stays on the screen. */
    val finishes: Boolean = false,
    val recordsRefusals: Boolean = false,
    val pictures: KeepPictures = KeepPictures.None,
    /** Brings the right app in front by itself. */
    val ownsReady: Boolean = false,
    /** Reads the same page again and again on purpose. */
    val polls: Boolean = false,
) {
    companion object {
        private val MODEL = CallerRules("model", showsCards = true, namedSpotsOnly = false, recordsRefusals = true, pictures = KeepPictures.All)
        private val BATCH = CallerRules("batch", pictures = KeepPictures.WhenChanged)
        private val SCRIPT = CallerRules("script", short = true, finishes = true, pictures = KeepPictures.WhenChanged, polls = true)
        private val REPLAY = CallerRules("replay", ownsReady = true)
        private val MCP_TOOL = CallerRules("mcp_tool", recordsRefusals = true)

        fun of(origin: Origin): CallerRules = when (origin) {
            is Origin.Model -> MODEL
            is Origin.Batch -> BATCH
            is Origin.Script -> SCRIPT
            is Origin.Replay -> REPLAY
            is Origin.McpTool -> MCP_TOOL
        }
    }
}
