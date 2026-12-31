package com.shlok.ezer.core.engine.agent.loop

/** Ways to need fewer or shorter turns. Each can be turned on by itself, to measure what it brings. */
data class SpeedFlags(
    val inlineScreen: Boolean = false, val batchSteps: Boolean = false, val replay: Boolean = false, val deepLinks: Boolean = false,
    val lightSteps: Boolean = false, val adaptiveVision: Boolean = false, val tablesAtBirth: Boolean = false,
) {
    /** For records, and what [parse] reads. */
    fun describe(): String = NAMES.filter { it.value(this) }.keys.sorted().joinToString(",").ifEmpty { NONE }

    companion object {
        private const val NONE = "none"
        val OFF = SpeedFlags()
        private val NAMES = mapOf<String, (SpeedFlags) -> Boolean>(
            "inlineScreen" to { it.inlineScreen }, "batchSteps" to { it.batchSteps }, "replay" to { it.replay }, "deepLinks" to { it.deepLinks },
            "lightSteps" to { it.lightSteps }, "adaptiveVision" to { it.adaptiveVision }, "tablesAtBirth" to { it.tablesAtBirth },
        )

        /** Gone, but still in old records. */
        private val FORMER = setOf("cacheFriendlyPrune", "parallelTasks", "structuredCompaction")

        /** `replay,lightSteps=off`: a name alone is on, and the last word on a name counts. */
        fun parse(spec: String): SpeedFlags {
            if (spec.trim() == NONE) return OFF
            val on = HashMap<String, Boolean>()
            for (item in spec.split(',').map(String::trim).filter(String::isNotEmpty)) {
                val name = item.substringBefore('=').trim()
                if (name in FORMER) continue
                require(name in NAMES) { "unknown speed flag: $name" }
                on[name] = when (val v = item.substringAfter('=', "on").trim()) {
                    "on" -> true
                    "off" -> false
                    else -> throw IllegalArgumentException("speed flag $name must be on or off, got $v")
                }
            }
            fun has(name: String) = on[name] == true
            return SpeedFlags(has("inlineScreen"), has("batchSteps"), has("replay"), has("deepLinks"), has("lightSteps"), has("adaptiveVision"), has("tablesAtBirth"))
        }
    }
}
