package com.shlok.ezer.task

import android.content.Context
import com.shlok.ezer.core.person.Chosen
import com.shlok.ezer.core.person.OpenPerson
import com.shlok.ezer.core.person.PeoplePort
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.settings.ChosenPeople
import com.shlok.ezer.settings.PhoneContacts
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

/** The contacts of this phone. Nothing of it leaves the phone unless two people fit and the user is asked which one. */
internal class AndroidPeople(private val context: Context, private val chosen: ChosenPeople = ChosenPeople.get(context),
    private val leave: ((OpenPerson) -> Unit)? = null) : PeoplePort {
    override fun leavesOpen(open: OpenPerson): Boolean = leave?.invoke(open) != null

    override suspend fun contacts(): List<Person> = PhoneContacts(context).all()

    override fun remembered(said: String, app: String): Chosen? = chosen.find(said, app)
    override fun remember(said: String, app: String, chosen: Chosen) = this.chosen.remember(said, app, chosen)

    override fun question(said: String, similar: Boolean, text: String): String {
        val which = if (similar) S.taskEngine.personSimilar(name = said) else S.taskEngine.personWhich(name = said)
        return if (text.isBlank()) which else which + "\n\n" + S.taskEngine.personText(text = text)
    }

    override fun option(person: Person): String = line(person)
    override fun alwaysSend(people: List<Person>) =
        Triple(S.taskEngine.personAlways(names = people.joinToString(", ") { it.name }), S.taskEngine.personAlwaysYes, S.taskEngine.personAlwaysNo)

    override fun outside(to: String, text: String): Triple<String, String, String> {
        val question = S.taskEngine.personOutside(to = to)
        return Triple(if (text.isBlank()) question else question + "\n\n" + S.taskEngine.personText(text = text), S.taskEngine.personOutsideYes, S.taskEngine.personOutsideNo)
    }

    override fun secret(text: String): Triple<String, String, String> =
        Triple(S.taskEngine.personSecret + "\n\n" + S.taskEngine.personText(text = text), S.taskEngine.personSecretYes, S.taskEngine.personOutsideNo)

    override val nobody: String get() = S.taskEngine.personNobody

    companion object {
        fun line(person: Person): String = listOfNotNull(person.name, person.numbers.firstOrNull()?.takeIf { it != person.name }).joinToString(" · ")
    }
}
