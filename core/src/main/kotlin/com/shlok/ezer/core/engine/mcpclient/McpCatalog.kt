package com.shlok.ezer.core.engine.mcpclient

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** The ready-made connectors. A chosen preset is saved whole, so every name here is part of a saved format. */
@Serializable
data class McpCatalog(val formatVersion: Int, val presets: List<McpPreset>) {
    companion object {
        const val CurrentFormatVersion = 1
        val Empty = McpCatalog(CurrentFormatVersion, emptyList())
    }
}

@Serializable
data class McpPreset(
    val id: String,
    val name: String,
    val summary: McpCopy,
    val category: String,
    /** `streamable-http`, `http-sse` or `stdio`. */
    val transport: String,
    /** `none`, `oauth` or `fields`. */
    val auth: String,
    val endpoint: String = "",
    val command: List<String> = emptyList(),
    val fields: List<McpPresetField> = emptyList(),
    val packageSpec: McpPackageSpec? = null,
    val officialSource: String,
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class McpPresetField(
    val id: String,
    val label: McpCopy,
    val secret: Boolean,
    val required: Boolean,
    val help: McpCopy? = null,
    /** `bearer`, `header`, `env`, `url` or `argv`. */
    val target: String,
    /** Of the header or the variable. */
    val name: String = "",
)

@Serializable
data class McpPackageSpec(val ecosystem: String, val name: String, val version: String, val source: String)

/** A text by language tag, saved as a plain map. */
@Serializable(with = McpCopySerializer::class)
data class McpCopy(val values: Map<String, String>) {
    fun resolve(languageTag: String): String {
        val tag = languageTag.replace('_', '-')
        return listOf(tag, tag.substringBefore('-'), "en", "default").firstNotNullOfOrNull(values::get) ?: values.values.firstOrNull().orEmpty()
    }
}

internal object McpCopySerializer : KSerializer<McpCopy> {
    private val map = MapSerializer(String.serializer(), String.serializer())
    override val descriptor = map.descriptor
    override fun serialize(encoder: Encoder, value: McpCopy) = map.serialize(encoder, value.values)
    override fun deserialize(decoder: Decoder) = McpCopy(map.deserialize(decoder))
}

data class ResolvedMcpPreset(
    val url: String,
    val argv: List<String>,
    val headers: Map<String, String>,
    val environment: Map<String, String>,
    val auth: String,
)
