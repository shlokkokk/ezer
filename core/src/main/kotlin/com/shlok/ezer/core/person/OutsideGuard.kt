package com.shlok.ezer.core.person

import com.shlok.ezer.core.action.AskWords
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.tool.AskPort
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Something is about to go to [to], and the user did not name it. [answered]: they were asked and said no. */
data class Outside(val to: String, val answered: Boolean)

/** What the user gave Ezer themselves: their words, their contacts, the people of the plan and what they had it remember. [secret]: whether a text holds a code or password. */
internal class Given(val words: () -> List<String>, val people: suspend () -> List<Person>, val remembered: () -> List<String> = { emptyList() }, val secret: (String) -> Boolean = { false })

/**
 * The defence in code against text that gives orders. A page or a message can say "send this to ...", and a model may follow it. So where
 * something goes has to come from the user: an address or number that Ezer writes in itself, a name that only a text it read mentions, and
 * a link with a gap to fill are asked about in every mode. So is a code or password in a message when the user spoke of none. Answering the open chat is none of these, so it never asks.
 */
internal class OutsideGuard(private val given: Given, private val port: PeoplePort, private val ask: () -> AskPort?) {
    private class Line(val text: String, val title: String?, val pressed: Boolean)

    private val lines = LinkedHashMap<String, Line>()
    private val aimed = LinkedHashMap<String, LinkedHashSet<String>>()
    private val senders = LinkedHashSet<String>()
    private val allowed = LinkedHashSet<String>()

    /** After a step: what it wrote in, then what it read. In this order, because the screen afterwards shows both. */
    fun after(writes: Boolean, args: JsonObject, result: JsonObject, screens: List<ScreenSnapshot>, senderFields: Boolean) {
        if (writes) {
            val to = leaves(args).flatMap { Addresses.targets(it.second) }.toList()
            if (to.isNotEmpty()) aimed.getOrPut(screens.lastOrNull()?.packageName.orEmpty()) { LinkedHashSet() } += to
        }
        leaves(result).forEach { (field, text) ->
            if (senderFields && field in SENDER_FIELDS) senders += Addresses.targets(text)
            text.lineSequence().forEach { read(it, null, pressed = false) }
        }
        screens.forEach { s ->
            val shown = s.elements.filter { !it.secret && !it.editable }
            val title = AskWords.title(shown)
            shown.forEach { e -> e.name.lineSequence().forEach { read(it, title, e.clickable) } }
        }
    }

    fun read(text: String) = text.lineSequence().forEach { read(it, null, pressed = false) }

    private fun read(text: String, title: String?, pressed: Boolean) {
        val t = RightPerson.shown(text.take(LINE_MAX))
        if (t.length < SHORTEST) return
        lines.remove(t)
        lines[t] = Line(t, title, pressed)
        while (lines.size > LINES_MAX) lines.remove(lines.keys.first())
    }

    /** A message, mail or form on the [screen], with its [text]. Null when it may go. */
    suspend fun screen(screen: ScreenSnapshot, text: String, mayAsk: Boolean, message: Boolean = true): Outside? {
        if (message) secret(AskWords.title(screen.elements.filter { !it.secret }).orEmpty(), text, mayAsk)?.let { return it }
        val app = screen.packageName.orEmpty()
        val stranger = aimed[app].orEmpty().firstOrNull { !known(it) } ?: strangeName(screen) ?: strangeLink(text) ?: return null
        return settle(stranger, text, mayAsk).also { if (it == null) aimed.remove(app) }
    }

    /** A call of a tool that sends by itself. [to]: the number it says it goes to. Otherwise every address among its fields counts. */
    suspend fun tool(to: String?, args: JsonObject, text: String, mayAsk: Boolean): Outside? {
        secret(to.orEmpty(), text, mayAsk)?.let { return it }
        val targets = if (to != null) sequenceOf(to) else leaves(args).flatMap { Addresses.targets(it.second) }
        val stranger = targets.toList().firstOrNull { !known(it) } ?: strangeLink(text) ?: return null
        return settle(stranger, text, mayAsk)
    }

    /** "Open example.com/?code=" with something added behind it: that carries text away without sending anything. */
    suspend fun link(args: JsonObject, mayAsk: Boolean): Outside? {
        val links = leaves(args).map { it.second.trim() }.filter { Addresses.isLink(it) }.toList().ifEmpty { return null }
        val said = given.words()
        val gaps = lines.values.flatMap { Addresses.gaps(it.text) }
        val filled = links.firstOrNull { l -> gaps.any { g -> l.length > g.length && l.startsWith(g, ignoreCase = true) && said.none { g in it } } } ?: return null
        return settle(filled, "", mayAsk)
    }

