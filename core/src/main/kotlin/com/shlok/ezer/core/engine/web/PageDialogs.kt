package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.screen.uistate.PageDialog

/** How the browser is told what was answered. */
interface DialogReply {
    fun accept(text: String?)
    fun dismiss()
}

sealed interface DialogAnswer {
    data object NoDialog : DialogAnswer

    /** [textIgnored]: there was a text, and this dialog had no use for it. */
    data class Answered(val dialog: PageDialog, val accepted: Boolean, val textIgnored: Boolean) : DialogAnswer
}

/** The one dialog a page can have open. The page stands still until it is answered, so none is ever left without an answer. */
class PageDialogs {
    private class Open(val dialog: PageDialog, val reply: DialogReply)
    private var open: Open? = null

    val current: PageDialog? @Synchronized get() = open?.dialog

    fun open(dialog: PageDialog, reply: DialogReply) { swap(Open(dialog, reply))?.reply?.dismiss() }

    fun close() { swap(null)?.reply?.dismiss() }

    fun answer(accept: Boolean, text: String?): DialogAnswer {
        val answered = swap(null) ?: return DialogAnswer.NoDialog
        val takesText = accept && answered.dialog.kind == PageDialog.PROMPT
        if (accept) answered.reply.accept(if (takesText) (text ?: answered.dialog.defaultText).orEmpty() else null) else answered.reply.dismiss()
        return DialogAnswer.Answered(answered.dialog, accept, textIgnored = text != null && !takesText)
    }

    /** Whoever takes the dialog out answers it, so it is answered once. The browser is called outside the lock. */
    @Synchronized private fun swap(next: Open?): Open? = open.also { open = next }
}
