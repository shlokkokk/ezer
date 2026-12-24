package com.shlok.ezer.task

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.Phone
import com.shlok.ezer.core.person.Chosen
import com.shlok.ezer.core.person.PeoplePort
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.settings.ChosenPeople
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The contacts of this phone. Nothing of it leaves the phone unless two people fit and the user is asked which one. */
internal class AndroidPeople(private val context: Context, private val chosen: ChosenPeople = ChosenPeople.get(context)) : PeoplePort {
    override suspend fun contacts(): List<Person> = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return@withContext emptyList()
        try {
            read()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The names on the screen still count, so a message is held back when two of them fit.
            EzerLog.w(TAG, "could not read the contacts", e)
            emptyList()
        }
    }

    private fun read(): List<Person> {
        val people = LinkedHashMap<String, Person>()
        context.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER), null, null, "${Phone.DISPLAY_NAME} ASC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val number = c.getString(2)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val known = people[id]
                if (known == null) people[id] = Person(name, listOf(number), id)
                else if (!known.has(number)) people[id] = known.copy(numbers = known.numbers + number)
            }
        }
        return people.values.toList()
    }

    override fun remembered(said: String, app: String): Chosen? = chosen.find(said, app)
    override fun remember(said: String, app: String, chosen: Chosen) = this.chosen.remember(said, app, chosen)

    override fun question(said: String, similar: Boolean, text: String): String {
        val which = if (similar) S.taskEngine.personSimilar(name = said) else S.taskEngine.personWhich(name = said)
        return if (text.isBlank()) which else which + "\n\n" + S.taskEngine.personText(text = text)
    }

    override fun option(person: Person): String = listOfNotNull(person.name, person.numbers.firstOrNull()?.takeIf { it != person.name }).joinToString(" · ")
    override val nobody: String get() = S.taskEngine.personNobody

    private companion object { const val TAG = "AndroidPeople" }
}
