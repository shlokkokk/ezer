package com.shlok.ezer.core.engine.model

import java.security.SecureRandom

/** Time and chance for the adapters. [elapsedMs] only counts forward, [nowMs] is the time of day. */
class Outside(
    val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 },
    val nowMs: () -> Long = System::currentTimeMillis,
    val randomText: () -> String = ::randomLetters,
)

private const val LETTERS = "abcdefghijklmnopqrstuvwxyz0123456789"
private val random = SecureRandom()
private fun randomLetters(): String = String(CharArray(12) { LETTERS[random.nextInt(LETTERS.length)] })
