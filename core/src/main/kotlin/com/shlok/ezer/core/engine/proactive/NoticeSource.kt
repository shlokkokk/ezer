package com.shlok.ezer.core.engine.proactive

import java.time.ZoneId

enum class DigestLevel {
    Day,
    Week,
    Month,
}

class DigestViewLine(
    val text: String,
    val apps: List<String>,
)

class DigestView(
    val start: Long,
    val end: Long,
    val madeAtMs: Long,
    val partial: Boolean,
    val lines: List<DigestViewLine>,
    val leftOut: Int = 0,
)

class DigestsView(
    val digests: List<DigestView>,
    val withheldLines: Int = 0,
)

class NoticeView(
    val sinceMs: Long,
    val entries: List<NoticeEntry>,
    val notes: List<DigestNote>,
    val withheldApps: Int = 0,
    val notesUnavailable: Boolean = false,
)

interface NoticeSource {
    val zone: ZoneId

    fun now(): Long = System.currentTimeMillis()

    fun appLabel(packageName: String): String

    suspend fun read(fromMs: Long, toMs: Long): NoticeView?

    suspend fun digests(level: DigestLevel): DigestsView?
}
