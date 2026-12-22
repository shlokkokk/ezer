package com.shlok.ezer.platform

/** Process-wide hook set by the shell to intercept web links for the in-app browser. */
internal object InAppLinks {
    @Volatile var open: ((String) -> Boolean)? = null
}
