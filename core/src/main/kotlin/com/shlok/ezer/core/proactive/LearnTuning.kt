package com.shlok.ezer.core.proactive

object LearnTuning {
    
    const val BUFFER_CAP = 200
    
    const val BATCH_MAX = 12
    
    const val DUE_COUNT = 12
    
    const val DUE_AGE_MS = 30 * 60_000L
    
    const val TIMEOUT_MS = 30_000L
    
    val FAILURE_HOLD_MS: List<Long> = listOf(2 * 60_000L, 5 * 60_000L, 15 * 60_000L, 30 * 60_000L)

    
    fun failureHoldMs(failures: Int): Long = FAILURE_HOLD_MS[(failures - 1).coerceIn(0, FAILURE_HOLD_MS.lastIndex)]

    
    const val TITLE_MAX = 120
    const val TEXT_MAX = 200
    
    const val REPEAT_WINDOW_MS = 12 * 3_600_000L
    
    const val NEW_LINES_MAX = 5

    
    const val EXISTING_MAX = 30
    
    const val SIGNALS_MAX = 8
    
    const val LABEL_MAX = 24

    
    const val DAYS_PER_APP = 60
    
    const val APPS_PER_TOPIC = 20
    
    const val OPENED_BONUS = 0.5
    
    const val DISMISSED_PENALTY = 0.25
    
    const val STABILITY_DAYS = 7.0
    
    const val FORGET_BELOW = 0.1
    
    const val POOL_CAP = 300
    
    const val ESTABLISHED_DAYS = 2

    
    val CONTACT_ID = ContactIdStrategy.Title
    
    const val CONTACTS_MAX = 6
    
    const val CONTACT_NAME_MAX = 40
    
    const val CONTACT_DAYS = 60
    
    const val CONTACT_TOPICS = 12
    
    const val CONTACT_ESTABLISHED_DAYS = 3
    
    const val RELATION_MIN_DAYS = 2
    
    const val CONTACT_CAP = 300
    
    const val TOPIC_BLOCKED_CAP = 500
    
    const val TOPIC_MERGED_CAP = 500
    
    const val CONTACT_BLOCKED_CAP = 500

    
    const val NOTES_BATCH_MAX = 20
    
    const val NOTES_DUE_COUNT = 20
    
    const val NOTES_DUE_AGE_MS = 2 * 3_600_000L
    
    const val NOTES_MAX = 10
    
    const val NOTE_MAX = 240
    
    const val NOTES_KEEP_DAYS = 8L

    
    const val DAY_NOTES_MAX = 60
    
    const val DAY_LINES_MAX = 15
    const val DAY_LINE_MAX = 300
    
    const val BRIEF_MAX_CJK = 50
    const val BRIEF_MAX = 120
    
    const val DAYS_KEEP = 35L
    
    const val TODAY_AUTO_MIN_NOTES = 2
    const val TODAY_AUTO_READY_NOTES = 5
    const val TODAY_AUTO_WAIT_MS = 2 * 3_600_000L
    const val TODAY_AUTO_INTERVAL_MS = 4 * 3_600_000L
    
    const val DAY_TRIES_MAX = 3

    
    const val SPAN_INPUT_CHARS = 16_000
    
    const val SPAN_LINES_MAX = 20
    const val SPAN_LINE_MAX = 300
    
    const val SPAN_TIMEOUT_MS = 90_000L
    
    const val WEEKS_KEEP_DAYS = 182L
    
    const val MONTHS_KEEP_DAYS = 730L
    
    const val SPAN_TRIES_MAX = 3

    const val DAY_MS = 86_400_000L
}
