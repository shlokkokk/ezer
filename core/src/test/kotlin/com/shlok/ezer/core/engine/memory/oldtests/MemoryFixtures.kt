package com.shlok.ezer.core.engine.memory.oldtests

import com.shlok.ezer.core.engine.memory.*

private var fixtureSeq = 0

internal fun mem(
    content: String,
    kind: MemoryKind = MemoryKind.fact,
    keywords: List<String> = emptyList(),
    status: MemoryStatus = MemoryStatus.active,
    pinned: Boolean = false,
    id: String = "m${++fixtureSeq}",
) = MemoryItem(
    id = id, kind = kind, content = content, keywords = keywords,
    source = MemorySource(type = "manual", atMs = 0L), status = status, pinned = pinned,
    createdAt = 0L, updatedAt = 0L,
)

internal fun distractors(n: Int) = (1..n).map { mem("Unrelated fact ${it}: the user goes to the gym on day ${it % 7}") }
