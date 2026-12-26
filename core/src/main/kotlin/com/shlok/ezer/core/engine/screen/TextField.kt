package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.Verification

/** A field one can write into, and mostly read back. */
interface TextField {
    /** Null: it does not say. */
    fun read(): String?
    fun write(text: String): Boolean
    /** Another way to write, for when the first one did not take. */
    fun retry(text: String): Boolean = write(text)
}

/**
 * Writes [text] and looks whether it is there. [settle]: waits until the app is done with it. [reacted]: whether the app did something, though the field still shows its old text.
 * A [secret] field is written once and never read.
 */
suspend fun typeAndVerify(field: TextField, text: String, attempts: Int = 2, settle: suspend () -> Unit = {}, reacted: () -> Boolean = { false }, secret: Boolean = false): Verification {
    if (secret) return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
    fun unseen() = if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
    var before = field.read() ?: return unseen()
    val wanted = plain(text)
    if (plain(before) == wanted && wanted.isNotEmpty()) {
        // It says so already. Only when it can be emptied first does the same text prove anything.
        field.write("")
        settle()
        before = field.read()?.takeIf { plain(it) != wanted } ?: return unseen()
    }
    for (attempt in 0 until attempts) {
        val taken = if (attempt == 0) field.write(text) else field.retry(text)
        if (!taken) continue
        settle()
        val shown = field.read() ?: return Verification.UNKNOWN
        if (plain(shown) == wanted) return Verification.MATCH
        if (shown == before && reacted()) return Verification.UNKNOWN
    }
    return Verification.MISMATCH
}

/** Phone and card numbers are set in groups by many fields. */
private fun plain(text: String) = text.filterNot(Char::isWhitespace)

/** Whether [shown] may be the label of the field followed by the text, so that one cannot tell where the text begins. */
fun ambiguousFieldReadback(shown: String, placeholder: String?, typing: String?): Boolean {
    val label = placeholder?.trim().orEmpty()
    val all = shown.trim()
    if (label.isEmpty() || typing.isNullOrEmpty() || all.length <= label.length + typing.length || !all.startsWith(label) || !all.endsWith(typing)) return false
    return all.substring(label.length, all.length - typing.length).isBlank()
}
