package com.shlok.ezer.core.action

enum class Frames { Caller, WhenChanged, None }

enum class RefusalStyle { Model, Script, Code }

data class OriginPolicy(
    val source: String,
    
    val usesGrant: Boolean,
    
    val judgeWithoutGate: Boolean,
    
    val refuseUnresolved: Boolean,
    
    val gatedByCaller: Boolean,
    
    val isolatedReads: Boolean,
    
    val actionCapMs: Long,
    
    val finishOnceStarted: Boolean = false,
    val frames: Frames,
    
    val routeTargets: Boolean,
    
    val recordsRefusal: Boolean,
    val refusals: RefusalStyle,
)

sealed interface Origin {
    val step: Int
    val policy: OriginPolicy

    
    data class Model(override val step: Int) : Origin {
        override val policy get() = MODEL
    }

    
    data class Batch(override val step: Int) : Origin {
        override val policy get() = BATCH
    }

    
    data class Script(override val step: Int) : Origin {
        override val policy get() = SCRIPT
    }

    
    data object Replay : Origin {
        override val step = 0
        override val policy get() = REPLAY
    }

    
    data class McpTool(override val step: Int) : Origin {
        override val policy get() = MCP_TOOL
    }

    companion object {
        
        const val SCRIPT_ACTION_CAP_MS = 40_000L
        
        const val ACTION_CAP_MS = 11 * 60_000L

        private val MODEL = OriginPolicy(
            "model", usesGrant = true, judgeWithoutGate = false, refuseUnresolved = false,
            gatedByCaller = false, isolatedReads = false, actionCapMs = ACTION_CAP_MS, frames = Frames.Caller, routeTargets = true,
            recordsRefusal = true, refusals = RefusalStyle.Model,
        )
        private val BATCH = OriginPolicy(
            "batch", usesGrant = false, judgeWithoutGate = true, refuseUnresolved = true,
            gatedByCaller = false, isolatedReads = false, actionCapMs = ACTION_CAP_MS, frames = Frames.WhenChanged, routeTargets = true,
            recordsRefusal = false, refusals = RefusalStyle.Code,
        )
        private val SCRIPT = OriginPolicy(
            "script", usesGrant = false, judgeWithoutGate = true, refuseUnresolved = true,
            gatedByCaller = false, isolatedReads = true, actionCapMs = SCRIPT_ACTION_CAP_MS, finishOnceStarted = true, frames = Frames.WhenChanged, routeTargets = false,
            recordsRefusal = false, refusals = RefusalStyle.Script,
        )
        private val REPLAY = OriginPolicy(
            "replay", usesGrant = false, judgeWithoutGate = false, refuseUnresolved = true,
            gatedByCaller = true, isolatedReads = false, actionCapMs = ACTION_CAP_MS, frames = Frames.None, routeTargets = true,
            recordsRefusal = false, refusals = RefusalStyle.Code,
        )
        private val MCP_TOOL = OriginPolicy(
            "mcp_tool", usesGrant = false, judgeWithoutGate = true, refuseUnresolved = true,
            gatedByCaller = false, isolatedReads = false, actionCapMs = ACTION_CAP_MS, frames = Frames.None, routeTargets = false,
            recordsRefusal = true, refusals = RefusalStyle.Code,
        )
    }
}
