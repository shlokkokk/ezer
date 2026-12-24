package com.shlok.ezer.strings

import com.ibm.icu.text.MessageFormat
import com.ibm.icu.util.ULocale
import com.shlok.ezer.core.RepoSources
import java.io.File
import java.util.Locale
import org.junit.rules.ExternalResource
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

/** The same library as `android.icu`, which is only an empty shell in unit tests. */
object Icu4jFormatter : MessageFormatter {
    override fun format(pattern: String, args: Map<String, Any>, locale: Locale): String =
        MessageFormat(pattern, ULocale.forLocale(locale)).format(args)
}

/** For tests of code that shows texts with values: `@get:Rule val strings = EnglishStrings()`. */
class EnglishStrings : ExternalResource() {
    private lateinit var before: StringsSnapshot

    override fun before() {
        before = Strings.current
        Strings.use(StringsSnapshot(Locale.ENGLISH, formatter = Icu4jFormatter))
    }

    override fun after() = Strings.use(before)
}

/** Every English text of the app as it is written, by its name: `settings.advanced`. For tests that look at all texts. */
val allEnglishTexts: Map<String, String> by lazy {
    RepoSources().modules.flatMap { module ->
        val file = File(module.dir, "strings/en.yaml").takeIf { it.isFile } ?: return@flatMap emptyList()
        val group = when (module.gradlePath) {
            ":task", ":voice" -> module.gradlePath.drop(1) + "_engine"
            else -> module.gradlePath.substringAfterLast(':')
        }
        val entries = Load(LoadSettings.builder().build()).loadFromString(file.readText()) as Map<*, *>
        entries.map { (key, entry) -> "$group.$key" to (entry as Map<*, *>)["text"] as String }
    }.toMap()
}

/** Runs [block] with the app in another language. [lines] are its translations by name. */
fun <T> withLanguage(locale: Locale, lines: Map<String, String> = emptyMap(), block: () -> T): T {
    val before = Strings.current
    Strings.use(StringsSnapshot(locale, lines, Icu4jFormatter))
    try {
        return block()
    } finally {
        Strings.use(before)
    }
}
