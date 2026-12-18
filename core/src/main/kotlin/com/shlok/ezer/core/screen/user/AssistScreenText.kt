package com.shlok.ezer.core.screen.user

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.core.screen.uistate.normalize

data class AssistText(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val secret: Boolean = false)

object AssistScreenText {
    fun lines(texts: List<AssistText>, width: Int, height: Int, ocr: List<VisibleTextLine>? = null): Pair<List<ScreenLine>, Boolean> {
        val elements = texts.mapIndexedNotNull { i, t ->
            val name = t.text.trim()
            val cx = (t.left + t.right) / 2
            val cy = (t.top + t.bottom) / 2
            if (name.isEmpty() || cx !in 0 until width || cy !in 0 until height) return@mapIndexedNotNull null
            UiElement(
                ref = "@a$i", role = "text", name = name, centerX = cx, centerY = cy,
                bounds = listOf(normalize(t.left, width), normalize(t.top, height), normalize(t.right, width), normalize(t.bottom, height)),
                resourceId = null, clickable = false, editable = false, scrollable = false, secret = t.secret,
            )
        }
        return UserScreenText.lines(ScreenSnapshot("assist", null, elements, width, height), ocr)
    }
}
