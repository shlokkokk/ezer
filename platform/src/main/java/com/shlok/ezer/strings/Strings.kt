package com.shlok.ezer.strings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import java.util.Locale
import kotlinx.coroutines.flow.Flow

/** The name of the app. It is the same in every language, so it is not a text. What the user calls the assistant is [Strings.assistant]. */
public const val APP_NAME: String = "Ezer"

/** The door to every text: `S.about.version("1.2")`. The build adds one group for each module with a `strings/en.yaml`. */
public object S

/**
 * The language that texts are in right now. English is part of the code, so a text can be read before the app has started:
 * by a content provider, a boot receiver or the crash page. Texts are looked up when they are shown, never kept.
 *
 * [current] is Compose state: a page that reads a text draws itself again when the language changes, without a restart.
 */
public object Strings {
    var current: StringsSnapshot by mutableStateOf(StringsSnapshot(Locale.ENGLISH))
        private set

    /** What the user calls the assistant: `{assistant}` in a text. Compose state too, so a new name is there at once. */
    var assistant: String by mutableStateOf(APP_NAME)
        private set

    fun call(assistant: String) {
        this.assistant = assistant
    }

    /** For what is not a page: notifications, the tile. Starts with the texts of right now. */
    val changes: Flow<Pair<StringsSnapshot, String>> get() = snapshotFlow { current to assistant }

    fun use(snapshot: StringsSnapshot) {
        current = snapshot
    }
}

/**
 * One language, never changed after it is made. [lines] holds what is translated: words for a text without places, a pattern
 * for the others. A missing line, and one that cannot be formatted, shows English.
 */
class StringsSnapshot(
    val locale: Locale,
    private val lines: Map<String, String> = emptyMap(),
    private val formatter: MessageFormatter = IcuFormatter,
) {
    private val rightToLeft = locale.language in RIGHT_TO_LEFT || locale.script == "Arab"

    fun sameAs(other: StringsSnapshot): Boolean = locale == other.locale && lines == other.lines

    fun plain(id: String, english: String): String = lines[id] ?: english

    fun format(id: String, english: String, vararg args: Pair<String, Any>): String {
        args.singleOrNull()?.takeIf { it.first == "assistant" }?.let { (_, name) ->
            val pattern = lines[id] ?: english
            // Most texts with a place only have this one. The patterns of ICU are not needed for them.
            if (ONLY_NAME.replace(pattern, "").none { it == '{' || it == '}' } && "''" !in pattern) {
                val shown = if (rightToLeft && id in lines) "$ISOLATE$name$ISOLATE_END" else "$name"
                return pattern.replace("{assistant}", shown)
            }
        }
        val line = lines[id] ?: return formatter.format(english, args.toMap(), Locale.ENGLISH)
        val values = args.associate { (name, value) -> name to if (rightToLeft && value is String) "$ISOLATE$value$ISOLATE_END" else value }
        return runCatching { formatter.format(line, values, locale) }.getOrElse { formatter.format(english, args.toMap(), Locale.ENGLISH) }
    }

    private companion object {
        /** A quote right before the place would make it plain words, so that is left to ICU. */
        val ONLY_NAME = Regex("(?<!')\\{assistant\\}")

        val RIGHT_TO_LEFT = setOf("ar", "fa", "he", "iw", "ug", "ur", "ps", "sd", "ckb", "yi", "ji", "dv")

        /** Keeps a name or address in its own direction inside right-to-left words, and the words around it in place. */
        const val ISOLATE = '\u2068'
        const val ISOLATE_END = '\u2069'
    }
}
