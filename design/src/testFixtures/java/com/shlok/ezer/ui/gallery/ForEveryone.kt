package com.shlok.ezer.ui.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.text.TextLayoutResult
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * What is on screen now has a name for a screen reader wherever it can be tapped, and no text is cut off, except [mayBeCut]:
 * titles and names from outside that can have any length.
 */
fun SemanticsNodeInteractionsProvider.assertForEveryone(vararg mayBeCut: String) {
    val taps = onAllNodes(hasClickAction()).fetchSemanticsNodes()
    assertTrue("nothing to tap", taps.isNotEmpty())
    assertEquals("a screen reader has nothing to say", emptyList<String>(), taps.filter { it.words().isBlank() && !it.isLinkInText() }.map { "${it.boundsInRoot} ${it.config.getOrNull(SemanticsProperties.TestTag)}" })
    val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
    assertEquals("cut off", emptyList<String>(), texts.filter { it.isCut() }.map { it.words() }.filter { it !in mayBeCut })
}

private fun SemanticsNode.words(): String =
    (config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
        listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text)).joinToString(" ").trim()

private fun SemanticsNode.isCut(): Boolean {
    val layout = mutableListOf<TextLayoutResult>()
    config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layout)
    return layout.any { it.didOverflowHeight || (0 until it.lineCount).any(it::isLineEllipsized) }
}

/** Shows [pages] one after another with large text and right to left, and checks each. A page fills the window and may scroll. */
fun ComposeContentTestRule.checkForEveryone(pages: Map<String, @Composable () -> Unit>, vararg mayBeCut: String) {
    val looks = mapOf("large text" to GalleryLook(largeText = true), "right to left" to GalleryLook(rightToLeft = true))
    var at by mutableStateOf(pages.keys.first() to looks.keys.first())
    setContent {
        val (page, look) = at
        key(page, look) { GalleryFrame(looks.getValue(look)) { Box(Modifier.fillMaxSize().background(EzerTheme.colors.bg)) { pages.getValue(page)() } } }
    }
    val bad = pages.keys.flatMap { page ->
        looks.keys.mapNotNull { look ->
            runOnIdle { at = page to look }
            waitForIdle()
            runCatching { assertForEveryone(*mayBeCut) }.exceptionOrNull()?.let { "$page, $look: ${it.message}" }
        }
    }
    assertEquals(emptyList<String>(), bad)
}

/** A link inside a sentence is a node without words of its own: a screen reader reads the sentence and offers its links. */
private fun SemanticsNode.isLinkInText(): Boolean = SemanticsProperties.LinkTestMarker in config
