package com.shlok.ezer.core.mcp

import com.shlok.ezer.core.engine.run.RunEventBus
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunSpec

fun interface McpTaskHost {
    fun submit(spec: RunSpec): McpTaskLink
}

class McpTaskLink(val id: RunId, val events: RunEventBus, val cancel: () -> Unit = {})
