package com.shlok.ezer

import android.content.Context
import com.shlok.ezer.core.run.record.Receipt
import com.shlok.ezer.memory.MemoryRuntime
import com.shlok.ezer.task.TriggerRuntime
import com.shlok.ezer.task.ui.ReceiptUndo

/** Both are only removed, the way their own pages do it. A thing that is gone already offers nothing. */
internal class EzerReceiptUndo(context: Context) : ReceiptUndo {
    private val app = context.applicationContext

    override fun can(undo: Receipt.Undo): Boolean = when (undo) {
        is Receipt.Undo.Memory -> MemoryRuntime.of(app).store().items.value.any { it.id == undo.id }
        is Receipt.Undo.Schedule -> TriggerRuntime.list(app).any { it.id == undo.id }
    }

    override fun run(undo: Receipt.Undo): Boolean = when (undo) {
        is Receipt.Undo.Memory -> MemoryRuntime.of(app).store().forget(undo.id).isSuccess
        is Receipt.Undo.Schedule -> can(undo).also { if (it) TriggerRuntime.remove(app, undo.id) }
    }
}
