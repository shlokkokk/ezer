package com.shlok.ezer.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

val WordmarkWeight = FontWeight.Medium

object EzerType {
    
    val LargeTitle = TextStyle(fontSize = 28.sp, lineHeight = 1.2.em, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.02).em)
    
    /** Between a page title and a card title: the one sentence of a page that explains a step, or a code to compare. */
    val Heading = TextStyle(fontSize = 22.sp, lineHeight = 29.sp, fontWeight = FontWeight.SemiBold)

    val Title = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    
    val Body = TextStyle(fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.Normal)
    
    val BodyStrong = TextStyle(fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold)
    
    val Caption = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal)
    
    val Label = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    
    val Hint = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal)
    
    val Value = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
    
    val Micro = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Normal)
    
    val Display = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)

    /** A time of day as the main thing on a card: thin, and every digit as wide as the next. */
    val Clock = TextStyle(fontSize = 52.sp, lineHeight = 58.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.02).em, fontFeatureSettings = "tnum")
}

object EzerSpace {
    val S4 = 4.dp
    val S8 = 8.dp
    val S12 = 12.dp
    val S16 = 16.dp
    val S20 = 20.dp
    val S24 = 24.dp
    val Page = 16.dp
}

object EzerSize {
    val TopBar = 56.dp
    val IconButton = 40.dp
    val RowMin = 52.dp
    val Touch = 48.dp
    val Button = 52.dp
    val Composer = 52.dp
    val Icon = 22.dp
    
    val Tile = 30.dp
    val TileIcon = 18.dp
    
    val SmallIcon = 16.dp
    const val IconStroke = 1.7f
}

object EzerRadius {
    
    val Micro = 4.dp
    val BubbleTail = 6.dp
    val Tile = 9.dp
    
    val Chip = 12.dp
    val Button = 14.dp
    val Card = 16.dp
    val Bubble = 20.dp
    
    val ChatBubble = 16.dp
    
    val Sheet = 24.dp
}

object EzerShapes {
    val Micro = RoundedCornerShape(EzerRadius.Micro)
    val Card = RoundedCornerShape(EzerRadius.Card)
    val Chip = RoundedCornerShape(EzerRadius.Chip)
    val Sheet = RoundedCornerShape(EzerRadius.Sheet)
    
    val SheetTop = RoundedCornerShape(topStart = EzerRadius.Bubble, topEnd = EzerRadius.Bubble)
    
    val UserBubble = RoundedCornerShape(EzerRadius.ChatBubble)
    
    val AnswerBubble = RoundedCornerShape(EzerRadius.ChatBubble)
    val Button = RoundedCornerShape(EzerRadius.Button)
    val Tile = RoundedCornerShape(EzerRadius.Tile)
    
    val Composer = RoundedCornerShape(EzerRadius.Sheet)
    val Pill = CircleShape
}
