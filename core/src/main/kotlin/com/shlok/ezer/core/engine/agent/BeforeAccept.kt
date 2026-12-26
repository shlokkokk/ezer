package com.shlok.ezer.core.engine.agent

sealed interface BeforeAccept {
    data object Accept : BeforeAccept
    data class Continue(val note: String) : BeforeAccept
}
