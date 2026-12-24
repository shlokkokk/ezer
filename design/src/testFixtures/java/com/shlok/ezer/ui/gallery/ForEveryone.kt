package com.shlok.ezer.ui.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * What is on screen now has a name for a screen reader wherever it can be tapped, and no text is cut off, except [mayBeCut]:
 * titles and names from outside that can have any length.
 */
fun SemanticsNodeInteractionsProvider.assertForEveryone(vararg mayBeCut: String) {
    val taps = onAllNodes(hasClickAction()).fetchSemanticsNodes()
    assertTrue("nothing to tap", taps.isNotEmpty())
    assertEquals("a screen reader has nothing to say", emptyList<String>(), taps.filter { it.words().isBlank() }.map { "${it.boundsInRoot} ${it.config.getOrNull(SemanticsProperties.TestTag)}" })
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
