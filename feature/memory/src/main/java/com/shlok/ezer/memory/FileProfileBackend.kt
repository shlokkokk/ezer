package com.shlok.ezer.memory

import com.shlok.ezer.core.learn.memory.ProfileBackend
import com.shlok.ezer.core.learn.memory.ProfileEntry
import com.shlok.ezer.core.workspace.AtomicFiles
import com.shlok.ezer.settings.KeyCipher
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

class FileProfileBackend(private val file: File, private val cipher: KeyCipher) : ProfileBackend {
    private val codec = ListSerializer(ProfileEntry.serializer())

    @Synchronized override fun read(): List<ProfileEntry> =
        if (!file.exists()) emptyList() else Json.decodeFromString(codec, cipher.decrypt(file.readBytes()).toString(Charsets.UTF_8))

    @Synchronized override fun write(entries: List<ProfileEntry>) {
        file.parentFile.mkdirs()
        AtomicFiles.write(file, cipher.encrypt(Json.encodeToString(codec, entries).toByteArray(Charsets.UTF_8)), durable = false)
    }
}
