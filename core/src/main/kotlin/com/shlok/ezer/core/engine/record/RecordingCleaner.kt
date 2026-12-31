package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.safety.gate.SecretText
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Takes private values out of a recording: keys, codes, phone numbers, email addresses, names of people, chats and accounts, texts of
 * messages, page addresses and file names. The same value gets the same stand-in everywhere, so the cleaned recording can still be replayed.
 *
 * A person still has to read every cleaned recording before it is shared or enters git. This finds values by their shape, by the field they
 * are in and by capital letters. A name in small letters that is in no field, a home address or a message told in other words can get
 * through. Pass names you know of in [names].
 *
 * When it is not clear whether something is private, it is replaced. That can hit a harmless word, and in rare cases the replay then stops at
 * a difference. Words in [keep] stay, except inside of longer private text.
 */
class RecordingCleaner(private val names: Collection<String> = emptyList(), keep: Collection<String> = emptyList()) {
    private val kept = PlainWords.ALL + keep.flatMap { WORD.findAll(it.lowercase()).map(MatchResult::value) }

    fun clean(recording: Recording): Recording {
        val raw = recording.toString()
        val standIns = StandIns { it in raw }
        names.forEach { person(standIns, it) }
        recording.lines.forEach { places(it, null, standIns) }
        recording.lines.forEach { find(it, standIns) }
        val shown = shownTexts(recording.lines)
        halfReplies(recording.lines, shown, standIns)
        shortened(recording.lines, standIns)
        val pieces = HashMap<Int, ArrayDeque<String>>()
        shown.forEach { (call, texts) -> pieces[call] = ArrayDeque(cleanPieces(texts, standIns)) }
        val before = HashMap<Int, String>()
        return Recording(recording.lines.mapIndexed { i, line ->
            when {
                i == 0 -> JsonObject(replaced(line, standIns, ownKeys = true) + ("cleaned" to JsonPrimitive(true)))
                line.type == Recording.PIECE -> {
                    val call = line.call ?: 0
                    val now = pieces.getValue(call).removeFirst()
                    val was = before.put(call, now).orEmpty()
                    val text = if (now.startsWith(was)) buildJsonObject { put("add", now.substring(was.length)) } else buildJsonObject { put("text", now) }
                    JsonObject(replaced(JsonObject(line - "add" - "text"), standIns, ownKeys = true) + text)
                }
                else -> replaced(line, standIns, ownKeys = true)
            }
        }, recording.cut)
    }

    /** Web hosts and package names stay. Code compares them, and a stand-in in the middle of one would break it. */
    private fun places(e: JsonElement, key: String?, to: StandIns) {
        when (e) {
            is JsonObject -> e.forEach { (k, v) -> places(v, k, to) }
            is JsonArray -> e.forEach { places(it, key, to) }
            is JsonNull -> Unit
            is JsonPrimitive -> if (e.isString) {
                URL.findAll(e.content).mapNotNull { HOST.find(it.value)?.groupValues?.get(1) }.filter { '.' in it }.forEach(to::keep)
                if (key in PACKAGE_KEYS && PACKAGE.matches(e.content)) to.keep(e.content)
            }
        }
    }

    // What is private

    private fun find(line: JsonObject, to: StandIns) {
        when (line.type) {
            Recording.GIVEN, Recording.MADE -> line.str("value")?.let { own(it, to) }
            Recording.END -> line.str("text")?.let { own(it, to) }
            Recording.REQUEST -> {
                (line["system"] as? JsonPrimitive)?.let { shapes(it.content, to) }
                line.list("messages").forEach { m ->
                    m.list("parts").forEach { p -> part(p, to, byApp = m.str("author") != Author.User.name || ContextBuilder.kindOf(p.str("text").orEmpty()) != null) }
                }
            }
            Recording.REPLY -> line.list("parts").forEach { part(it, to, byApp = false) }
            Recording.TOOL, Recording.PORT -> line["args"]?.let { fields(it, null, to) }
            Recording.RESULT -> line.forEach { (k, v) -> if (k !in LINE_KEYS) fields(v, k, to) }
            Recording.ERROR -> line["error"]?.let { fields(it, null, to) }
            Recording.HEAD -> line.obj("settings")?.forEach { (k, v) -> fields(v, k, to) }
        }
    }

