package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.device.shell.StepMark
import com.shlok.ezer.ui.components.DrawnCheck
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

@Composable
internal fun DoneDot(size: Dp) {
    val c = EzerTheme.colors
    Box(Modifier.size(size).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
        DrawnCheck(c.surface, Modifier.size(size * 0.6f))
    }
}

@Composable
internal fun StepMarker(n: Int, mark: StepMark, expanded: Boolean) {
    val c = EzerTheme.colors
    // The circle grows with the text in it.
    val size = with(LocalDensity.current) { maxOf(24.dp, EzerType.Label.lineHeight.toDp(), EzerType.Hint.lineHeight.toDp()) }
    Box(Modifier.width(size + 6.dp).then(if (expanded) Modifier.padding(top = 14.dp) else Modifier), contentAlignment = Alignment.Center) {
        when (mark) {
            StepMark.Done -> DoneDot(size)
            StepMark.Failed -> Icon(EzerIcons.Exclaim, null, Modifier.size(20.dp), tint = c.bad)
            StepMark.Current -> Box(Modifier.size(size).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
                Text("$n", style = EzerType.Label.copy(fontWeight = FontWeight.Bold), color = c.surface)
            }
            StepMark.Todo, StepMark.Skipped -> Box(
                Modifier.size(size).border(1.dp, c.ink3.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center,
            ) {
                Text(if (mark == StepMark.Skipped) "–" else "$n", style = EzerType.Hint.copy(fontWeight = FontWeight.SemiBold), color = c.ink3)
            }
        }
    }
}
