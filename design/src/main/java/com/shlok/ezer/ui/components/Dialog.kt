package com.shlok.ezer.ui.components

import com.shlok.ezer.ui.theme.LocalFlatGroup
import com.shlok.ezer.ui.theme.LocalRowInset
import com.shlok.ezer.ui.theme.LocalPageMargin
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.shlok.ezer.ui.MarkdownText
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

@Composable
fun EzerDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    confirmButton: @Composable () -> Unit = {},
    dismissButton: (@Composable () -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
    danger: Boolean = false,
) {
    val c = EzerTheme.colors
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = Modifier.padding(EzerTheme.dims.margin + 8.dp).widthIn(max = 400.dp).then(modifier).popsIn(),
        title = title?.let { content ->
            {
                CompositionLocalProvider(
                    LocalContentColor provides c.ink,
                    LocalTextStyle provides EzerType.Title,
                ) { content() }
            }
        },
        text = text?.let { content ->
            {
                CompositionLocalProvider(
                    LocalPageMargin provides null,
                    LocalRowInset provides 16.dp,
                    LocalFlatGroup provides false,
                    LocalContentColor provides c.ink2,
                    LocalTextStyle provides EzerType.Body,
                ) { PathsLeave(onDismissRequest) { content() } }
            }
        },
        confirmButton = {
            PopupLeaves()
            if (actions != null) {
                actions()
            } else {
                DialogActions {
                    if (dismissButton != null) {
                        DialogAction(Modifier, c.fill, c.ink2, androidx.compose.ui.text.font.FontWeight.Normal) { dismissButton() }
                    }
                    DialogAction(Modifier, if (danger) c.bad.copy(alpha = 0.12f) else c.fill, if (danger) c.bad else c.ink, androidx.compose.ui.text.font.FontWeight.SemiBold) { confirmButton() }
                }
            }
        },
        shape = EzerShapes.Sheet,
        containerColor = c.surface,
        titleContentColor = c.ink,
        textContentColor = c.ink2,
        tonalElevation = 0.dp,
        // The width a phone's own style gives differs from maker to maker, down to no gap at the sides.
        properties = DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress, dismissOnClickOutside = properties.dismissOnClickOutside,
            securePolicy = properties.securePolicy, usePlatformDefaultWidth = false,
            decorFitsSystemWindows = properties.decorFitsSystemWindows,
        ),
    )
}

/**
 * Two buttons side by side, always equally wide and equally high. When a label needs more than its half, they stand one
 * above the other with the action first, so no language breaks a word or makes one button taller than the other.
 */
@Composable
internal fun DialogActions(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val gap = 10.dp
    Layout(content, modifier.fillMaxWidth()) { buttons, limits ->
        val width = limits.maxWidth
        val space = gap.roundToPx()
        if (buttons.isEmpty()) return@Layout layout(width, 0) {}
        val share = (width - space * (buttons.size - 1)) / buttons.size
        val stacked = buttons.any { it.maxIntrinsicWidth(Constraints.Infinity) > share }
        val each = if (stacked) width else share
        val height = buttons.maxOf { it.minIntrinsicHeight(each) }
        val placed = buttons.map { it.measure(Constraints(each, each, height, Constraints.Infinity)) }
        val total = if (stacked) placed.sumOf { it.height } + space * (placed.size - 1) else placed.maxOf { it.height }
        layout(width, total) {
            var at = 0
            if (stacked) placed.asReversed().forEach { it.placeRelative(0, at); at += it.height + space }
            else placed.forEach { it.placeRelative(at, 0); at += each + space }
        }
    }
}

@Composable
private fun DialogAction(
    modifier: Modifier, background: Color, ink: Color,
    weight: androidx.compose.ui.text.font.FontWeight, content: @Composable () -> Unit,
) {
    val shape = EzerShapes.Button
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    Box(
        modifier.heightIn(min = 44.dp).background(background, shape).clip(shape),
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true,
    ) {
        androidx.compose.material3.MaterialTheme(colorScheme = scheme.copy(primary = ink)) {
            CompositionLocalProvider(LocalTextStyle provides EzerType.Body.copy(fontWeight = weight)) { content() }
        }
    }
}

@Composable
fun EzerNoticeDialog(
    message: String,
    onDismiss: () -> Unit,
    title: String? = null,
    confirmText: String = S.design.okGotIt,
) {
    EzerDialog(
        onDismissRequest = onDismiss,
        title = title?.let { { Text(it) } },
        text = { MarkdownText(message, EzerType.Body.copy(color = EzerTheme.colors.ink2), tapPaths = true) },
        confirmButton = { TextButton(onDismiss) { Text(confirmText) } },
    )
}
