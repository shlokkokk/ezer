package com.shlok.ezer.core.engine.run

import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/** The short code that ties a chat account to its owner. Read off one screen and typed into another, so no 0, O, 1 or I. */
object ChannelPairing {
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    const val COMMAND = "!pair"
    const val START = "/start"
    const val CODE_LENGTH = 6

    /** Anybody can find a Telegram bot, so its code is longer. */
    const val TELEGRAM_CODE_LENGTH = 9

    private val commands = listOf("$COMMAND ", "/pair ")
    private const val PLAIN_WORD = "pair "

    fun generate(length: Int = CODE_LENGTH, random: Random = SecureRandom().asKotlinRandom()): String =
        CharArray(length) { ALPHABET[random.nextInt(ALPHABET.length)] }.concatToString()

    fun command(code: String): String = "$COMMAND $code"

    fun isPairingCommand(text: String): Boolean = commands.any { text.trim().startsWith(it, ignoreCase = true) }

    /** The code in what somebody wrote, with or without a command before it. */
    fun parse(text: String): String? {
        val said = text.trim().ifEmpty { return null }
        val before = (commands + PLAIN_WORD).firstOrNull { said.startsWith(it, ignoreCase = true) } ?: return said
        return said.drop(before.length).trim()
    }

    fun matches(text: String, expected: String): Boolean = expected.isNotBlank() && parse(text).equals(expected.trim(), ignoreCase = true)

    /** What stands behind `/start`, as a Telegram link sends it. */
    fun startPayload(text: String): String? = startWords(text)?.getOrNull(1)?.trim()?.ifEmpty { null }

    /** In a group the command carries the name of the bot. */
    fun isStartCommand(text: String): Boolean = startWords(text) != null

    private fun startWords(text: String): List<String>? =
        text.trim().split(BLANKS, limit = 2).takeIf { it[0] == START || it[0].startsWith("$START@") }

    private val BLANKS = Regex("\\s+")
}
