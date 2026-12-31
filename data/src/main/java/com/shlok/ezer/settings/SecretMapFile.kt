package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.diag.EzerLog
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Names and secret values in one encrypted file, such as the tokens of the MCP servers. When it cannot be read, for example while the
 * key store of the phone does not answer, the next write sets the old file aside. It is taken back in as soon as it can be read again.
 */
internal class SecretMapFile(private val file: File, private val cipher: KeyCipher) {
    private val aside = File(file.parentFile, file.name + ".aside")

    fun load(): Map<String, String> = read(aside).orEmpty() + read(file).orEmpty()

    /** When it was last written, 0 when there is none. */
    val writtenAt: Long get() = file.lastModified()

    /** False while the file is there and cannot be read. */
    fun readable(): Boolean = !file.isFile || read(file) != null

    fun save(secrets: Map<String, String>) {
        file.parentFile?.mkdirs()
        val bytes = cipher.encrypt(JsonObject(secrets.mapValues { JsonPrimitive(it.value) }).toString().toByteArray(Charsets.UTF_8))
        val asideIsIn = read(aside) != null
        if (file.isFile && read(file) == null && !aside.isFile) file.copyTo(aside)
        AtomicFiles.write(file, bytes, durable = true)
        if (asideIsIn) aside.delete()
    }

    private fun read(from: File): Map<String, String>? {
        if (!from.isFile) return null
        return runCatching {
            Json.parseToJsonElement(String(cipher.decrypt(from.readBytes()), Charsets.UTF_8)).jsonObject.mapValues { it.value.jsonPrimitive.content }
        }.onFailure { EzerLog.w("EzerSecrets", "${from.name} cannot be read", it) }.getOrNull()
    }
}
