package com.shlok.ezer.core.engine.frontdesk

/** News about a task, for the user. */
data class DeskReport(val event: DeskEvent, val title: String)

/** Where the user is now, a chat or a call. False: it could not pass the news on. */
interface DeskSurface {
    suspend fun deliver(report: DeskReport): Boolean
}

/** Keeps news that nobody could take. */
interface DeskSink {
    suspend fun record(conversationId: String, report: DeskReport)
}
