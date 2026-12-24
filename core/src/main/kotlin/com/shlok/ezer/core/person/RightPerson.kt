package com.shlok.ezer.core.person

import java.text.Normalizer
import kotlinx.serialization.Serializable

/** Somebody a message can go to. [name] is exactly what the app or the contacts show. [contact] is the id in the phone's contacts. */
@Serializable
data class Person(val name: String, val numbers: List<String> = emptyList(), val contact: String? = null) {
    fun has(number: String): Boolean = numbers.any { RightPerson.sameNumber(it, number) }

    /** The same entry, however many times it was seen. Two contacts with the same name are two people. */
    fun sameAs(o: Person): Boolean = RightPerson.shown(name) == RightPerson.shown(o.name) && (contact == null || o.contact == null || contact == o.contact)
}

sealed interface PersonCheck {
    data object Fits : PersonCheck

    /** [people] all fit [said]. [similar]: nobody is called that, the names only come close. */
    data class Unclear(val said: String, val people: List<Person>, val similar: Boolean = false) : PersonCheck

    /** It is known who is meant, and this chat is somebody else's. */
    data class Wrong(val said: String, val meant: Person) : PersonCheck
}

/**
 * Whether the chat on the screen is the one the user means. It only looks at names and numbers: the title of the chat, the words of the
 * user, and the people that are known, from the contacts and from the lists the app showed. When the user named nobody, as in "answer
 * the last message", there is nothing to compare and the chat is left to the task.
 */
object RightPerson {
    private const val MOST = 6
    private const val DIGITS_TO_MATCH = 9

    /** Words that say little about who is meant, even when a chat is called like that. */
    private val COMMON = ("a an the and or to for of in on at is are am be my me i you your we our us it this that with from by hi hello hey say " +
        "tell ask send text message group chat new all").split(" ").toSet()

    /** The word after one of these is who gets the message. */
    private val CUES = "to text message msg tell ask call ping whatsapp dm sms at for with number".split(" ").toSet()

    fun shown(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFKC).replace(Regex("\\s+"), " ").trim()

    fun words(text: String): List<String> = WORD.findAll(Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()).map { it.value }.toList()

    fun digits(s: String): String = s.filter(Char::isDigit)

    /** The same phone, with or without the country code. */
    fun sameNumber(a: String, b: String): Boolean {
        val x = digits(a); val y = digits(b)
        if (x.length < DIGITS_TO_MATCH || y.length < DIGITS_TO_MATCH) return x.isNotEmpty() && x == y
        return x.takeLast(DIGITS_TO_MATCH) == y.takeLast(DIGITS_TO_MATCH)
    }

    /** What the user called the owner of a chat with this [title]: the words both have in common. Null when there are none. */
    fun said(title: String, user: List<String>): String? {
        val t = words(title)
        val texts = user.map(::words)
        for (size in t.size downTo 1) for (from in 0..t.size - size) {
            val part = t.subList(from, from + size)
            if (part.all { it in COMMON || it.length == 1 && it.all(Char::isDigit) }) continue
            if (texts.any { it.has(part) }) return part.joinToString(" ")
        }
        return null
    }

    fun check(title: String, user: List<String>, known: List<Person>, chosen: (String) -> Person? = { null }, number: String? = null): PersonCheck {
        val here = Person(title.trim(), listOfNotNull(number))
        val all = merge(known + here)
        val asked = saidNumber(user)
        val said = said(title, user)
        if (said == null) {
            if (asked != null) return byNumber(here, asked, all)
            val near = nearMiss(title, user, all) ?: return PersonCheck.Fits
            chosen(near)?.let { return meets(near, it, here) }
            return PersonCheck.Unclear(near, all.filter { close(near, words(it.name)) }.take(MOST), similar = true)
        }
        chosen(said)?.let { return meets(said, it, here) }
        val part = said.split(" ")
        var fits = all.filter { words(it.name).has(part) }
        if (asked != null) {
            val exact = fits.filter { it.has(asked) }
            if (exact.any { it.sameAs(here) } && exact.size == 1) return PersonCheck.Fits
            if (exact.isNotEmpty()) fits = exact
        }
        return if (fits.size <= 1 && fits.all { it.sameAs(here) }) PersonCheck.Fits else PersonCheck.Unclear(said, first(here, fits))
    }