    /** [byApp]: a request also holds texts of the app itself, which are full of capital letters. Names in it were found where they came from. */
    private fun part(p: JsonObject, to: StandIns, byApp: Boolean) {
        p.str("args")?.let { text -> json(text)?.let { fields(it, null, to) } ?: own(text, to) }
        p.str("content")?.let { text -> json(text)?.let { fields(it, null, to) } ?: shapes(text, to) }
        p.str("opaque")?.let { to.add(Private.Secret, it) }
        listOfNotNull(p.str("text"), p.str("thinking")).forEach { if (byApp) shapes(it, to) else own(it, to) }
    }

    private fun json(text: String): JsonElement? = if (text.trimStart().firstOrNull() !in setOf('{', '[')) null else try {
        Json.parseToJsonElement(text)
    } catch (e: SerializationException) {
        null
    }

    private fun fields(e: JsonElement, key: String?, to: StandIns) {
        when (e) {
            is JsonObject -> {
                val own = "error" in e
                e.forEach { (k, v) -> if ((own || k in APP_NOTES) && v is JsonPrimitive && k in APP_TEXTS) appText(v.content, to) else fields(v, k, to) }
            }
            is JsonArray -> e.forEach { fields(it, key, to) }
            is JsonNull -> Unit
            is JsonPrimitive -> if (e.isString) field(e.content, key, to)
            else if (e.content.count(Char::isDigit) >= LONG_NUMBER && key?.let(TIME_KEY::containsMatchIn) != true) to.add(Private.Digits, e.content)
        }
    }

    /** Most likely the app's own words, but it may name somebody in the middle of a sentence. */
    private fun appText(text: String, to: StandIns) {
        shapes(text, to)
        CAPITALS.findAll(URL.replace(text, " . ")).filter { m -> text.take(m.range.first).trimEnd().lastOrNull()?.let { it.isLetterOrDigit() || it == ',' } == true }
            .forEach { person(to, it.value) }
    }

    private fun field(value: String, key: String?, to: StandIns) {
        val inner = json(value)
        if (inner != null) return fields(inner, key, to)
        UNTRUSTED.find(value)?.let { return field(it.groupValues[1], key, to) }
        val k = key.orEmpty()
        when {
            k in PLAIN_KEYS -> return
            key != null && Redactor.secretName(k) && value.length >= 4 -> to.add(Private.Secret, value)
            k.lowercase() in NAME_KEYS -> person(to, value)
            k.lowercase() in FILE_KEYS -> value.substringAfterLast('/').let { if (!plain(it)) to.add(Private.File, it) }
        }
        shapes(value, to)
        if (URL.matches(value.trim()) || k.lowercase() in NAME_KEYS || k.lowercase() in FILE_KEYS) return
        if (PACKAGE.matches(value)) return
        if (k.lowercase() in TEXT_KEYS) { value.lines().forEach { if (!plain(it) && !APP_LINE.matches(it)) to.add(Private.Text, it) } } else own(value, to)
    }

    private fun person(to: StandIns, value: String) {
        if (value.isBlank() || PACKAGE.matches(value) || plain(value)) return
        to.add(Private.Name, value)
        val parts = WORD.findAll(value).map(MatchResult::value).toList()
        if (parts.size in 2..4) parts.filter { it.length >= 3 && it.lowercase() !in PlainWords.ALL }.forEach { to.add(Private.Name, it) }
    }

    private fun plain(value: String) = WORD.findAll(value).all { it.value.lowercase() in kept }

