package com.shlok.ezer.capsule.region

import kotlinx.coroutines.Job

internal class RegionSession {
    private var job: Job? = null
    private var close: (() -> Unit)? = null

    
    fun begin(job: Job) {
        this.job = job
        close = null
    }

    
    fun attach(close: () -> Unit) {
        this.close = close
    }

    
    fun finished(job: Job) {
        if (this.job !== job) return
        this.job = null
        close = null
    }

    
    fun end() {
        val j = job
        val c = close
        job = null
        close = null
        j?.cancel()
        c?.invoke()
    }
}
