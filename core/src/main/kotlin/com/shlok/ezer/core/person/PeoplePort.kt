package com.shlok.ezer.core.person

/** The people the phone knows, and how a question about them is worded. */
interface PeoplePort {
    /** Everybody in the contacts, each with all numbers. Empty when Ezer may not read them. */
    suspend fun contacts(): List<Person>

    /** Who the user meant by [said] in [app] before, and who else fitted then. */
    fun remembered(said: String, app: String): Chosen?
    fun remember(said: String, app: String, chosen: Chosen)

    /** True when nobody is there to ask, as when a plan runs at night: the task goes on and [open] waits for the user. */
    fun leavesOpen(open: OpenPerson): Boolean = false

    /** [text] is what will be sent. [similar]: nobody is called [said], the names only come close. */
    fun question(said: String, similar: Boolean, text: String): String

    /** One line for one person. Different people get different lines. */
    fun option(person: Person): String
    val nobody: String

    /** The question whether a plan may write to [people] without asking each time, then its yes and its no. */
    fun alwaysSend(people: List<Person>): Triple<String, String, String>

    /** The question whether [text] may go [to] somebody the user never named, then its yes and its no. */
    fun outside(to: String, text: String): Triple<String, String, String>

    /** The question whether a [text] with a code or password in it may go out, then its yes and its no. */
    fun secret(text: String): Triple<String, String, String>
}

/** [among]: everybody who fitted when the user chose. Somebody new who fits means asking again. */
data class Chosen(val person: Person, val among: List<Person>)
