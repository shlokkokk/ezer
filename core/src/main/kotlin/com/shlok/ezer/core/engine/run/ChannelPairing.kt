package com.shlok.ezer.core.engine.run

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import kotlin.random.Random

object ChannelPairing {
    const val ALPHABET: String = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    const val COMMAND: String = "!pair"
    const val CODE_LENGTH: Int = 6
    const val TELEGRAM_CODE_LENGTH: Int = 9
    const val START: String = "/start"

    private val COMMAND_PREFIXES = listOf("!pair ", "/pair ")
    private const val BARE_PREFIX = "pair "
    private val secureRandom = SecureRandom()

    fun generate(length: Int = CODE_LENGTH, random: Random? = null): String {
        require(length > 0) { "length must be positive" }
        return buildString(length) {
            repeat(length) {
                val idx = random?.nextInt(ALPHABET.length) ?: secureRandom.nextInt(ALPHABET.length)
                append(ALPHABET[idx])
            }
        }
    }

    fun command(code: String): String = "$COMMAND ${code.trim().uppercase()}"

    fun isPairingCommand(text: String): Boolean {
        val lower = text.trim().lowercase()
        return COMMAND_PREFIXES.any { lower.startsWith(it) } && parse(text) != null
    }

    fun parse(text: String): String? {
        val trimmed = text.trim()
        val lower = trimmed.lowercase()
        for (prefix in COMMAND_PREFIXES) {
            if (lower.startsWith(prefix)) {
                return cleanCode(trimmed.substring(prefix.length))
            }
        }
        if (lower.startsWith(BARE_PREFIX)) {
            return cleanCode(trimmed.substring(BARE_PREFIX.length))
        }
        return cleanCode(trimmed)
    }

    fun matches(input: String, expectedCode: String): Boolean {
        val parsed = parse(input)?.lowercase(Locale.ROOT)?.toByteArray(Charsets.UTF_8) ?: return false
        val expected = cleanCode(expectedCode)?.lowercase(Locale.ROOT)?.toByteArray(Charsets.UTF_8) ?: return false
        return MessageDigest.isEqual(parsed, expected)
    }

    fun startPayload(text: String): String? {
        val trimmed = text.trim()
        val lower = trimmed.lowercase()
        if (!lower.startsWith("$START ")) return null
        val payload = trimmed.substring(START.length).trim()
        return payload.ifEmpty { null }
    }

    fun isStartCommand(text: String): Boolean {
        val lower = text.trim().lowercase()
        return lower == START || lower.startsWith("$START ")
    }

    private fun cleanCode(raw: String): String? {
        val code = raw.trim()
        return code.ifEmpty { null }
    }
}
