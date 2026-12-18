package com.shlok.ezer.core.screen.uistate

data class WebInfo(
    val url: String,
    val title: String,
    val tabId: String,
    val httpStatus: Int?,
    val truncated: Boolean = false,
    
    val omitted: Int = 0,
    
    val dialog: PageDialog? = null,
)

data class PageDialog(val kind: String, val message: String, val defaultText: String? = null) {
    companion object {
        const val ALERT = "alert"
        const val CONFIRM = "confirm"
        const val PROMPT = "prompt"
        const val BEFORE_UNLOAD = "beforeunload"
        
        const val MAX_MESSAGE = 500
    }
}
