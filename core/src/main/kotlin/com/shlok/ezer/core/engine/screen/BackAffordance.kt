package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.UiElement

/** The app's own way back, for when the phone's does nothing. */
object BackAffordance {
    private val NAMES = setOf("back", "go back", "navigate up", "previous", "back button")
    private val PARTS = listOf("go back", "navigate up", "previous", "back button")
    private val IDS = setOf("back", "navigate_up", "arrow_back", "btn_back", "toolbar_back", "action_bar_up")
    private val PICTURES = setOf("ImageButton", "AppCompatImageButton", "ImageView", "Image")
    private const val LEFT = 0.2
    private const val TOP = 0.15

    fun find(elements: List<UiElement>, width: Int, height: Int): UiElement? {
        val buttons = elements.filter { it.clickable }
        fun word(e: UiElement) = e.name.trim().lowercase()
        return buttons.firstOrNull { word(it) in NAMES }
            ?: buttons.firstOrNull { it.resourceId?.substringAfterLast('/')?.lowercase() in IDS }
            ?: buttons.firstOrNull { e -> PARTS.any { it in word(e) } }
            ?: buttons.firstOrNull { it.name.isBlank() && it.role in PICTURES && it.centerX <= width * LEFT && it.centerY <= height * TOP }
    }
}
