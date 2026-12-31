package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import com.shlok.ezer.core.voice.VoicePrint
import com.shlok.ezer.core.voice.WakePhrase
import com.shlok.ezer.core.voice.WakeWhen
import com.shlok.ezer.strings.APP_NAME
import com.shlok.ezer.strings.Strings
import kotlinx.coroutines.flow.Flow

/** The words that wake Ezer up and when it listens for them. Off until the user turns it on. */
class WakePrefs(private val prefs: SharedPreferences) {
    fun choice(): WakeWhen = runCatching { WakeWhen.valueOf(prefs.getString(WHEN, null).orEmpty()) }.getOrDefault(WakeWhen.Off)

    /** What the user chose, or null while it follows the name of the assistant. */
    fun ownPhrase(): String? = runCatching { prefs.getString(PHRASE, null) }.getOrNull()?.takeIf(WakePhrase::usable)

    /** A name the model cannot hear, in another script for example, falls back to the name of the app. */
    fun phrase(): String = ownPhrase() ?: phraseFor(Strings.assistant)

    /** The ways the phrase is written that the model listens for. */
    fun lines(): String = WakePhrase.lines(phrase()).orEmpty()

    /** How this user says the phrase of right now. Another phrase starts without. */
    fun voice(): VoicePrint? {
        val saved = runCatching { prefs.getString(VOICE, null) }.getOrNull() ?: return null
        return if (saved.substringBefore('\n') == phrase()) VoicePrint.read(saved.substringAfter('\n')) else null
    }

    fun setVoice(voice: VoicePrint) = prefs.edit().putString(VOICE, "${phrase()}\n${voice.save()}").remove(TAUGHT).apply()

    /** The user has seen that this short phrase is heard by mistake more often, and keeps it. */
    fun shortIsFine(): Boolean = runCatching { prefs.getString(SHORT, null) }.getOrNull() == phrase()

    fun setShortIsFine() = prefs.edit().putString(SHORT, phrase()).apply()

    fun setChoice(choice: WakeWhen) = prefs.edit().putString(WHEN, choice.name).apply()

    fun setPhrase(phrase: String?) = prefs.edit().run {
        val words = phrase?.trim().orEmpty()
        if (!WakePhrase.usable(words) || words == phraseFor(Strings.assistant)) remove(PHRASE) else putString(PHRASE, words)
    }.apply()

    /** Whether it also listens on the lock screen. */
    fun whileLocked(): Boolean = runCatching { prefs.getBoolean(LOCKED, false) }.getOrDefault(false)

    fun setWhileLocked(on: Boolean) = prefs.edit().putBoolean(LOCKED, on).apply { if (!on) remove(UNLOCK) }.apply()

    /**
     * Whether words said to the locked phone may unlock it. [key] names the screen lock Ezer has saved right now: the yes counts for
     * that one only, so neither another PIN nor a backup on another phone brings it along.
     */
    fun mayUnlock(key: String?): Boolean = whileLocked() && key != null && runCatching { prefs.getString(UNLOCK, null) }.getOrNull() == key

    fun setMayUnlock(key: String?) = prefs.edit().run { if (key == null) remove(UNLOCK) else putString(UNLOCK, key) }.apply()

    data class Saved(val choice: WakeWhen, val phrase: String, val lines: String, val voice: VoicePrint?, val shortIsFine: Boolean, val whileLocked: Boolean, val unlock: String?)

    fun saved() = Saved(choice(), phrase(), lines(), voice(), shortIsFine(), whileLocked(), runCatching { prefs.getString(UNLOCK, null) }.getOrNull())

    fun changes(): Flow<Saved> = prefs.changesFlow(setOf(WHEN, PHRASE, VOICE, SHORT, LOCKED, UNLOCK), ::saved)

    companion object {
        private const val WHEN = "wake_when"
        private const val PHRASE = "wake_phrase"
        /** Letters that an older version saved. [VOICE] took its place. */
        private const val TAUGHT = "wake_taught"
        private const val VOICE = "wake_voice"
        private const val SHORT = "wake_short_ok"
        private const val LOCKED = "wake_locked"
        private const val UNLOCK = "wake_unlock"

        fun get(context: Context) = WakePrefs(FeatureFlags.sharedPrefs(context))

        /** Not a text for translators: the listening model knows English words only. */
        fun phraseFor(name: String): String {
            val said = WakePhrase.words(name)
            // Checked without the "Hey": a name that says nothing would leave "Hey" alone to wake Ezer up.
            return if (WakePhrase.usable(said) && WakePhrase.usable("Hey $said")) "Hey $said" else "Hey $APP_NAME"
        }
    }
}
