package com.shlok.ezer.contracts

import com.shlok.ezer.core.engine.agent.talk.AttachedPage

/** The open web page, as the ask bar over it sees it. */
interface PageAskHost {
    /** Address and title, or null when no web page is open. */
    fun pageInfo(): AttachedPage.Page?

    /** Lets the next task of this chat work on the open page. */
    fun lend(conversationId: String)
    fun userTouched()
}
