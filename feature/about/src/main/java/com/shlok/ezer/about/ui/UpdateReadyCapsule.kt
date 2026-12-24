package com.shlok.ezer.about.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.TextButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.FloatingSurface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shlok.ezer.about.ReleaseInfo
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.EzerShapes
import kotlinx.coroutines.delay
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.about
import com.shlok.ezer.strings.design

@Composable
fun BoxScope.UpdateReadyCapsule(
    release: ReleaseInfo,
    onInstall: () -> Unit,
    onTimeout: () -> Unit,
    onDisable: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = EzerTheme.reduceMotion
    val reveal = remember(release.apkUrl) { Animatable(if (reduceMotion) 1f else 0f) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    var confirmDisable by remember(release.apkUrl) { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val dismiss by rememberUpdatedState(onTimeout)
    val held = hovered || pressed || focused || confirmDisable
    LaunchedEffect(reveal, held, resumed, reduceMotion) {
        if (!resumed) return@LaunchedEffect
        if (reduceMotion) reveal.snapTo(1f)
        else reveal.animateTo(1f, tween(280, easing = FastOutSlowInEasing))
        if (!held) {
            delay(5000)
            if (reduceMotion) reveal.snapTo(0f)
            else reveal.animateTo(0f, tween(230, easing = FastOutLinearInEasing))
            dismiss()
        }
    }

    val c = EzerTheme.colors
    FloatingSurface(
        modifier.padding(horizontal = EzerTheme.dims.margin).widthIn(max = 420.dp).fillMaxWidth()
            .testTag("update-ready-capsule")
            .graphicsLayer {
                alpha = reveal.value
                translationY = if (reduceMotion) 0f else -52.dp.toPx() * (1f - reveal.value)
            }
            .onFocusChanged { focused = it.hasFocus }.focusGroup().hoverable(interaction),
        shape = EzerShapes.Card,
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f)
                    .clickable(interactionSource = interaction, indication = LocalIndication.current, role = Role.Button, onClick = onInstall)
                    .heightIn(min = 60.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(EzerIcons.Check, null, Modifier.size(24.dp), tint = c.ok)
                Column(Modifier.weight(1f)) {
                    Text(S.about.autoUpdateReady(version = release.version), color = c.ink, style = EzerType.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(S.about.updateInstall, color = c.ink3, style = EzerType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            BarIconButton(EzerIcons.Close, S.about.autoUpdateDisable, { confirmDisable = true })
        }
    }

    if (confirmDisable) {
        val close = { confirmDisable = false }
        EzerDialog(
            onDismissRequest = close,
            modifier = Modifier.testTag("update-confirmation"),
            title = { Text(S.about.autoUpdateConfirmTitle) },
            text = { Text(S.about.autoUpdateConfirmDetail(version = release.version)) },
            confirmButton = { TextButton(onClick = { close(); onInstall() }) { Text(S.about.autoUpdateNow) } },
            dismissButton = { TextButton(onClick = { close(); onDisable() }) { Text(S.about.autoUpdateDisable) } },
        )
    }
}
