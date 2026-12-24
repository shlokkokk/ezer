package com.shlok.ezer.chat.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Asks for the search of the sidebar: it opens, and the cursor goes into the box. */
object SearchNow {
    private val _asked = MutableStateFlow(false)
    internal val asked: StateFlow<Boolean> = _asked

    fun ask() { _asked.value = true }

    internal fun done() { _asked.value = false }
}
