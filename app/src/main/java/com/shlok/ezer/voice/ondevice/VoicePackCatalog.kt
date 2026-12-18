package com.shlok.ezer.voice.ondevice

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class VoicePackFile(
    val name: String,
    val role: String,
    val size: Long,
    val sha256: String,
    val url: String? = null,
    /** Byte offset of the model's per-token output bias (float32, little endian), when [CtcScript] may limit its letters. */
    val vocabBias: Long? = null,
)

@Serializable
data class VoicePackLicense(val name: String, val file: String, val attribution: String)

@Serializable
data class VoicePackEntry(
    val id: String,
    val version: Int,
    val backend: String,
    val family: String,
    val displayName: String,
    val languages: List<String>,
    val recommendedFor: List<String>,
    val files: List<VoicePackFile>,
    val license: VoicePackLicense,
    val upstream: String,
) {
    
    val totalBytes: Long get() = files.sumOf { it.size }
}

class VoicePackCatalog(val release: String, val packs: List<VoicePackEntry>) {

    fun entry(id: String): VoicePackEntry? = packs.firstOrNull { it.id == id }

    
    fun releaseUrl(entry: VoicePackEntry, file: VoicePackFile): String = release + entry.id + "--" + file.name

    
    fun upstreamUrl(entry: VoicePackEntry, file: VoicePackFile): String = file.url ?: (entry.upstream + file.name)

    @Serializable
    private data class Manifest(val schema: Int, val release: String, val packs: List<VoicePackEntry>)

    companion object {
        const val SCHEMA = 1
        const val ASSET = "voice-models/catalog.json"

        private val json = Json { ignoreUnknownKeys = true }

        
        fun parse(json: String, supported: (backend: String, family: String) -> Boolean): VoicePackCatalog {
            val m = this.json.decodeFromString<Manifest>(json)
            check(m.schema == SCHEMA) { "voice-pack catalog schema ${m.schema}, expected $SCHEMA" }
            return VoicePackCatalog(m.release, m.packs.filter { p ->
                supported(p.backend, p.family) && isSafeName(p.id) && p.files.all { isSafeName(it.name) }
            })
        }

        
        fun isSafeName(name: String): Boolean =
            name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\\' !in name

        fun load(context: Context, supported: (backend: String, family: String) -> Boolean): VoicePackCatalog =
            parse(context.assets.open(ASSET).bufferedReader().use { it.readText() }, supported)
    }
}
