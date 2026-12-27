package com.shlok.ezer.memory

import com.shlok.ezer.core.engine.memory.ProfileBackend
import com.shlok.ezer.core.engine.memory.ProfileEntry
import com.shlok.ezer.core.engine.workspace.DamagedFiles
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.settings.KeyCipher
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

class FileProfileBackend(private val file: File, private val cipher: KeyCipher) : ProfileBackend {
    private val codec = ListSerializer(ProfileEntry.serializer())

    /** A file that cannot be read is set aside. Without that nothing could be remembered or recalled any more. */
    @Synchronized override fun read(): List<ProfileEntry> {
        if (!file.exists()) return emptyList()
        val text = cipher.decrypt(file.readBytes()).toString(Charsets.UTF_8)
        return try {
            Json.decodeFromString(codec, text)
        } catch (e: SerializationException) {
            EzerLog.e("EzerMemory", "${file.name} cannot be read", e)
            DamagedFiles.quarantine(file, DamagedFiles.Quarantine.RenameCorrupt)
            emptyList()
        }
    }

    @Synchronized override fun write(entries: List<ProfileEntry>) {
        file.parentFile.mkdirs()
        AtomicFiles.write(file, cipher.encrypt(Json.encodeToString(codec, entries).toByteArray(Charsets.UTF_8)), durable = true)
    }
}
