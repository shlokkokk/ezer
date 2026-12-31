package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import com.shlok.ezer.core.engine.phone.OperatingPace
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.run.PhonePause
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class PhonePrefs(private val prefs: SharedPreferences) {
    fun operatingPace(): OperatingPace = OperatingPace.parse(prefs.getString(OPERATING_PACE, null)) ?: OperatingPace.DEFAULT

    fun setOperatingPace(pace: OperatingPace) {
        prefs.edit().putString(OPERATING_PACE, pace.name).commit()
    }

    fun appPaceOverrides(): Map<String, OperatingPace> {
        val stored = prefs.getString(APP_PACE_OVERRIDES, null)
        if (stored != null) {
            val parsed = runCatching { parseAppPaceOverrides(stored) }.getOrNull()
            if (parsed != null) return parsed
        }
        val seeded = GuideCatalog.loadBundled().carefulApps().associateWith { OperatingPace.HUMAN }
        setAppPaceOverrides(seeded)
        return seeded
    }

    fun setAppPaceOverrides(overrides: Map<String, OperatingPace>) {
        val json = JsonObject(overrides.toSortedMap().mapValues { (_, pace) -> JsonPrimitive(pace.name) })
        prefs.edit().putString(APP_PACE_OVERRIDES, json.toString()).commit()
    }

    private fun parseAppPaceOverrides(json: String): Map<String, OperatingPace> =
        Json.parseToJsonElement(json).let { o ->
            buildMap {
                for ((k, v) in (o as JsonObject)) {
                    OperatingPace.parse((v as JsonPrimitive).content)?.let { pace -> put(k, pace) }
                }
            }
        }

    fun proactive(): Boolean = prefs.getBoolean(PROACTIVE, false)

    fun setProactive(on: Boolean) {
        prefs.edit().putBoolean(PROACTIVE, on).commit()
    }

    fun proactiveChanges(): Flow<Boolean> = prefs.changesFlow(setOf(PROACTIVE), ::proactive)

    fun persona(): Boolean = prefs.getBoolean(PERSONA, true)

    fun setPersona(on: Boolean) {
        prefs.edit().putBoolean(PERSONA, on).commit()
    }

    fun phonePause(now: Long = System.currentTimeMillis()): PhonePause? =
        PhonePause.of(prefs.getBoolean(PHONE_CONTROL_PAUSED, false), prefs.getLong(PHONE_CONTROL_PAUSED_UNTIL, 0L), now)

    fun setPhonePause(pause: PhonePause?) {
        prefs.edit().putBoolean(PHONE_CONTROL_PAUSED, pause != null).putLong(PHONE_CONTROL_PAUSED_UNTIL, pause?.until ?: 0L).commit()
    }

    /** Also tells when a pause for a while is over. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun phonePauseChanges(): Flow<PhonePause?> =
        prefs.changesFlow(setOf(PHONE_CONTROL_PAUSED, PHONE_CONTROL_PAUSED_UNTIL)) { phonePause() }.transformLatest { pause ->
            emit(pause)
            var now = pause
            // The clock can be changed while this waits, so it looks again instead of counting on one long wait.
            while (now?.until != null) {
                delay(now.left(System.currentTimeMillis())!!.coerceIn(1L, LOOK_MS))
                now = phonePause()
                if (now != pause) emit(now)
            }
        }

    companion object {
        private const val OPERATING_PACE = "operating_pace"
        private const val APP_PACE_OVERRIDES = "app_pace_overrides"
        private const val PROACTIVE = "proactive"
        private const val PERSONA = "persona"
        private const val PHONE_CONTROL_PAUSED = "phone_control_paused"
        private const val PHONE_CONTROL_PAUSED_UNTIL = "phone_control_paused_until"
        private const val LOOK_MS = 30_000L

        fun get(context: Context) = PhonePrefs(FeatureFlags.sharedPrefs(context))
    }
}
