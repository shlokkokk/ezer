package com.shlok.ezer.chat.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.foundation.layout.size

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.EzerShapes

internal const val MENU_IN_MS = 200
internal const val MENU_OUT_MS = 140
internal val DrawerWidth = 360.dp

internal class DrawerCardShape(private val progress: Float) : Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val radius = with(density) { 32.dp.toPx() } * progress
        return Outline.Rounded(RoundRect(
            rect = Rect(Offset.Zero, size),
            cornerRadius = CornerRadius(radius, radius / (1f - 0.04f * progress)),
        ))
    }
}
internal val NavShape = EzerShapes.Chip

internal val DrawerEdge = 24.dp
internal val DrawerTextLine = 60.dp

internal val DrawerIconColumn = 20.dp
internal val DrawerIconGap = DrawerTextLine - DrawerEdge - DrawerIconColumn
internal val DrawerRowOuter = 12.dp
internal val DrawerRowInner = DrawerEdge - DrawerRowOuter
internal val DrawerRowHeight = 36.dp
internal val DrawerNavRowHeight = 32.dp
internal val DrawerSectionTop = 24.dp
internal val DrawerBottomHeight = 48.dp

internal val ProjectRowIndent = DrawerTextLine - DrawerEdge
internal val ProjectContentStart = DrawerTextLine
internal val SectionText = EzerType.Hint.copy(fontWeight = FontWeight.Medium)
internal val ConversationTitle = EzerType.Body.copy(fontSize = 15.sp, letterSpacing = 0.1.sp)
internal val ConversationTitleCurrent = ConversationTitle.copy(fontWeight = FontWeight.Medium)
internal val ConversationTime = EzerType.Hint
internal val ConversationTag = EzerType.Micro.copy(fontWeight = FontWeight.Medium)
