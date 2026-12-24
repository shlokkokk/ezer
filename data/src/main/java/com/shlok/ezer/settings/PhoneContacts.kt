package com.shlok.ezer.settings

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.diag.EzerLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The contacts of this phone that have a number. They are read when they are needed and not kept. */
class PhoneContacts(private val context: Context) {
    val allowed: Boolean get() = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Empty when Ezer may not read them or the phone cannot give them. */
    suspend fun all(): List<Person> = withContext(Dispatchers.IO) {
        if (!allowed) return@withContext emptyList()
        try {
            read()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EzerLog.w(TAG, "could not read the contacts", e)
            emptyList()
        }
    }

    suspend fun photo(person: Person): Bitmap? = withContext(Dispatchers.IO) {
        val id = person.contact?.toLongOrNull()?.takeIf { allowed } ?: return@withContext null
        runCatching {
            ContactsContract.Contacts.openContactPhotoInputStream(context.contentResolver, ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id))
                ?.use(BitmapFactory::decodeStream)
        }.getOrNull()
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

    private companion object { const val TAG = "PhoneContacts" }
}
