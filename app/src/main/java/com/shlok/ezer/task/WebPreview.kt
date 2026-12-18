package com.shlok.ezer.task

enum class WebPreview(val open: Boolean) {
    
    Off(false),

    
    NoPage(false),

    
    Hidden(true),

    
    Frames(true);

    companion object {
        fun of(onWeb: Boolean, hasTab: Boolean, handedOver: Boolean): WebPreview = when {
            !onWeb -> Off
            !hasTab -> NoPage
            handedOver -> Hidden
            else -> Frames
        }
    }
}
