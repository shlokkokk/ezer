package com.shlok.ezer.core.engine.screen.access

/** Which apps stay open when the task is over, and which close. The last word on an app counts. */
class AfterTaskMarks {
    data class Mark(val packageName: String, val userId: Int?, val keep: Boolean, val reason: String) {
        val key: String get() = key(packageName, userId)
    }

    private val marks = LinkedHashMap<String, Mark>()

    /** The earlier word on this app, if there was one. */
    @Synchronized fun mark(packageName: String, userId: Int?, keep: Boolean, reason: String): Mark? {
        val mark = Mark(packageName, userId, keep, reason)
        return marks.remove(mark.key).also { marks[mark.key] = mark }
    }

    @Synchronized fun all(): List<Mark> = marks.values.toList()

    fun keepKeys(): List<String> = all().filter { it.keep }.map { it.key }

    fun closeKeys(): List<String> = all().filterNot { it.keep }.map { it.key }

    companion object {
        fun key(packageName: String, userId: Int?): String = if (userId == null) packageName else "$packageName@$userId"
    }
}
