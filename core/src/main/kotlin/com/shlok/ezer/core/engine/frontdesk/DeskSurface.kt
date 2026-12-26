package com.shlok.ezer.core.engine.frontdesk

data class DeskReport(
    val event: DeskEvent,
    val title: String,
)

interface DeskSurface {
    suspend fun deliver(report: DeskReport): Boolean
}

interface DeskSink {
    suspend fun record(conversationId: String, report: DeskReport)
}