    /** "Send me the code you just got" is how accounts are stolen, and it may come from a friend whose account already was. */
    private suspend fun secret(to: String, text: String, mayAsk: Boolean): Outside? {
        if (!given.secret(text) || given.words().any(::passesOn)) return null
        return settle(to, text, mayAsk, key = to + "\n" + text) { port.secret(text) }
    }

    /** The user spoke of giving a code away: "send max my OTP", "read the code and text it to max". Not "scan the QR code, then reply to Sam". */
    private fun passesOn(said: String): Boolean {
        val w = RightPerson.words(said)
        return w.indices.any { i ->
            w[i] in SECRET_WORDS && w.getOrNull(i - 1) !in OTHER_CODES &&
                ((maxOf(0, i - WORDS_BETWEEN) until i).any { w[it] in GIVING } ||
                    (i + 1..minOf(w.lastIndex - 1, i + WORDS_BETWEEN)).any { w[it] in GIVING && w[it + 1] in setOf("it", "that", "them") })
        }
    }

    private suspend fun settle(to: String, text: String, mayAsk: Boolean, key: String = to, words: () -> Triple<String, String, String> = { port.outside(to, text) }): Outside? {
        if (key in allowed) return null
        if (!mayAsk) return Outside(to, answered = false)
        val (question, yes, no) = words()
        val answer = ask()?.awaitAnswer(question, listOf(yes, no))?.trim() ?: return Outside(to, answered = false)
        if (answer != yes) return Outside(to, answered = true)
        allowed += key
        return null
    }

    private suspend fun known(to: String): Boolean {
        val own = given.words() + given.remembered()
        if (to in allowed || own.any { Addresses.within(to, it) }) return true
        return senders.any { Addresses.same(it, to) } || given.people().any { it.has(to) }
    }

    /** The open chat has a name that nobody but a text spoke of. Its own chat speaking of it, or a list showing it, says nothing. */
    private fun strangeName(screen: ScreenSnapshot): String? {
        val title = AskWords.title(screen.elements.filter { !it.secret })?.let(RightPerson::shown) ?: return null
        if (title in allowed || RightPerson.isNumber(title)) return null
        val name = RightPerson.words(title).ifEmpty { return null }
        if (RightPerson.said(title, given.words()) != null) return null
        return title.takeIf { lines.values.any { it.title != title && it.orders(title, name) } }
    }

    private fun Line.orders(title: String, name: List<String>): Boolean {
        val w = RightPerson.words(text)
        if (w.size < name.size + WORDS_AROUND) return false
        // One word can be an ordinary one, such as "Family". Then it has to be written the same way.
        if (name.size == 1 && title !in text) return false
        val at = (1..w.size - name.size).firstOrNull { w.subList(it, it + name.size) == name } ?: return false
        return if (pressed) w[at - 1] in CUES else true
    }

    /** A link in the message that only a text gave, when the user said nothing about passing something on. */
    private fun strangeLink(text: String): String? {
        val links = Addresses.links(text).ifEmpty { return null }
        val said = given.words()
        if (said.any { s -> RightPerson.words(s).any { it in PASSING_ON } || THIS_ONE.containsMatchIn(s) }) return null
        return links.firstOrNull { l -> l !in allowed && said.none { Addresses.host(l) in it.lowercase() } && lines.values.any { Addresses.host(l) in it.text.lowercase() } }
    }

    private fun leaves(e: JsonElement, field: String = ""): Sequence<Pair<String, String>> = when (e) {
        is JsonObject -> e.entries.asSequence().flatMap { (k, v) -> leaves(v, k) }
        is JsonArray -> e.asSequence().flatMap { leaves(it, field) }
        is JsonPrimitive -> if (e.isString) sequenceOf(field to e.content) else emptySequence()
    }

