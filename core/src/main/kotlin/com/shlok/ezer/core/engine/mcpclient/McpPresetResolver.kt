package com.shlok.ezer.core.engine.mcpclient

import java.net.URLEncoder

/** Puts what the user entered into a preset. Error texts name the field, never the value. */
class McpPresetResolver {
    fun resolve(preset: McpPreset, values: Map<String, String>): ResolvedMcpPreset = fill(preset, preset.fields, values)

    /** Without the secrets, so it works before they are entered. */
    fun resolveStructure(preset: McpPreset, values: Map<String, String>): ResolvedMcpPreset =
        fill(preset, preset.fields.filterNot { it.secret }, values)

    private fun fill(preset: McpPreset, fields: List<McpPresetField>, values: Map<String, String>): ResolvedMcpPreset {
        require(preset.fields.map { it.id }.containsAll(values.keys)) { "a value for a field that ${preset.id} does not have" }
        val entered = fields.mapNotNull { f ->
            val value = values[f.id].orEmpty()
            require('\u0000' !in value) { "field ${f.id} contains a character that is not allowed" }
            require(!f.required || value.isNotBlank()) { "field ${f.id} is required" }
            if (value.isBlank()) null else f to value
        }
        fun at(target: String) = entered.filter { it.first.target == target }
        val inAddress = at("url").associate { (f, v) -> f.id to URLEncoder.encode(v, "UTF-8").replace("+", "%20") }
        val inCommand = at("argv").associate { (f, v) -> f.id to v }
        val inHeaders = at("bearer").map { (f, v) -> "Authorization" to "Bearer ${f.oneLine(v)}" } +
            at("header").map { (f, v) -> f.name to f.oneLine(v) }
        return ResolvedMcpPreset(
            url = preset.endpoint.filledWith(inAddress),
            argv = preset.command.map { it.filledWith(inCommand) },
            headers = preset.headers + inHeaders,
            environment = at("env").associate { (f, v) -> f.name to v },
            auth = preset.auth,
        )
    }

    /** In one go, so that a value which looks like a placeholder stays a value. */
    private fun String.filledWith(values: Map<String, String>) =
        PresetRules.PLACEHOLDER.replace(this) { values[it.groupValues[1]] ?: it.value }

    private fun McpPresetField.oneLine(value: String) = value.also { require(!PresetRules.broken(it)) { "field $id contains a line break" } }
}
