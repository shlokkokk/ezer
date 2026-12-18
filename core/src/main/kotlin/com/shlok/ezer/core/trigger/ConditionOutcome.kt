package com.shlok.ezer.core.trigger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

sealed interface ConditionOutcome {
    
    data class Checked(val met: Boolean, val evidence: String?, val value: String? = null) : ConditionOutcome
    data class Error(val reason: String) : ConditionOutcome

    companion object {
        const val VALUE_MAX = 80
        private const val EVIDENCE_MAX = 500

        fun parse(answer: String): ConditionOutcome {
            val raw = answer.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val body = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                ?: return Error("The condition check returned no readable result")
            val met = (body["met"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                ?: return Error("The condition check result is missing the met field")
            val evidence = text(body["evidence"])?.let { cut(it, EVIDENCE_MAX) }
            val value = text(body["value"])?.let(::normalize)?.ifEmpty { null }
            return Checked(met, evidence, value)
        }

        
        private fun text(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

        private val FORMAT = Regex("\\p{Cf}")
        private val BLANK = Regex("[\\s\\p{Cc}\\p{Z}]+")

        
        private fun normalize(raw: String): String {
            val flat = raw.replace(FORMAT, "").replace(BLANK, " ").trim()
            return cut(flat, VALUE_MAX).trimEnd()
        }

        
        private fun cut(s: String, max: Int): String =
            if (s.codePointCount(0, s.length) <= max) s else s.substring(0, s.offsetByCodePoints(0, max))
    }
}
