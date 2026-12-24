package com.shlok.ezer.core.screen.uistate

import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.screen.vision.ImageOps

/** Blacks out codes and passwords in the pictures of the screen, at the places where the last read found them. */
internal class CoveredScreenPort(private val inner: ScreenPort, private val secrets: SecretText, private val ops: ImageOps) : ScreenPort by inner {
    override suspend fun screenshotPng(): ByteArray? {
        val png = inner.screenshotPng() ?: return null
        val boxes = last?.elements.orEmpty().filter { it.bounds.size == 4 && secrets.hide(it.name) != it.name }.map { it.bounds.toIntArray() }
        return if (boxes.isEmpty()) png else ops.cover(png, boxes)
    }

    @Volatile private var last: ScreenSnapshot? = null

    override suspend fun snapshot(): ScreenSnapshot = inner.snapshot().also { last = it }
    override suspend fun peek(): ScreenSnapshot = inner.peek().also { last = it }
}
