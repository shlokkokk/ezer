package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ModelError
import okhttp3.Request

/** Keys as people paste them. */
object KeyText {
    /** Copied text often carries characters that nobody can see. */
    private val INVISIBLE = Regex("[\\u061C\\u180E\\uFEFF\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069]")
    private val BRACKETS = mapOf('[' to ']', '(' to ')', '{' to '}')
    private const val QUOTES = "\"'`"

    enum class Notice { None, InvisibleRemoved, IllegalCharacters }

    data class Accepted(val text: String, val notice: Notice)

    /** What is left of one typed key, and what to tell the user about it. Blanks stay. */
    fun accept(raw: String): Accepted {
        val text = withoutInvisible(raw)
        return Accepted(text, if (!isHeaderLegal(text)) Notice.IllegalCharacters else if (text != raw) Notice.InvisibleRemoved else Notice.None)
    }

    fun withoutInvisible(raw: String): String = raw.replace(INVISIBLE, "")

    fun isHeaderLegal(value: String): Boolean = value.all { it == '\t' || it in ' '..'~' }

    /** Several keys in one field, separated by comma, semicolon or line break. What cannot be sent is left out. */
    fun list(raw: String?): List<String> {
        var text = withoutInvisible(raw.orEmpty()).trim()
        if (text.length > 1 && BRACKETS[text.first()] == text.last()) text = text.substring(1, text.length - 1)
        return text.split(',', ';', '\n', '\r').map { it.trim().trim { c -> c in QUOTES }.trim() }
            .filter { it.isNotEmpty() && isHeaderLegal(it) }.distinct()
    }
}

/** The error names the header and never the value. */
internal fun Request.Builder.checkedHeader(name: String, value: String): Request.Builder =
    if (KeyText.isHeaderLegal(value)) header(name, value) else throw ModelError.IllegalHeader(name)
