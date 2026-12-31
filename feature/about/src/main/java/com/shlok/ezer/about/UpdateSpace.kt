package com.shlok.ezer.about

import java.io.IOException

/** [needed]: how many bytes have to be free. */
class NotEnoughSpace(val needed: Long) : IOException("$needed bytes needed")

internal object UpdateSpace {
    /** The file itself, and the same again for the installer, which copies it. */
    fun require(free: Long, size: Long) {
        val needed = size * 2
        // Some storage does not say how much is free and answers with 0.
        if (free in 1 until needed) throw NotEnoughSpace(needed)
    }
}
