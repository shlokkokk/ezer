package com.shlok.ezer.core.run.record

interface RunSink {
    fun event(e: RunEvent)

    
    fun media(mediaId: Int, png: ByteArray) {}

    companion object {
        val NONE: RunSink = object : RunSink {
            override fun event(e: RunEvent) {}
        }
    }
}
