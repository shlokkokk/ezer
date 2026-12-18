package com.shlok.ezer.core.model

import okhttp3.Request

object ApiKeyText {
    enum class Notice {
        
        None,
        
        InvisibleRemoved,
        
        IllegalCharacters,
    }

    data class Accepted(val text: String, val notice: Notice)

    
    fun accept(raw: String): Accepted {
        var removedInvisible = false
        val kept = StringBuilder(raw.length)
        for (c in raw) {
            if (isInvisible(c)) removedInvisible = true else kept.append(c)
        }
        val text = kept.toString()
        val notice = when {
            !isHeaderLegal(text) -> Notice.IllegalCharacters
            removedInvisible -> Notice.InvisibleRemoved
            else -> Notice.None
        }
        return Accepted(text, notice)
    }

    
    fun isHeaderLegal(value: String): Boolean = value.all { c -> c == '\t' || c.code in 0x20..0x7E }

    
    private fun isInvisible(c: Char): Boolean = when (c) {
        '\u061C', // ARABIC LETTER MARK
        '\u180E', // MONGOLIAN VOWEL SEPARATOR
        '\uFEFF', // BOM / ZERO WIDTH NO-BREAK SPACE
        -> true
        in '\u200B'..'\u200F', // ZWSP, ZWNJ, ZWJ, LRM, RLM
        in '\u202A'..'\u202E',
        in '\u2060'..'\u2069',
        -> true
        else -> false
    }
}

fun Request.Builder.headerOrReject(name: String, value: String): Request.Builder {
    if (!ApiKeyText.isHeaderLegal(value)) throw ModelError.IllegalHeader(name)
    return header(name, value)
}
