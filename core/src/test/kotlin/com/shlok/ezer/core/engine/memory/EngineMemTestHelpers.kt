package com.shlok.ezer.core.engine.memory

import com.shlok.ezer.core.testing.answerReply

internal class EngineMemPersistence : MemoryPersistence {
    private var saved: List<MemoryItem> = emptyList()
    override fun load(): List<MemoryItem> = saved
    override fun save(items: List<MemoryItem>) { saved = items }
}

internal fun memStore(inferenceAllowed: () -> Boolean = { false }): MemoryStore {
    var seq = 0
    return MemoryStore(EngineMemPersistence(), clock = { 1L }, ids = { "id${++seq}" }, inferenceAllowed = inferenceAllowed)
}

internal val finishReply = answerReply("ok")
