package com.shlok.ezer.media

import com.shlok.ezer.contracts.AttachmentRules
import com.shlok.ezer.core.engine.model.takeWhole

/** What a made picture, sound or video is called. */
internal object MadeFileName {
    private const val FROM_PROMPT = 24
    private val KNOWN = setOf("png", "jpg", "jpeg", "webp", "gif", "wav", "mp3", "ogg", "opus", "aac", "flac", "m4a", "mp4", "webm", "mkv", "mov", "m4v", "3gp")

    /** [asked], or the start of [prompt]. The ending is that of the content: a dot in "Beach at 2.5 km" begins none, and a wrong one is replaced. */
    fun of(asked: String?, prompt: String, extension: String): String {
        val name = asked?.trim()?.takeIf { it.isNotEmpty() } ?: prompt.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().takeWhole(FROM_PROMPT)
        val ending = name.substringAfterLast('.', "").lowercase()
        val base = if (ending in KNOWN) name.substringBeforeLast('.') else name
        return AttachmentRules.safeName("${base.trim().trimEnd('.').ifEmpty { extension }}.$extension")
    }
}
