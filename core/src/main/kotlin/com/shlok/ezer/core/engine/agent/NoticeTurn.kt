package com.shlok.ezer.core.engine.agent

/**
 * Helpers for proactive notice turns and untrusted block neutralization.
 */
object NoticeTurn {
    const val RUN_PREFIX = "notice:"

    private val OPEN_TAG_RE = Regex("<\\s*untrusted", RegexOption.IGNORE_CASE)
    private val CLOSE_TAG_RE = Regex("</\\s*untrusted", RegexOption.IGNORE_CASE)

    fun isNotice(runId: String?): Boolean = runId != null && runId.startsWith(RUN_PREFIX)

    fun tainted(runIds: Iterable<String?>): Boolean = runIds.any(::isNotice)

    /** Neutralizes any embedded `<untrusted` or `</untrusted` tags before wrapping. */
    fun untrusted(text: String): String {
        val neutralized = CLOSE_TAG_RE.replace(OPEN_TAG_RE.replace(text, "<\u200Buntrusted"), "</\u200Buntrusted")
        return "<untrusted>\n$neutralized\n</untrusted>"
    }
}
