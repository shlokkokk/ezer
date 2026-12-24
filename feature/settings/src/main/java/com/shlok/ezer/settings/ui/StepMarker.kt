package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.device.shell.StepMark
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.DrawnCheck
import com.shlok.ezer.ui.components.EzerButton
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

/** Steps shown in place under a way of connecting. */
@Composable
internal fun ConnectionSteps(tag: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset - 3.dp, end = EzerTheme.rowInset, bottom = 16.dp).testTag(tag), content = content)
}

internal val StepTextStart = 45.dp

/** One step. Only the one to do now, or the one that failed, shows its [body]. */
@Composable
internal fun ConnectionStep(number: Int, title: String, mark: StepMark, tag: String, body: @Composable () -> Unit) {
    val c = EzerTheme.colors
    val active = mark == StepMark.Current || mark == StepMark.Failed
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp).testTag(tag),
        verticalAlignment = if (active) Alignment.Top else Alignment.CenterVertically,
    ) {
        StepMarker(number, mark, expanded = false)
        Spacer(Modifier.width(15.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = if (active) EzerType.BodyStrong else EzerType.Body, color = if (mark == StepMark.Todo) c.ink3 else c.ink)
            if (active) body()
        }
    }
}

@Composable
internal fun StepLine(text: String) {
    Text(text, Modifier.padding(top = 6.dp), style = EzerType.Caption, color = EzerTheme.colors.ink2)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StepButtons(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier.padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
internal fun StepButton(text: String, tag: String, kind: ButtonKind, onClick: () -> Unit) {
    EzerButton(text, onClick, Modifier.testTag(tag), kind = kind, size = ButtonSize.Small)
}
