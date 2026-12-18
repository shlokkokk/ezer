package com.shlok.ezer.core.run

import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

object ChannelPairing {
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    
    const val COMMAND = "!pair"
    
    const val CODE_LENGTH = 6
    const val TELEGRAM_CODE_LENGTH = 9
    const val START = "/start"

    
    private val COMMAND_PREFIXES = listOf("$COMMAND ", "/pair ")
    
    private const val BARE_PREFIX = "pair "

    fun generate(length: Int = CODE_LENGTH, random: Random = SecureRandom().asKotlinRandom()): String =
        buildString(length) { repeat(length) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

    
    fun command(code: String): String = "$COMMAND $code"

    fun isPairingCommand(text: String): Boolean {
        val t = text.trim()
        return COMMAND_PREFIXES.any { t.startsWith(it, ignoreCase = true) }
    }

    
    fun parse(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val prefix = (COMMAND_PREFIXES + BARE_PREFIX).firstOrNull { t.startsWith(it, ignoreCase = true) }
        return if (prefix == null) t else t.substring(prefix.length).trim()
    }

    
    fun matches(text: String, expected: String): Boolean {
        if (expected.isBlank()) return false
        return parse(text)?.equals(expected.trim(), ignoreCase = true) == true
    }

    
    fun startPayload(text: String): String? {
        val trimmed = text.trim()
        if (!trimmed.startsWith(START)) return null
        val parts = trimmed.split(Regex("\\s+"), limit = 2)
        val cmd = parts[0]
        if (cmd != START && !cmd.startsWith("$START@")) return null
        return parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    
    fun isStartCommand(text: String): Boolean = startPayload(text) != null || text == START
}
