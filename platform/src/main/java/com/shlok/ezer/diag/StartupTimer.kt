package com.shlok.ezer.diag

class StartupTimer(private val nanoTime: () -> Long = System::nanoTime) {
    private val began = nanoTime()
    private val steps = mutableListOf<StartupReport.Step>()

    
    fun <T> step(name: String, block: () -> T): T {
        val start = nanoTime()
        try {
            return traceSection("Ezer:$name", block)
        } finally {
            steps += StartupReport.Step(name, (nanoTime() - start) / 1_000_000)
        }
    }

    
    fun finish(sinceProcessStartMs: Long? = null): StartupReport =
        StartupReport((nanoTime() - began) / 1_000_000, sinceProcessStartMs, steps.toList())
}

data class StartupReport(val onCreateMs: Long, val sinceProcessStartMs: Long?, val steps: List<Step>) {
    data class Step(val name: String, val ms: Long)

    
    fun slowest(n: Int = SLOWEST): List<Step> = steps.sortedByDescending { it.ms }.take(n)

    
    fun summary(): String = "cold start: onCreate ${onCreateMs} ms" +
        (sinceProcessStartMs?.let { ", since process start $it ms" } ?: "") +
        "; slowest: " + slowest().joinToString { "${it.name} ${it.ms} ms" }

    companion object {
        const val SLOWEST = 5

        
        @Volatile var last: StartupReport? = null
    }
}
