package com.shlok.ezer.memory.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import com.shlok.ezer.core.engine.memory.MemoryStatus
import com.shlok.ezer.memory.MemoryRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MemorySummary(val memories: Int, val skills: Int)

@Composable
fun rememberMemorySummary(runtime: MemoryRuntime, refresh: Any? = null): State<MemorySummary?> = produceState<MemorySummary?>(null, runtime, refresh) {
    value = withContext(Dispatchers.IO) { runCatching { runtime.summary() }.getOrNull() }
}

private fun MemoryRuntime.summary(): MemorySummary {
    val items = store().items.value
    return MemorySummary(
        memories = items.count { it.status == MemoryStatus.active },
        skills = skills().list().size,
    )
}
