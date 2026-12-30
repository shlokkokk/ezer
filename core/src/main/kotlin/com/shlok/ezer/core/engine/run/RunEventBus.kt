package com.shlok.ezer.core.engine.run

import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import kotlinx.coroutines.CancellationException
import java.util.concurrent.CopyOnWriteArrayList

/** Passes what happens in a run on to everybody who listens. A listener that fails disturbs neither the run nor the others. */
class RunEventBus : RunSink {
    private val listeners = CopyOnWriteArrayList<RunSink>()

    fun subscribe(listener: RunSink): AutoCloseable {
        listeners.add(listener)
        return AutoCloseable { listeners.remove(listener) }
    }

    override fun event(e: RunEvent) = tell { it.event(e) }
    override fun media(mediaId: Int, png: ByteArray) = tell { it.media(mediaId, png) }

    private inline fun tell(what: (RunSink) -> Unit) {
        for (listener in listeners) try {
            what(listener)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }
}
