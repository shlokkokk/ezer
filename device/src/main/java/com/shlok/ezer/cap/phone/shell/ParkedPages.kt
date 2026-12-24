package com.shlok.ezer.cap.phone.shell

/**
 * An app can have more than one page stack: WhatsApp keeps a chat in one of its own. Those that lie unseen behind the user's screen come
 * along when the app is opened on a hidden screen. One that stays is fetched by Android as soon as the app asks for it, with an animation
 * whose grey background covers the user's screen.
 */
internal object ParkedPages {
    data class Page(val id: Int, val sameApp: Boolean, val standard: Boolean, val own: Boolean, val visible: Boolean)

    /** [ofUser]: it was not left there by an earlier task. It always goes back and is never closed. */
    data class Brought(val at: Long, val ofUser: Boolean) {
        /** The task did not open it, so nothing about it may change. */
        fun untouched(lastActiveTime: Long?): Boolean = lastActiveTime == null || lastActiveTime <= at
    }

    /** In the order they lie, the upper first. One that the user sees stops the start of the app before this, and never moves. */
    fun toBring(onMain: List<Page>): List<Int> =
        onMain.filter { it.sameApp && it.standard && !it.own && !it.visible }.map { it.id }.take(MOST)

    /** Each move takes a moment, and the app waits for it. */
    const val MOST = 8
}
