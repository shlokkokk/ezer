package com.shlok.ezer.core.engine.agent.loop

import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink

/** Writes what a step has read behind the step itself, although it is known before the step is over. */
internal class RecordOrder(private val sink: RunSink) : RunSink {
    private val read = ArrayList<RunEvent.Observed>()

    fun observed(e: RunEvent.Observed) { synchronized(read) { read += e } }

    override fun event(e: RunEvent) {
        val result = e is RunEvent.ToolResult
        // Anything else than the end of the step means that no end will come for what waits here.
        if (!result && e !is RunEvent.ModelReply) release()
        sink.event(e)
        if (result) release()
    }

    override fun media(mediaId: Int, png: ByteArray) = sink.media(mediaId, png)

    private fun release() = synchronized(read) { read.toList().also { read.clear() } }.forEach(sink::event)
}