    /** Text of the user or the model: names are guessed from capital letters, and quoted text is somebody's message. */
    private fun own(text: String, to: StandIns) {
        shapes(text, to)
        QUOTED.findAll(text).map { m -> m.groupValues.drop(1).first(String::isNotEmpty) }.filterNot(::plain).forEach { to.add(Private.Text, it) }
        val rest = URL.replace(QUOTED.replace(text, " . "), " . ")
        CAPITALS.findAll(rest).forEach { m ->
            // "Ask Alex" starts with a plain word: only what is left of it is a name.
            val words = m.value.split(' ').dropWhile { it.lowercase() in kept }.dropLastWhile { it.lowercase() in kept }
            if (words.isNotEmpty()) person(to, words.joinToString(" "))
        }
    }

    private fun shapes(text: String, to: StandIns) {
        (Redactor.KEYS + TOKENS).forEach { re -> re.findAll(text).forEach { to.add(Private.Secret, it.value) } }
        LONG.findAll(text).filter { m -> m.value.any(Char::isUpperCase) && m.value.any(Char::isLowerCase) && m.value.any(Char::isDigit) }
            .forEach { to.add(Private.Secret, it.value) }
        EMAIL.findAll(text).forEach { to.add(Private.Email, it.value) }
        URL.findAll(text).forEach { m -> if (HAS_PATH.containsMatchIn(m.value)) to.add(Private.Address, m.value) }
        NUMBER.findAll(text).filter { m -> m.value.count(Char::isDigit) >= LONG_NUMBER && !DATE.containsMatchIn(m.value) }
            .forEach { to.add(Private.Digits, it.value) }
        codes(text, to)
    }

    /** What the app itself would hide from the model as a code or password. */
    private fun codes(text: String, to: StandIns) {
        val hidden = SecretText().hide(text)
        if (hidden == text) return
        val left = TOKEN.findAll(hidden).map(MatchResult::value).toSet()
        TOKEN.findAll(text).map(MatchResult::value).filter { it !in left }.forEach { v ->
            if (v.all(Char::isDigit)) to.add(Private.Digits, v) else to.add(Private.Secret, v)
        }
    }

    // Texts that arrive bit by bit or are cut short

    /** Everything that was shown of each answer, one text per streamed piece. */
    private fun shownTexts(lines: List<JsonObject>): Map<Int, List<String>> {
        val out = LinkedHashMap<Int, MutableList<String>>()
        lines.filter { it.type == Recording.PIECE }.forEach { l ->
            val texts = out.getOrPut(l.call ?: 0) { mutableListOf() }
            texts += l.str("text") ?: (texts.lastOrNull().orEmpty() + l.str("add").orEmpty())
        }
        return out
    }

    /** An answer that broke off can end in the middle of a name, which is then no longer found. Such a text is replaced as a whole. */
    private fun halfReplies(lines: List<JsonObject>, shown: Map<Int, List<String>>, to: StandIns) {
        val answered = lines.filter { it.type == Recording.REPLY }.mapNotNull { it.call }.toSet()
        shown.filterKeys { it !in answered }.values.mapNotNull { it.lastOrNull() }.forEach { text ->
            own(text, to)
            val half = to.values.any { v -> (v.length - 1 downTo 2).any { n -> text.endsWith(v.take(n), ignoreCase = true) } }
            if (half) to.add(Private.Text, text)
        }
    }

