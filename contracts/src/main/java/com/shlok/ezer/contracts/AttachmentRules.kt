package com.shlok.ezer.contracts

import com.shlok.ezer.core.cap.sandbox.ShareRules

data class AttachmentFailure(val name: String, val reason: AttachmentFailureReason)

enum class AttachmentFailureReason { TOO_LARGE, LOW_DEVICE_SPACE, WORKSPACE_LIMIT, IO_ERROR }

/** Limits and naming for files the user attaches, the same wherever they come in. */
object AttachmentRules {
    const val MAX_BYTES = 200L shl 20
    const val MIN_FREE = 500L shl 20
    private const val MAX_NAME = 120

    fun safeName(display: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < display.length) {
            val cp = display.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == '/'.code || cp == '\\'.code || ShareRules.hiddenChar(cp)) continue
            sb.appendCodePoint(cp)
        }
        val name = sb.toString().trim().trimStart('.')
        return ShareRules.fitName(name.ifEmpty { "attachment" }, maxChars = MAX_NAME)
    }
}
