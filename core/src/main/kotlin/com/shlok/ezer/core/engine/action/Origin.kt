package com.shlok.ezer.core.engine.action

import com.shlok.ezer.core.export.ExportWarning.Code

/** Who wants a step made, and in which step of the task. */
sealed interface Origin {
    val step: Int

    /** The model, with a call of its own. Only here the user can be asked. */
    data class Model(override val step: Int) : Origin

    /** One of several steps the model gave in one call. */
    data class Batch(override val step: Int) : Origin

    /** A script the model wrote, while it runs. */
    data class Script(override val step: Int) : Origin

    /** A route that was learned earlier, played again before the model has said anything. */
    data object Replay : Origin { override val step get() = 0 }

    /** Another program, through the server on this phone. */
    data class McpTool(override val step: Int) : Origin
}

/** Which pictures of a step are kept. */
internal enum class KeepPictures {
    /** All, and the caller saves them itself, since the model sees them too. */
    ByCaller,
    WhenChanged,
    None,
}

/** In which words a refusal is told. */
internal enum class Tongue {
    /** What to do instead, in whole sentences. */
    Model,
    /** One short sentence, for the author of a script. */
    Script,
    /** Only the code. */
    Code,
}

/** What differs by who makes the call. Nothing in here makes a decision freer. */
internal class CallerRules(
    val source: String,
    /** The user can be asked, and a yes given earlier counts. */
    val asks: Boolean = false,
    /** Buttons are judged also in a task that has nobody to ask. */
    val alwaysJudges: Boolean = false,
    /** A spot nobody can name is refused, not only noted. */
    val namedSpotsOnly: Boolean = true,
    /** Brings the right app to the front by itself. */
    val ownsReady: Boolean = false,
    /** Reads the same page again and again on purpose, so its reads are counted apart. */
    val polls: Boolean = false,
    val limitMs: Long = LONG_MS,
    /** Once started, a step is finished also after Stop, so that no finger stays on the screen. */
    val finishes: Boolean = false,
    val pictures: KeepPictures = KeepPictures.WhenChanged,
    /** Steps are noted so that a route can be learned from them. */
    val teaches: Boolean = false,
    /** A refused step gets a line of its own in the record. */
    val recordsRefusals: Boolean = false,
    val tongue: Tongue = Tongue.Code,
) {
    companion object {
        /** Longer than any question to the user stays open. */
        private const val LONG_MS = 11 * 60_000L
        private const val SCRIPT_MS = 40_000L

        private val MODEL = CallerRules("model", asks = true, namedSpotsOnly = false, pictures = KeepPictures.ByCaller, teaches = true,
            recordsRefusals = true, tongue = Tongue.Model)
        private val BATCH = CallerRules("batch", alwaysJudges = true, teaches = true)
        private val SCRIPT = CallerRules("script", alwaysJudges = true, polls = true, limitMs = SCRIPT_MS, finishes = true, tongue = Tongue.Script)
        private val REPLAY = CallerRules("replay", ownsReady = true, pictures = KeepPictures.None, teaches = true)
        private val MCP_TOOL = CallerRules("mcp_tool", alwaysJudges = true, pictures = KeepPictures.None, recordsRefusals = true)

        fun of(origin: Origin): CallerRules = when (origin) {
            is Origin.Model -> MODEL
            is Origin.Batch -> BATCH
            is Origin.Script -> SCRIPT
            is Origin.Replay -> REPLAY
            is Origin.McpTool -> MCP_TOOL
        }
    }
}
