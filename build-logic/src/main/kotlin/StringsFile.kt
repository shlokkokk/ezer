import com.shlok.ezer.core.general.text.MessagePattern
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.api.lowlevel.Compose
import org.snakeyaml.engine.v2.common.ScalarStyle
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException
import org.snakeyaml.engine.v2.nodes.MappingNode
import org.snakeyaml.engine.v2.nodes.Node
import org.snakeyaml.engine.v2.nodes.ScalarNode

/** How a value is put into a text. */
enum class ArgKind(val word: String, val type: String) {
    /** Words, as they are. */
    Text("text", "String"),

    /** A port, year, code or version: as it is, never grouped. */
    Id("id", "Any"),

    /** Chooses the plural form. */
    Count("count", "Int"),

    /** An amount, written the way the language writes numbers. */
    Number("number", "Number"),
}

class StringEntry(
    val key: String,
    val text: String,
    val pattern: MessagePattern,
    val note: String?,
    val args: Map<String, ArgKind>,
    val critical: Boolean,
    /** Name of the Android resource with this text, for a text Android shows without starting the app. */
    val android: String? = null,
) {
    val name: String get() = camel(key)
}

/** Every mistake in an `en.yaml`, each with its line. */
class StringsFileException(val problems: List<String>) : Exception(problems.joinToString("\n"))

/**
 * Reads the English texts of one module and checks them. The file is read as nodes and not as values, because only nodes know
 * their line, whether a word was quoted, and that a key was there twice.
 */
class StringsFile private constructor(val entries: List<StringEntry>) {

    private class Reader(private val path: String) {
        val problems = mutableListOf<String>()

        fun problem(node: Node?, message: String) {
            val line = node?.startMark?.orElse(null)?.let { ":${it.line + 1}" }.orEmpty()
            problems += "$path$line: $message"
        }

        fun fields(node: Node, where: String): Map<String, Pair<Node, Node>> {
            if (node !is MappingNode) { problem(node, "$where needs names and values"); return emptyMap() }
            val out = LinkedHashMap<String, Pair<Node, Node>>()
            node.value.forEach { pair ->
                val key = (pair.keyNode as? ScalarNode)?.value
                when {
                    key == null -> problem(pair.keyNode, "$where has a name that is not a word")
                    out.containsKey(key) -> problem(pair.keyNode, "$key is there twice")
                    else -> out[key] = pair.keyNode to pair.valueNode
                }
            }
            return out
        }

        /** Without quotes YAML turns yes, no and numbers into something else, and drops what follows a #. */
        fun quoted(node: Node, what: String): String? = when {
            node !is ScalarNode -> null.also { problem(node, "$what needs a text in quotes") }
            node.scalarStyle != ScalarStyle.DOUBLE_QUOTED && node.scalarStyle != ScalarStyle.SINGLE_QUOTED -> null.also { problem(node, "$what needs quotes") }
            else -> node.value
        }

        fun entry(key: String, keyNode: Node, node: Node): StringEntry? {
            val before = problems.size
            if (!KEY.matches(key)) problem(keyNode, "$key is not a name. Use small letters, digits and _")
            else if (camel(key) in RESERVED) problem(keyNode, "$key is a word of Kotlin")
            val fields = fields(node, key)
            (fields.keys - FIELDS).forEach { problem(fields.getValue(it).first, "$key does not know $it") }
            val note = fields["note"]?.let { quoted(it.second, "the note of $key") }
            val critical = fields["critical"]?.second?.let { value ->
                val word = (value as? ScalarNode)?.value
                if (word != "true" && word != "false") problem(value, "critical is true or false")
                word == "true"
            } ?: false
            val android = fields["android"]?.second?.let { value -> (value as? ScalarNode)?.value?.takeIf(KEY::matches) ?: null.also { problem(value, "android is the name of a resource") } }
            val textNode = fields["text"]?.second
            if (textNode == null) { problem(keyNode, "$key has no text"); return null }
            val text = quoted(textNode, key) ?: return null
            if (text.toByteArray().size > MAX_BYTES) problem(textNode, "$key is too long for a constant")
            val pattern = try {
                MessagePattern.parse(text)
            } catch (e: MessagePattern.SyntaxError) {
                problem(textNode, "$key: ${e.message}")
                return null
            }
            if (android != null && pattern.plain == null) problem(textNode, "Android shows $key itself and cannot put values in")
            val args = args(key, pattern, textNode, fields["args"]?.second)
            return if (problems.size == before) StringEntry(key, text, pattern, note, args, critical, android) else null
        }

