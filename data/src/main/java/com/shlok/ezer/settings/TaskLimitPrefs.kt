package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import com.shlok.ezer.core.engine.model.TaskLimit
import kotlinx.coroutines.flow.Flow

/** How many tokens one task may use. Null is no limit. */
class TaskLimitPrefs(private val prefs: SharedPreferences) {
    fun limit(): Long? = TaskLimit.saved(runCatching { prefs.getLong(LIMIT, 0) }.getOrDefault(0))

    fun changes(): Flow<Long?> = prefs.changesFlow(setOf(LIMIT), ::limit)

    fun set(limit: Long?) {
        prefs.edit().run { if (limit == null) remove(LIMIT) else putLong(LIMIT, limit) }.apply()
    }

    companion object {
        private const val LIMIT = "task_token_limit"

        fun get(context: Context) = TaskLimitPrefs(FeatureFlags.sharedPrefs(context))
    }
}
