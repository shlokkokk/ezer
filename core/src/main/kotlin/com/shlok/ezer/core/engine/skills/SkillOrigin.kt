package com.shlok.ezer.core.engine.skills

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
data class SkillOrigin(
    val kind: String,
    val url: String? = null,
    val ref: String? = null,
    val commit: String? = null,
    val path: String? = null,
    val importedAt: Long = 0,
    val treeHash: String? = null,
    val license: String? = null,
    val adapters: List<String> = emptyList(),
    val format: String = FORMAT_STANDARD,
    val edited: Boolean = false,
    val display: String? = null,
    val manualOnly: Boolean = false,
    val mcp: List<String> = emptyList(),
) {
    val standard: Boolean get() = format == FORMAT_STANDARD

    fun label(): String {
        val base = url
            ?.removePrefix("https://")
            ?.removePrefix("http://")
            ?.trimEnd('/')
            ?.removeSuffix(".git")
            ?.trimEnd('/')
            ?: kind
        return listOfNotNull(base, path?.ifEmpty { null }).joinToString(" · ")
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        const val KIND_GITHUB = "github"
        const val KIND_URL = "url"
        const val KIND_FILE = "file"
        const val KIND_FOLDER = "folder"
        const val KIND_PASTE = "paste"
        const val KIND_SHARE = "share"
        const val KIND_MARKET = "market"
        const val KIND_CHAT = "chat"
        const val FORMAT_STANDARD = "standard"
        const val FORMAT_EZER = "ezer"

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }

        fun decode(text: String): SkillOrigin? = try {
            json.decodeFromString(serializer(), text)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