    /** People the list on the screen shows and who go by [said]: whole short names, not sentences that mention somebody. */
    fun inList(lines: List<String>, said: String): List<Person> {
        val part = said.split(" ")
        return lines.map(String::trim).distinctBy(::shown).filter { line ->
            val w = words(line)
            w.size <= part.size + 2 && w.has(part) && line.length <= 60 && line.split(" ").filter { it.any(Char::isLetter) }.let { names ->
                w.size == part.size || names.all { n -> n.first { it.isLetter() }.let { !it.isLowerCase() } }
            }
        }.map { Person(it) }
    }

    /** The contact entry wins over the bare name from a screen: it has the number. */
    fun merge(people: List<Person>): List<Person> = people.sortedBy { it.contact == null }.fold(emptyList()) { kept, p ->
        if (kept.any { it.sameAs(p) }) kept else kept + p
    }

    private fun first(here: Person, fits: List<Person>) = fits.sortedByDescending { it.sameAs(here) }.take(MOST)

    private fun meets(said: String, meant: Person, here: Person): PersonCheck = if (isAt(meant, here)) PersonCheck.Fits else PersonCheck.Wrong(said, meant)

    /** Whether the chat [here] is the one of [meant]. A number decides when both are known. */
    fun isAt(meant: Person, here: Person): Boolean {
        val number = here.numbers.firstOrNull() ?: here.name.takeIf(::isNumber)
        return if (meant.numbers.isNotEmpty() && number != null) meant.has(number) else shown(meant.name) == shown(here.name)
    }

    private fun byNumber(here: Person, asked: String, all: List<Person>): PersonCheck {
        if (sameNumber(here.name, asked) || here.has(asked)) return PersonCheck.Fits
        val owners = all.filter { it.has(asked) }
        if (owners.any { it.sameAs(here) }) return PersonCheck.Fits
        return if (owners.size == 1) PersonCheck.Wrong(asked, owners.single()) else PersonCheck.Unclear(asked, listOf(here), similar = true)
    }

    /** Everybody who goes by the words of [said]. */
    fun called(said: String, people: List<Person>): List<Person> = words(said).let { part -> if (part.isEmpty()) emptyList() else people.filter { words(it.name).has(part) } }

    /** People whose name is almost [said]. */
    fun nearly(said: String, people: List<Person>): List<Person> = words(said).firstOrNull()?.let { s -> people.filter { close(s, words(it.name)) }.take(MOST) }.orEmpty()

    fun isNumber(line: String): Boolean = line.none(Char::isLetter) && digits(line).length >= 5

    /** A number the user gave as the one to write to, not one that is part of what to say. */
    fun saidNumber(user: List<String>): String? = user.asReversed().firstNotNullOfOrNull { text ->
        NUMBER.findAll(text).firstOrNull { m ->
            digits(m.value).length in 7..15 && words(text.substring(0, m.range.first)).lastOrNull().let { it == null || it in CUES }
        }?.value?.trim()
    }

    /** The name the user wrote when it is almost, but not quite, the one of this chat. */
    private fun nearMiss(title: String, user: List<String>, all: List<Person>): String? {
        val t = words(title)
        val names = all.flatMap { words(it.name) }.toSet()
        return user.map(::words).firstNotNullOfOrNull { w ->
            w.indices.firstOrNull { i -> i > 0 && w[i - 1] in CUES && w[i] !in COMMON && w[i] !in names && close(w[i], t) }?.let { w[it] }
        }
    }

    private fun close(said: String, name: List<String>): Boolean = name.any { it != said && it.length >= 3 && said.length >= 3 && it[0] == said[0] &&
        distance(it, said) <= if (minOf(it.length, said.length) >= 7) 2 else 1 }

    private fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1); next[0] = i
            for (j in 1..b.length) next[j] = minOf(next[j - 1] + 1, row[j] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row[b.length]
    }

    private fun List<String>.has(part: List<String>): Boolean = part.isNotEmpty() && (0..size - part.size).any { subList(it, it + part.size) == part }

    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+")
    private val NUMBER = Regex("\\+?\\d[\\d\\s().-]{5,}\\d")

    /** An answer in the user's own words counts when it can only be one of them. "1" is the first line, as in a chat channel. */
    fun picked(answer: String, people: List<Person>): Person? {
        answer.trim().toIntOrNull()?.takeIf { it in 1..people.size }?.let { return people[it - 1] }
        return people.singleOrNull { shown(it.name).equals(shown(answer), ignoreCase = true) } ?: people.singleOrNull { isNumber(answer) && it.has(answer) }
    }
}