    private fun cleanPieces(texts: List<String>, standIns: StandIns): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < texts.size) {
            // Pieces that grow belong together. The longest of them shows which words were only half there.
            var last = i
            while (last + 1 < texts.size && texts[last + 1].startsWith(texts[last])) last++
            val (clean, cuts) = standIns.apply(texts[last], (i..last).map { texts[it].length })
            cuts.forEach { out += clean.take(it) }
            i = last + 1
        }
        return out
    }

    /** The app shortens long texts in some places. The beginning and the end of a private text are private too. */
    private fun shortened(lines: List<JsonObject>, to: StandIns) {
        val long = to.values.filter { it.length >= 2 * SNIPPET }
        if (long.isEmpty()) return
        val bits = LinkedHashSet<Pair<String, String>>()
        fun look(e: JsonElement) {
            when (e) {
                is JsonObject -> e.values.forEach(::look)
                is JsonArray -> e.forEach(::look)
                is JsonPrimitive -> if (e.isString && e.content.length >= SNIPPET) long.forEach { v ->
                    val head = e.content.indexOf(v.take(SNIPPET))
                    if (head >= 0) bits += v to v.commonPrefixWith(e.content.substring(head))
                    val tail = e.content.indexOf(v.takeLast(SNIPPET))
                    if (tail >= 0) bits += v to v.commonSuffixWith(e.content.substring(0, tail + SNIPPET))
                }
            }
        }
        lines.forEach(::look)
        bits.forEach { (whole, part) -> to.addPart(whole, part) }
    }

    // Replacing

    /** [ownKeys]: the fields of a line itself are named by the recorder. Deeper down a name can be a key as well. */
    private fun replaced(o: JsonObject, by: StandIns, ownKeys: Boolean): JsonObject = JsonObject(o.entries.associate { (k, v) ->
        when {
            ownKeys && k in LINE_KEYS -> k to v
            ownKeys && k == "system" && v is JsonPrimitive -> k to JsonPrimitive(by.apply(v.content, spelling = true))
            ownKeys && (k == "tools" || k == "system") -> k to v
            else -> (if (ownKeys) k else by.apply(k, spelling = true)) to replaced(v, by, k)
        }
    })

    private fun replaced(e: JsonElement, by: StandIns, key: String?): JsonElement = when (e) {
        is JsonObject -> replaced(e, by, ownKeys = false)
        is JsonArray -> JsonArray(e.map { replaced(it, by, key) })
        is JsonNull -> e
        is JsonPrimitive -> when {
            e.isString -> if (key in PLAIN_KEYS) e else JsonPrimitive(by.apply(e.content))
            e.content.count(Char::isDigit) >= LONG_NUMBER && key?.let(TIME_KEY::containsMatchIn) != true ->
                by.apply(e.content).let { it.toLongOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(it) }
            else -> e
        }
    }

    private companion object {
        const val LONG_NUMBER = 7
        const val SNIPPET = 12
        val LINE_KEYS = setOf("type", "call", "in", "model", "stream", "kept", "stop", "usage", "label", "capabilities", "version", "changes", "afterMs",
            "port", "notKept", "reads", "pictures", "pictureIds", "frame", "followUpTools", "of", "kind", "state", "committed", "changed")

        /** Fields whose values the app or the phone makes and code compares. */
        val PLAIN_KEYS = setOf("sha", "role", "author", "use", "resultOf", "id", "ref", "snapshotId", "mime", "status", "op", "tool", "kind", "failure", "code", "state", "states")
        val NAME_KEYS = setOf("contact", "contacts", "sender", "chat", "chatname", "from", "to", "recipient", "recipients", "participants", "participant", "account",
            "accounts", "user", "username", "nickname", "displayname", "owner", "person", "people", "target", "member", "members", "group", "channel", "handle")
        val TEXT_KEYS = setOf("text", "name", "body", "message", "content", "preview", "snippet", "subject", "title", "quote", "note", "caption", "comment",
            "query", "description", "address", "label", "item", "hint", "summary", "output", "transcript")
        val FILE_KEYS = setOf("path", "file", "filename", "files", "paths")

        /** Next to an error these are the app's own words about it. */
        val APP_TEXTS = setOf("message", "hint", "advice", "note", "instruction", "cause", "error", "reason", "nudge")
        val PACKAGE_KEYS = setOf("packageName", "currentApp", "foregroundApp", "app")

        /** These are the app's own words without an error as well. */
        val APP_NOTES = setOf("hint", "advice", "note", "instruction", "cause", "nudge")

        val UNTRUSTED = Regex("<untrusted[^>]*>\\n?(.*?)\\n?</untrusted>", RegexOption.DOT_MATCHES_ALL)

        /** The phone tools put this line above what they read. */
        val APP_LINE = Regex("Current app: [a-z][a-z0-9_]*(?:\\.[a-zA-Z0-9_]+)+")
        val TIME_KEY = Regex("(?:at|ms|time|date|bytes|size|chars|length|tokens|used|limit)$", RegexOption.IGNORE_CASE)
        val WORD = Regex("[\\p{L}\\p{M}']+")
        val TOKEN = Regex("[^\\s\"'“”,;:()\\[\\]{}<>]+")
        val CAPITALS = Regex("(?<![\\p{L}\\p{N}@_./-])\\p{Lu}[\\p{L}\\p{M}'-]+(?: \\p{Lu}[\\p{L}\\p{M}'-]+)*")
        val QUOTED = Regex("\"([^\"\\n]{2,})\"|“([^”\\n]{2,})”|«([^»\\n]{2,})»|(?<![\\p{L}\\p{N}])'([^'\\n]{2,})'(?![\\p{L}\\p{N}])|‘([^’\\n]{2,})’")
        val PACKAGE = Regex("[a-z][a-z0-9_]*(?:\\.[a-zA-Z0-9_]+)+")
        val EMAIL = Regex("[\\p{L}\\p{N}._%+-]+@[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)+")
        val URL = Regex("(?:https?|tel|mailto|sms|content|file)://[^\\s\"'<>\\\\)\\]]+", RegexOption.IGNORE_CASE)
        val HOST = Regex("^https?://(?:[^/@?#]*@)?([^/:?#]+)", RegexOption.IGNORE_CASE)
        val HAS_PATH = Regex("^[a-z]+://[^/?#]*[/?#].+", RegexOption.IGNORE_CASE)
        val NUMBER = Regex("(?<![\\p{L}\\p{N}_.@/-])(?:\\+|\\()?\\d(?:[ ()./-]{0,2}\\d){6,}(?![\\p{L}\\p{N}_])")
        val DATE = Regex("(?<!\\d)(?:19|20)\\d\\d[-/.]\\d{1,2}[-/.]\\d{1,2}(?!\\d)|(?<!\\d)\\d{1,2}[-/.]\\d{1,2}[-/.](?:19|20)\\d\\d(?!\\d)")
        val LONG = Regex("[A-Za-z0-9_+=-]{32,}")
        val TOKENS = listOf(Regex("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}"))
    }
}

