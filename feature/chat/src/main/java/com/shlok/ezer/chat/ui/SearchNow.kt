package com.shlok.ezer.chat.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Asks for the search of the sidebar: it opens, and the cursor goes into the box. */
object SearchNow {
    /** Open the sidebar first: opening takes the cursor out of every box. Then [Write]. */
    internal enum class Step { Open, Write }

    private val _step = MutableStateFlow<Step?>(null)
    internal val step: StateFlow<Step?> = _step

    fun ask() { _step.value = Step.Open }

    internal fun opened() { _step.value = Step.Write }

    internal fun done() { _step.value = null }
}
