package com.shlok.ezer.cap.web.cdp

private const val FRESH_PAGE_MS = 5_000L

/**
 * A page that was opened before the inspector was ready is loaded once more with the right settings.
 * In a tab the person uses, that is only fine right after opening it. Later it would throw away what they
 * typed, where they scrolled or what is playing, and the settings apply from the next page anyway.
 */
internal fun mayReload(handOperated: Boolean, touched: Boolean, pageAgeMs: Long): Boolean =
    !handOperated || (!touched && pageAgeMs < FRESH_PAGE_MS)