/** Words that name nobody: buttons and labels code looks for, and words sentences start with. */
internal object PlainWords {
    val ALL: Set<String> = """
        a about account accept actions add after agree all allow already also always an and android any app apps are as ask at audio away back battery be
        bluetooth book browser but button buy by call camera can cancel card cart change chat chats check checkout choose clear click clock close code
        comment confirm contact contacts continue copy could create date day days delete deny details did dismiss do does done download each edit
        email enable enter error every ezer failed favorites file files filter find finish finished first for forward found friday from gallery get
        give go help here hide his her home hour hours how i if image images in inbox info install into is it its item items join keep last later
        learn let like link list loading log login logout look make manage map maps me menu message messages minute minutes monday month more music
        my name network new next no none not note nothing notifications now of off ok okay on once one only open opened or order other our out page
        paste pay payment phone photo photos place play please post price privacy product products profile purchase read recent refresh reject remove reply
        report reset result results retry return save saturday saved schedule screen search see select send sent set settings share shop show sign skip
        sms so some sound start status stop storage store submit subscribe subtotal sunday sure system tap task text thank thanks that the their them
        then there these they this thursday time title to today tomorrow total transfer try tuesday turn two type undo unknown up update use user
        version video videos view wait was wednesday web website week we wi-fi wifi wi fi will with write wrote yes yesterday you your
        when what which who whom whose why where how whether while until since because before between both been being were would should may might must shall
        looking let's i'll i'm it's don't doesn't can't won't isn't there's that's i've you're found nothing sorry ok sending opening searching
        checking reading typing tapping waiting done look again every everything something someone anyone january february march april may june july
        august september october november december mon tue wed thu fri sat sun am pm utc ezer's model tool tools screen screens true false null
    """.trim().split(Regex("\\s+")).toSet()
}
