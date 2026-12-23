package com.shlok.ezer.i18n

import org.junit.rules.ExternalResource
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class ResFileTexts(folder: String, private val locale: Locale) : UiTexts {
    val strings: Map<String, String>
    val plurals: Map<String, Map<String, String>>

    init {
        val s = mutableMapOf<String, String>()
        val p = mutableMapOf<String, Map<String, String>>()
        resFiles(folder).forEach { f ->
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
            val nodes = doc.documentElement.childNodes
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as? Element ?: continue
                val name = e.getAttribute("name")
                when (e.tagName) {
                    "string" -> s[name] = unescape(e.textContent)
                    "plurals" -> {
                        val items = e.getElementsByTagName("item")
                        p[name] = (0 until items.length).associate { j ->
                            val item = items.item(j) as Element
                            item.getAttribute("quantity") to unescape(item.textContent)
                        }
                    }
                }
            }
        }
        strings = s
        plurals = p
    }

    override fun string(id: Int, args: Array<out Any?>): String {
        val name = stringNames[id] ?: error("no R.string with id $id")
        val raw = strings[name] ?: fallback?.strings?.get(name) ?: error("no string $name")
        return if (args.isEmpty()) raw else String.format(locale, raw, *args)
    }

    override fun plural(id: Int, count: Int, args: Array<out Any?>): String {
        val name = pluralNames[id] ?: error("no R.plurals with id $id")
        val forms = plurals[name] ?: error("no plurals $name")
        val raw = (if (count == 1) forms["one"] else null) ?: forms.getValue("other")
        return String.format(locale, raw, *(if (args.isEmpty()) arrayOf(count) else args))
    }

    
    private val fallback: ResFileTexts? = if (folder == "values") null else english

    companion object {
        val english: ResFileTexts by lazy { ResFileTexts("values", Locale.ENGLISH) }

        /** Every language folder that ships UI text, so a new pack is covered without editing any test. */
        val languages: List<Pair<String, Locale>> by lazy {
            com.shlok.ezer.core.RepoSources().allResDirs()
                .flatMap { res -> res.listFiles { f -> f.isDirectory && (f.name == "values" || f.name.startsWith("values-")) }?.toList().orEmpty() }
                .map { it.name }
                .distinct()
                .filter { it != "values-night" && resFiles(it).isNotEmpty() }
                .sorted()
                .map { it to localeOf(it) }
        }

        private fun localeOf(folder: String): Locale = when {
            folder == "values" -> Locale.ENGLISH
            folder.startsWith("values-b+") -> Locale.forLanguageTag(folder.removePrefix("values-b+").replace('+', '-'))
            else -> Locale.forLanguageTag(folder.removePrefix("values-").replace("-r", "-"))
        }

        fun resFiles(folder: String): List<File> =
            com.shlok.ezer.core.RepoSources().allResDirs()
                .flatMap { res -> (File(res, folder).listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") } ?: emptyArray()).toList() }
                .sortedBy { it.name }

        private val stringNames by lazy { names("string") }
        private val pluralNames by lazy { names("plurals") }

        /** Ids of every module on the classpath of the running test. A module it does not depend on is left out. */
        private fun names(type: String): Map<Int, String> {
            val classes = com.shlok.ezer.core.RepoSources().namespaces().mapNotNull { runCatching { Class.forName("$it.R\$$type") }.getOrNull() }
            check(classes.isNotEmpty()) { "no R.$type class on the test classpath" }
            return classes.flatMap { c -> c.fields.map { it.getInt(null) to it.name } }.toMap()
        }

        
        fun unescape(raw: String): String {
            val out = StringBuilder()
            var quoted = false
            var i = 0
            var space = false
            while (i < raw.length) {
                val c = raw[i]
                when {
                    c == '\\' && i + 1 < raw.length -> {
                        val n = raw[i + 1]
                        out.append(
                            when (n) {
                                'n' -> '\n'
                                't' -> '\t'
                                'u' -> raw.substring(i + 2, i + 6).toInt(16).toChar().also { i += 4 }
                                else -> n
                            },
                        )
                        i += 2
                        space = false
                        continue
                    }
                    c == '"' -> quoted = !quoted
                    !quoted && c.isWhitespace() -> {
                        if (!space) out.append(' ')
                        space = true
                        i++
                        continue
                    }
                    else -> out.append(c)
                }
                space = false
                i++
            }
            return if (raw.trim().startsWith('"')) out.toString() else out.toString().trim(' ')
        }
    }
}

class EnglishTexts : ExternalResource() {
    private var previous: UiTexts? = null
    override fun before() {
        previous = UiText.source
        UiText.source = ResFileTexts.english
    }

    override fun after() {
        UiText.source = previous
    }
}
