package com.shlok.ezer.chat.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerType

internal const val JUMP_HIGHLIGHT_MS = 1_800L

internal val ComposerInset = 12.dp

internal val FileTileShape = EzerShapes.Tile

internal val EmptyGreeting = EzerType.LargeTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, letterSpacing = (-0.3).sp)

internal val EmptyIdeaText = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
internal val BubbleText = EzerType.Body.copy(fontSize = 15.sp)

internal val AnswerText = EzerType.Body.copy(fontSize = 15.sp, lineHeight = 23.5.sp, letterSpacing = 0.2.sp, textAlign = TextAlign.Start)
internal val ClockText = EzerType.Hint.copy(fontFeatureSettings = "tnum")

internal val SupplementText = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
internal val NeedTitle = EzerType.Value.copy(fontWeight = FontWeight.SemiBold)
internal val CardBody = EzerType.Body
private val PillText = EzerType.Caption
private val ChipText = EzerType.Hint.copy(fontWeight = FontWeight.Medium)
internal val FileName = EzerType.Body.copy(fontWeight = FontWeight.Medium)
internal val FileMeta = EzerType.Hint

internal fun chatMarkdownLook(c: com.shlok.ezer.ui.theme.EzerColors): com.shlok.ezer.ui.MarkdownLook {
    val deeper = if (c.isDark) androidx.compose.ui.graphics.Color(0x14FFFFFF) else androidx.compose.ui.graphics.Color(0xFFE9EBEF)
    return com.shlok.ezer.ui.MarkdownLook(
        gap = 14,
        flatHeadings = true,
        bodyInk = if (c.isDark) androidx.compose.ui.graphics.Color(0xFFE2E2E6) else androidx.compose.ui.graphics.Color(0xFF2B2E34),
        strongInk = c.ink,
        markerInk = c.ink3,
        quoteFill = deeper,
        codeFill = deeper,
    )
}
