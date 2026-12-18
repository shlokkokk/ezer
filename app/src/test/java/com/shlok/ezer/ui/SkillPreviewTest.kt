package com.shlok.ezer.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.skills.ui.readingSections
import com.shlok.ezer.skills.ui.skillPreviewBody

class SkillPreviewTest {
    @Test fun railSkillDisplaysItsMarkdownBodyWithoutTheFileHeader() {
        val body = "## entry\n- use `phone_launch_app` open the railway app <argument>.\n\n## step\n1. select**departure date**."
        val document = "\uFEFF---\nname: train-fare\ndisplay: check train times\n---\n$body".replace("\n", "\r\n")
        assertEquals(body, skillPreviewBody(document))
        val blocks = MarkdownModel.parse(skillPreviewBody(document))
        assertEquals(listOf("entry", "step"), blocks.filterIsInstance<MdBlock.Heading>().map { it.text.text })
        assertEquals(listOf(null, 1), blocks.filterIsInstance<MdBlock.ListBlock>().map { it.start })
    }

    @Test fun sectionLayoutKeepsPreambleNestedHeadingsAndFencedText() {
        val blocks = MarkdownModel.parse("preface\n\n## step\n3. start from step three\n\n### addition\n\n```md\n## Example title\n```\n\n## end")
        val sections = readingSections(blocks)
        assertEquals(listOf(null, "step", "end"), sections.map { it.title?.text?.text })
        assertEquals(3, (sections[1].blocks.first() as MdBlock.ListBlock).start)
        assertEquals(blocks, sections.flatMap { listOfNotNull(it.title) + it.blocks })
    }

    @Test fun plainMarkdownAndIncompleteFilesDoNotLoseText() {
        for (text in listOf("---\nordinary paragraph\n---\nending", "---\nname: train-fare", "ordinary paragraph", "---\nname: train-fare\n---")) {
            assertEquals(text, skillPreviewBody(text))
        }
    }
}
