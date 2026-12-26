package com.shlok.ezer.core.engine.run.record

interface RunSink {
    fun event(event: RunEvent)
    fun media(id: Int, bytes: ByteArray) {}

    companion object {
        val NONE: RunSink = object : RunSink {
            override fun event(event: RunEvent) {}
        }
    }
}