        private fun args(key: String, pattern: MessagePattern, textNode: Node, node: Node?): Map<String, ArgKind> {
            val told = LinkedHashMap<String, ArgKind>()
            node?.let { fields(it, "args of $key") }?.forEach { (name, pair) ->
                val word = (pair.second as? ScalarNode)?.value
                val kind = ArgKind.entries.firstOrNull { it.word == word }
                when {
                    name == ASSISTANT -> problem(pair.first, "$ASSISTANT of $key is always known. Leave it out of args")
                    kind == null -> problem(pair.second, "$name of $key is one of ${ArgKind.entries.joinToString { it.word }}, not $word")
                    name !in pattern.values && name !in pattern.plurals -> problem(pair.first, "$key does not use $name")
                    name in pattern.plurals && kind != ArgKind.Count -> problem(pair.second, "$name of $key chooses a plural, so it is a count")
                    else -> told[name] = kind
                }
            }
            // In the order of the text, so callers read them as the reader does.
            return (pattern.plurals + pattern.values).sortedBy { textNodeOrder(pattern, it) }.mapNotNull { name ->
                if (name in KEYWORDS) problem(textNode, "$name in $key is a word of Kotlin")
                val kind = told[name] ?: if (name in pattern.plurals) ArgKind.Count else if (name == ASSISTANT) ArgKind.Text else null
                if (kind == null && !isTold(node, name)) problem(textNode, "$key does not say what $name is. Add it to args")
                kind?.let { name to it }
            }.toMap()
        }

        private fun isTold(node: Node?, name: String) = (node as? MappingNode)?.value.orEmpty().any { (it.keyNode as? ScalarNode)?.value == name }

        private fun textNodeOrder(pattern: MessagePattern, name: String): Int = pattern.parts.indexOfFirst { mentions(it, name) }

        private fun mentions(part: MessagePattern.Part, name: String): Boolean = when (part) {
            is MessagePattern.Part.Value -> part.name == name
            is MessagePattern.Part.Plural -> part.name == name || part.forms.values.any { form -> form.any { mentions(it, name) } }
            else -> false
        }
    }

    companion object {
        private val KEY = Regex("[a-z][a-z0-9]*(_[a-z0-9]+)*")
        private val FIELDS = setOf("text", "note", "args", "critical", "android")

        /** `{assistant}` is what the user calls the assistant. Every text may use it, and no caller passes it. */
        internal const val ASSISTANT = "assistant"
        private const val MAX_BYTES = 65_000
        internal val KEYWORDS = setOf(
            "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null", "object",
            "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while",
        )
        private val RESERVED = KEYWORDS + setOf("equals", "hashCode", "toString", "getClass", "notify", "notifyAll", "wait")

        /** [path] is only for messages. Throws [StringsFileException] with all problems at once. */
        fun read(path: String, content: String): StringsFile {
            val reader = Reader(path)
            val root = try {
                Compose(LoadSettings.builder().setLabel(path).build()).composeString(content.removePrefix("\uFEFF")).orElse(null)
            } catch (e: MarkedYamlEngineException) {
                val line = e.problemMark.orElse(null)?.let { ":${it.line + 1}" }.orEmpty()
                throw StringsFileException(listOf("$path$line: ${e.problem}"))
            }
            val entries = root?.let { reader.fields(it, "the file") }.orEmpty().mapNotNull { (key, pair) -> reader.entry(key, pair.first, pair.second)?.let { it to pair.first } }
            entries.groupBy { it.first.name }.values.filter { it.size > 1 }.forEach { same ->
                reader.problem(same[1].second, "${same.joinToString(" and ") { it.first.key }} give the same Kotlin name ${same[0].first.name}")
            }
            if (reader.problems.isNotEmpty()) throw StringsFileException(reader.problems)
            return StringsFile(entries.map { it.first })
        }
    }
}

internal fun camel(key: String): String = key.split('_').filter { it.isNotEmpty() }.mapIndexed { i, word -> if (i == 0) word else word.replaceFirstChar { it.uppercaseChar() } }.joinToString("")
