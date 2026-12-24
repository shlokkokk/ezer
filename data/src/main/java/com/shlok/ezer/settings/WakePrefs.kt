package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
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

    fun setChoice(choice: WakeWhen) = prefs.edit().putString(WHEN, choice.name).apply()

    fun setPhrase(phrase: String?) = prefs.edit().run {
        val words = phrase?.trim().orEmpty()
        if (!WakePhrase.usable(words) || words == phraseFor(Strings.assistant)) remove(PHRASE) else putString(PHRASE, words)
    }.apply()

    fun changes(): Flow<Pair<WakeWhen, String>> = prefs.changesFlow(setOf(WHEN, PHRASE)) { choice() to phrase() }

    companion object {
        private const val WHEN = "wake_when"
        private const val PHRASE = "wake_phrase"

        fun get(context: Context) = WakePrefs(FeatureFlags.sharedPrefs(context))

        /** Not a text for translators: the listening model knows English words only. */
        fun phraseFor(name: String): String = "Hey $name".takeIf(WakePhrase::usable) ?: "Hey $APP_NAME"
    }
}
