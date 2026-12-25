package com.shlok.ezer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.ui.theme.EzerTheme

/**
 * Knows where a way like "Settings › Models" leads, so every text that names one can be tapped. The window fills it in; without
 * one, such as over other apps, the texts stay plain.
 */
@Stable
class SettingsPaths {
    /** [known] has each way as it is written, with the id [open] takes. */
    class Guide(val known: Map<String, String>, val open: (String) -> Unit)

    /** Null while the settings cannot be opened. */
    var guide: Guide? by mutableStateOf(null)

    /** What has to go before the page shows, such as the sheet the text is on. */
    internal fun closing(first: () -> Unit) = SettingsPaths().also { inner ->
        inner.guide = guide?.let { g -> Guide(g.known) { id -> first(); g.open(id) } }
    }
}

val LocalSettingsPaths = staticCompositionLocalOf { SettingsPaths() }

internal class FoundPath(val start: Int, val end: Int, val id: String)

/** The longest way known at each place. A longer word is not cut: "Settings › Apps" is not the page "App". */
internal fun findSettingsPaths(text: String, known: Map<String, String>): List<FoundPath> {
    val root = S.design.settingsTitle + PATH_MARK
    val found = mutableListOf<FoundPath>()
    var at = text.indexOf(root)
    while (at >= 0) {
        val way = known.keys.filter { w ->
            text.startsWith(w, at) && text.getOrNull(at + w.length)?.isLetterOrDigit() != true
        }.maxByOrNull { it.length }
        if (way != null) found += FoundPath(at, at + way.length, known.getValue(way))
        at = text.indexOf(root, at + (way?.length ?: root.length))
    }
    return found
}

/** [text] with each way to a page of the settings as a link that opens it. Only for texts of the app: a model's words may mean the phone's settings. */
@Composable
fun tapPaths(text: String, color: Color = Color.Unspecified): AnnotatedString = tapPaths(remember(text) { AnnotatedString(text) }, color)

@Composable
fun tapPaths(text: AnnotatedString, color: Color = Color.Unspecified): AnnotatedString {
    if (PATH_MARK !in text.text) return text
    val guide = LocalSettingsPaths.current.guide ?: return text
    val ink = color.takeOrElse { EzerTheme.colors.accent }
    return remember(text, guide, ink) {
        val ways = findSettingsPaths(text.text, guide.known)
        if (ways.isEmpty()) return@remember text
        val look = TextLinkStyles(
            SpanStyle(color = ink, fontWeight = FontWeight.Medium),
            pressedStyle = SpanStyle(color = ink.copy(alpha = 0.6f)), focusedStyle = SpanStyle(textDecoration = TextDecoration.Underline),
        )
        AnnotatedString.Builder(text).apply {
            ways.forEach { w -> addLink(LinkAnnotation.Clickable("settings-path", look) { guide.open(w.id) }, w.start, w.end) }
        }.toAnnotatedString()
    }
}

/** A popup lies above the page a tapped way opens, so it closes first. */
@Composable
internal fun PathsLeave(close: () -> Unit, content: @Composable () -> Unit) {
    val paths = LocalSettingsPaths.current
    val latest by rememberUpdatedState(close)
    val guide = paths.guide
    CompositionLocalProvider(LocalSettingsPaths provides remember(paths, guide) { paths.closing { latest() } }, content = content)
}

private const val PATH_MARK = " › "
