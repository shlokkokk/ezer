package com.shlok.ezer.core.engine.agent

/**
 * Runtime feature flags for the agent loop.
 * All active flags default to false and accept "on" / "off" in spec parsing.
 */
data class SpeedFlags(
    val inlineScreen: Boolean = false,
    val batchSteps: Boolean = false,
    val replay: Boolean = false,
    val deepLinks: Boolean = false,
    val lightSteps: Boolean = false,
    val adaptiveVision: Boolean = false,
    val tablesAtBirth: Boolean = false,
) {
    companion object {
        val ACTIVE: Set<String> = setOf(
            "inlineScreen",
            "batchSteps",
            "replay",
            "deepLinks",
            "lightSteps",
            "adaptiveVision",
            "tablesAtBirth",
        )

        val RETIRED: Set<String> = setOf(
            "cacheFriendlyPrune",
            "parallelTasks",
            "structuredCompaction",
        )

        fun parse(spec: String?, base: SpeedFlags = SpeedFlags()): SpeedFlags {
            if (spec.isNullOrBlank()) return base
            var out = base
            for (raw in spec.split(',', ';', '\n')) {
                val entry = raw.trim()
                if (entry.isEmpty()) continue
                val eq = entry.indexOf('=')
                if (eq <= 0) continue
                val key = entry.substring(0, eq).trim()
                val value = entry.substring(eq + 1).trim().lowercase()
                if (key in RETIRED) continue
                val enabled = when (value) {
                    "on" -> true
                    "off" -> false
                    else -> continue
                }
                out = when (key) {
                    "inlineScreen" -> out.copy(inlineScreen = enabled)
                    "batchSteps" -> out.copy(batchSteps = enabled)
                    "replay" -> out.copy(replay = enabled)
                    "deepLinks" -> out.copy(deepLinks = enabled)
                    "lightSteps" -> out.copy(lightSteps = enabled)
                    "adaptiveVision" -> out.copy(adaptiveVision = enabled)
                    "tablesAtBirth" -> out.copy(tablesAtBirth = enabled)
                    else -> out
                }
            }
            return out
        }
    }
}
