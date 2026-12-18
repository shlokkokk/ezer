package com.shlok.ezer.core.learn.skills

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class SkillOrigin(
    /** [KIND_GITHUB], [KIND_URL], [KIND_FILE], [KIND_FOLDER], [KIND_PASTE], [KIND_SHARE], [KIND_MARKET], [KIND_CHAT]. */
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
        val where = url?.removePrefix("https://")?.removePrefix("http://")?.removeSuffix(".git")?.trimEnd('/') ?: kind
        return listOfNotNull(where, path?.takeIf { it.isNotEmpty() }).joinToString(" · ")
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
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun decode(text: String): SkillOrigin? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}
