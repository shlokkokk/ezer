package com.shlok.ezer.core.engine.proactive

import java.time.ZoneId

enum class DigestLevel { Day, Week, Month }

class DigestViewLine(val text: String, val apps: List<String>)

class DigestView(
    val start: Long, val end: Long, val madeAtMs: Long, val partial: Boolean, val lines: List<DigestViewLine>, val leftOut: Int = 0,
)

/** [withheldLines]: lines left out because an app they come from may not be used by this task. */
class DigestsView(val digests: List<DigestView>, val withheldLines: Int = 0)

/** [sinceMs]: before this nothing was recorded. [notesUnavailable]: the older, summed up part could not be read. */
class NoticeView(
    val sinceMs: Long, val entries: List<NoticeEntry>, val notes: List<DigestNote>, val withheldApps: Int = 0, val notesUnavailable: Boolean = false,
)

/** Where a task reads notifications from. The results are null when that is switched off. */
interface NoticeSource {
    val zone: ZoneId
    fun now(): Long = System.currentTimeMillis()
    fun appLabel(packageName: String): String
    suspend fun read(fromMs: Long, toMs: Long): NoticeView?
    suspend fun digests(level: DigestLevel): DigestsView?
}
