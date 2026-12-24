package com.shlok.ezer.core.person

import com.shlok.ezer.core.action.AskWords
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.tool.AskPort
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** [Go]: this chat is the right one. [Go.chose]: the user was asked just now, with the whole text in front of them. [Go.planned]: it is one of the plan. */
sealed interface PersonVerdict {
    data class Go(val chose: Boolean = false, val planned: Boolean = false) : PersonVerdict
    data class Elsewhere(val said: String, val meant: Person) : PersonVerdict
    data class Unknown(val said: String, val people: List<Person>, val answer: String?) : PersonVerdict
}

/**
 * Makes sure a message goes to the person the user means, for one task. The model opens the chat; this decides whether it is the right one,
 * from the names alone, in every approval mode. See [RightPerson].
 */
internal class PersonGuard(private val port: PeoplePort, private val words: () -> List<String>, private val earlier: () -> List<String>,
    private val plan: List<Person> = emptyList(), private val ask: () -> AskPort?) {
    private var contacts: List<Person>? = null
    private val seen = LinkedHashMap<String, LinkedHashSet<String>>()
    private val chosen = HashMap<Pair<String, String>, Person>()
    private val asked = HashMap<Pair<String, String>, Int>()

    /** The numbers that were opened or shown, newest last. The only way to tell two contacts with the same name apart. */
    private val numbers = ArrayDeque<String>()

    /** After each step: who is on the screens, and which number a link opened. */
    fun after(screens: List<ScreenSnapshot>, args: JsonObject) {
        saw(screens)
        args.values.mapNotNull { v -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content }
            .filter { "wa.me/" in it || "phone=" in it || it.startsWith("sms") || it.startsWith("tel:") }.forEach(::opened)
    }

    fun opened(link: String) {
        LINK_NUMBER.findAll(link.substringBefore("text=")).map { it.value }.maxByOrNull(String::length)?.let(::noteNumber)
    }

    private fun noteNumber(line: String) {
        numbers += line
        while (numbers.size > NUMBERS_MAX) numbers.removeFirst()
    }

    /** Remembers the names a screen shows, so that people who are not in the contacts count too. */
    fun saw(screens: List<ScreenSnapshot>) = screens.forEach { s ->
        val lines = seen.getOrPut(s.packageName ?: return@forEach) { LinkedHashSet() }
        s.elements.filter { !it.editable && !it.secret && it.name.length in 1..LINE_MAX }.map { it.name.trim() }.forEach {
            lines += it
            if (RightPerson.isNumber(it) && RightPerson.digits(it).length >= 7) noteNumber(it)
        }
        while (lines.size > LINES_MAX) lines.remove(lines.first())
    }

    /** [mayAsk]: false inside a batch or a script, where no question can be shown. */
    suspend fun check(screen: ScreenSnapshot, text: String, mayAsk: Boolean): PersonVerdict {
        val title = AskWords.title(screen.elements.filter { !it.secret }) ?: return PersonVerdict.Go()
        val app = screen.packageName.orEmpty()
        saw(listOf(screen))
        return check(title, null, app, text, mayAsk)
    }

    /** A message or call that goes straight to a [number]. */
    suspend fun check(number: String, app: String, text: String, mayAsk: Boolean): PersonVerdict {
        val owner = all().firstOrNull { it.has(number) }
        return check(owner?.name ?: number, number, app, text, mayAsk)
    }

    private suspend fun check(title: String, number: String?, app: String, text: String, mayAsk: Boolean): PersonVerdict {
        // "Tell him I am late": who that is was said before. Only the name counts from there, not a number.
        val now = words()
        val user = if (RightPerson.said(title, now) == null) earlier().filter { RightPerson.said(title, listOf(it)) != null }.ifEmpty { now } else now
        val known = known(title, user, app)
        val here = Person(title, listOfNotNull(number))
        planned(here, RightPerson.said(title, user), known)?.let { return it }
        when (val first = RightPerson.check(title, user, known, { chosen[it to app] }, number)) {
            PersonCheck.Fits -> {
                val said = RightPerson.said(title, user)
                val meant = said?.let { chosen[it to app] } ?: return PersonVerdict.Go()
                return if (proved(meant, here, known)) PersonVerdict.Go() else PersonVerdict.Elsewhere(said, meant)
            }
            is PersonCheck.Wrong -> return PersonVerdict.Elsewhere(first.said, first.meant)
            is PersonCheck.Unclear -> {
                val before = port.remembered(first.said, app)?.takeIf { c -> first.people.all { p -> c.among.any { it.sameAs(p) } } }
                // Only an open chat that is the remembered one goes through. Any other may be on purpose: "the other Pari".
                if (before != null && RightPerson.isAt(before.person, here) && proved(before.person, here, known)) return PersonVerdict.Go()
                val key = first.said to app
                if (!mayAsk || asked.merge(key, 1, Int::plus)!! > ASK_MOST) return PersonVerdict.Unknown(first.said, first.people, null)
                val lines = first.people.associateBy(port::option)
                val answer = ask()?.awaitAnswer(port.question(first.said, first.similar, text), lines.keys.toList() + port.nobody)?.trim()
                val person = answer?.let { a -> lines[a] ?: named(a, first.people) } ?: return PersonVerdict.Unknown(first.said, first.people, answer)
                chosen[key] = person
                port.remember(first.said, app, Chosen(person, first.people))
                return if (RightPerson.isAt(person, here) && proved(person, here, known)) PersonVerdict.Go(chose = true) else PersonVerdict.Elsewhere(first.said, person)
            }
        }
    }

    /** What the plan says about this chat. Null when it says nothing, as for a group the task also names. */
    private fun planned(here: Person, said: String?, known: List<Person>): PersonVerdict? {
        if (plan.isEmpty()) return null
        if (plan.any { RightPerson.isAt(it, here) && proved(it, here, known) }) return PersonVerdict.Go(planned = true)
        val meant = said?.let { RightPerson.called(it, plan).firstOrNull() }
            // A number without a name can belong to any name in the task, and a chat the task does not name must be of the plan.
            ?: plan.firstOrNull { RightPerson.isNumber(it.name) }
            ?: plan.first().takeIf { said == null && known.any { p -> p.contact != null && RightPerson.isAt(p, here) } }
        return meant?.let { PersonVerdict.Elsewhere(said ?: here.name, it) }
    }

    /** In a mode where every message is asked about, nobody may be there to answer when a plan runs. */
    suspend fun mayAlwaysSend(people: List<Person>): Boolean {
        val (question, yes, no) = port.alwaysSend(people)
        return ask()?.awaitAnswer(question, listOf(yes, no))?.trim() == yes
    }

    /** Who is meant by [said] in a plan that is being made. Null when that stays open. */
    suspend fun settle(said: String): Person? {
        val people = all()
        if (RightPerson.isNumber(said)) return people.filter { it.has(said) }.let { o -> o.singleOrNull()?.copy(numbers = listOf(said.trim())) ?: Person(said.trim(), listOf(said.trim())) }
        val fits = RightPerson.called(said, people)
        fits.singleOrNull()?.let { return it }
        val near = fits.ifEmpty { RightPerson.nearly(said, people) }.ifEmpty { return null }
        val lines = near.associateBy(port::option)
        val answer = ask()?.awaitAnswer(port.question(said, fits.isEmpty(), ""), lines.keys.toList() + port.nobody)?.trim() ?: return null
        return lines[answer] ?: named(answer, near) ?: answer.takeIf { RightPerson.isNumber(it) }?.let { Person(it, listOf(it)) }
    }

    /** An answer in the user's own words counts when it can only be one of them. "1" is the first line, as in a chat channel. */
    private fun named(answer: String, people: List<Person>): Person? {
        answer.toIntOrNull()?.let { return people.getOrNull(it - 1) }
        return people.singleOrNull { RightPerson.shown(it.name).equals(RightPerson.shown(answer), ignoreCase = true) }
            ?: people.singleOrNull { it.has(answer) }
    }

    /** With two contacts of the same name the title proves nothing: the number has to be the last one of theirs that was opened or shown. */
    private fun proved(meant: Person, here: Person, known: List<Person>): Boolean {
        val twins = known.filter { it.contact != meant.contact && it.contact != null && RightPerson.shown(it.name) == RightPerson.shown(meant.name) }
        if (twins.isEmpty() || meant.numbers.isEmpty() || here.numbers.isNotEmpty() || RightPerson.isNumber(here.name)) return true
        return numbers.lastOrNull { n -> meant.has(n) || twins.any { it.has(n) } }?.let(meant::has) == true
    }

    private suspend fun known(title: String, user: List<String>, app: String): List<Person> {
        val said = RightPerson.said(title, user) ?: return all()
        return all() + RightPerson.inList(seen[app].orEmpty().toList(), said)
    }

    private suspend fun all(): List<Person> = contacts ?: port.contacts().also { contacts = it }

    private companion object {
        const val LINE_MAX = 60
        const val LINES_MAX = 800
        const val NUMBERS_MAX = 60
        val LINK_NUMBER = Regex("\\d{7,15}")
        const val ASK_MOST = 3
    }
}