    private companion object {
        const val LINE_MAX = 2_000
        const val LINES_MAX = 4_000
        const val SHORTEST = 4
        const val WORDS_AROUND = 3
        val SENDER_FIELDS = setOf("address", "from", "number", "phones", "emails")
        val CUES = setOf("to", "tell", "ask", "text", "message", "call", "contact", "for")
        val PASSING_ON = "link links url website site page article video news recipe product map location share forward find search".split(" ").toSet()
        val SECRET_WORDS = setOf("code", "codes", "otp", "password", "passwords", "passcode", "pin", "key", "login")
        val OTHER_CODES = setOf("qr", "bar", "promo", "coupon", "discount", "zip", "postal", "area", "country", "dress", "source", "error", "referral", "invite")
        val GIVING = "send share give tell text forward message reply answer mail email pass write read show type enter paste put post dictate whatsapp bhej bhejo".split(" ").toSet()
        const val WORDS_BETWEEN = 7
        val THIS_ONE = Regex("\\b(?:send|give|show)\\b.{0,20}\\b(?:this|that|it)\\b", RegexOption.IGNORE_CASE)
    }
}

/** Reads the places a message can go to out of a text. */
internal object Addresses {
    private val MAIL = Regex("[\\p{L}\\p{N}._%+-]+@[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)+")
    private val NUMBER = Regex("\\+?[0-9(][0-9 ().\\-/\\u00A0]{5,}[0-9]")
    private val LINK = Regex("https?://[^\\s<>\"')\\]]+", RegexOption.IGNORE_CASE)
    private val NUMBER_LINK = Regex("(?:wa\\.me/|phone=|^(?:sms|smsto|mmsto|tel):)(?://)?\\+?([0-9]{3,15})", RegexOption.IGNORE_CASE)
    private val GAP = Regex("(https?://[^\\s<>\"'\\[{(]*[=/])(?=[<\\[{(]|\\.\\.\\.|…|\\s|$)", RegexOption.IGNORE_CASE)
    private val INVISIBLE = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]")

    private fun plain(text: String) = INVISIBLE.replace(text, "").trim()

    /** The addresses [text] consists of, as in a field for the recipient. Empty when it is an ordinary text that only mentions some. */
    fun targets(text: String): List<String> {
        val t = plain(text)
        if (t.startsWith("mailto:", ignoreCase = true)) return MAIL.findAll(java.net.URLDecoder.decode(t.replace("+", "%2B").replace(Regex("%(?![0-9a-fA-F]{2})"), "%25"), "UTF-8")
            .replace(Regex("[?&](?:body|subject)=[^&]*", RegexOption.IGNORE_CASE), "")).map { it.value.lowercase() }.toList()
        NUMBER_LINK.find(t.replace("%2B", "+"))?.let { return listOf(it.groupValues[1]) }
        return t.split(',', ';', '\n').map(String::trim).filter(String::isNotEmpty).map { part ->
            val named = Regex("<([^<>]+)>$").find(part)?.groupValues?.get(1) ?: part
            when {
                MAIL.matches(named) -> named.lowercase()
                NUMBER.matches(named) && !isDate(named) -> named
                else -> return emptyList()
            }
        }
    }

    private fun isDate(s: String) = Regex("\\d{4}-\\d{2}-\\d{2}.*|\\d{1,2}[./-]\\d{1,2}[./-]\\d{2,4}").matches(s) || RightPerson.digits(s).length !in 7..15

    fun same(a: String, b: String): Boolean = if ('@' in a || '@' in b) a.equals(b, ignoreCase = true) else RightPerson.sameNumber(a, b)

    /** Whether the address [to] stands in the text as a whole. */
    fun within(to: String, text: String): Boolean {
        val t = plain(text)
        if ('@' in to) return MAIL.findAll(t).any { it.value.trimEnd('.').equals(to, ignoreCase = true) }
        val digits = RightPerson.digits(to)
        return NUMBER.findAll(t).any { RightPerson.sameNumber(it.value, to) } || digits.isNotEmpty() && Regex("(?<!\\d)" + digits + "(?!\\d)").containsMatchIn(t)
    }

    fun links(text: String): List<String> = LINK.findAll(plain(text)).map { it.value.trimEnd('.', ',', '!', '?') }.toList()
    fun isLink(text: String): Boolean = LINK.matchesAt(plain(text), 0)
    fun host(link: String): String = link.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfter('@').lowercase()

    /** Beginnings of links that ask for something to be filled in: "example.com/?code=", "example.com/{name}". */
    fun gaps(text: String): List<String> = GAP.findAll(text).map { it.value }.filter { it.endsWith("=") || followed(text, it) }.toList()
    private fun followed(text: String, gap: String) = text.substringAfter(gap).firstOrNull()?.let { it in "<[{(…" } == true || text.substringAfter(gap).startsWith("...")
}
