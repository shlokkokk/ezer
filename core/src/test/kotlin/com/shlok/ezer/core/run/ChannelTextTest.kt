package com.shlok.ezer.core.run

import com.shlok.ezer.core.engine.run.ChannelText
import com.shlok.ezer.core.engine.run.ChannelMarkup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelTextTest {

    @Test fun splitPrefersParagraphThenSentenceAndStaysWithinLimit() {
        val p1 = "a".repeat(120)
        val p2 = "b".repeat(120)
        assertEquals(listOf(p1, p2), ChannelText.split("$p1\n\n$p2", maxLen = 200))

        val text = "The first sentence is done. ".repeat(20) + "The last sentence"
        val chunks = ChannelText.split(text, maxLen = 50)
        assertTrue(chunks.all { it.length <= 50 })
        assertTrue(chunks.dropLast(1).all { it.endsWith(".") })
        assertEquals(text, chunks.joinToString(" "))

        val english = "This is one sentence. ".repeat(10).trim()
        assertTrue(ChannelText.split(english, maxLen = 60).dropLast(1).all { it.endsWith(".") })
    }

    @Test fun hardCutKeepsSurrogatePairTogether() {
        val text = "x".repeat(1999) + "😀" + "t"
        assertEquals(listOf("x".repeat(1999), "😀t"), ChannelText.split(text, maxLen = 2000))
        assertEquals(emptyList<String>(), ChannelText.split("  ", maxLen = 2000))
    }

    
    @Test fun splitAtLineBreakKeepsNextLineIndent() {
        assertEquals(listOf("x".repeat(40), "    y = 1"), ChannelText.split("x".repeat(40) + "\n    y = 1", maxLen = 45))
        assertEquals(listOf("x".repeat(40), "  y = 1"), ChannelText.split("x".repeat(40) + "\n\n  \n  y = 1", maxLen = 45))
        assertEquals(listOf("a".repeat(40), "b".repeat(10)), ChannelText.split("a".repeat(40) + "   " + "b".repeat(10), maxLen = 45))
    }

    
    @Test fun prepareKeepsIndentOnlyForPlainText() {
        val text = "x".repeat(40) + "\n    y = 1"
        assertEquals(listOf("x".repeat(40), "    y = 1"), ChannelText.prepare(text, ChannelMarkup.Plain, 45))
        assertEquals(listOf("x".repeat(40), "y = 1"), ChannelText.prepare(text, ChannelMarkup.Markdown, 45))
        assertEquals(listOf("x".repeat(40), "y = 1"), ChannelText.prepare(text, ChannelMarkup.SlackMrkdwn, 45))
    }

    @Test fun markdownIsConvertedPerChannel() {
        val md = "## Title\n**Bold** and *italic*, ~~cut~~, see [docs](https://x.dev/a?b=1&c=2)\n- First item\n> Quote\n`a*b*c`\n```kotlin\nval x = 1 < 2\n```"

        assertEquals(md, ChannelText.format(md, ChannelMarkup.Markdown))

        assertEquals(
            "*Title*\n*Bold* and _italic_, ~cut~, see <https://x.dev/a?b=1&amp;c=2|docs>\n• First item\n> Quote\n`a*b*c`\n```val x = 1 &lt; 2```",
            ChannelText.format(md, ChannelMarkup.SlackMrkdwn),
        )

        assertEquals(
            "Title\nBold and italic, cut, see docs (https://x.dev/a?b=1&c=2)\n• First item\nQuote\na*b*c\nval x = 1 < 2",
            ChannelText.format(md, ChannelMarkup.Plain),
        )
    }

    @Test fun snakeCaseAndBareAsterisksAreLeftAlone() {
        val text = "run my_tool_name with 2 * 3 * 4"
        assertEquals(text, ChannelText.format(text, ChannelMarkup.Plain))
        assertEquals(text, ChannelText.format(text, ChannelMarkup.SlackMrkdwn))
    }

    
    @Test fun inlineTripleBackticksKeepTheirContent() {
        val mid = "First run ```npm install``` then refresh"
        assertEquals("First run npm install then refresh", ChannelText.format(mid, ChannelMarkup.Plain))
        assertEquals("First run `npm install` then refresh", ChannelText.format(mid, ChannelMarkup.SlackMrkdwn))
        assertEquals(mid, ChannelText.format(mid, ChannelMarkup.Markdown))

        val lead = "```npm test``` is the test command"
        assertEquals("npm test is the test command", ChannelText.format(lead, ChannelMarkup.Plain))
        assertEquals("`npm test` is the test command", ChannelText.format(lead, ChannelMarkup.SlackMrkdwn))

        val withStars = "run ```a*b*c``` and ```1 < 2```"
        assertEquals("run a*b*c and 1 < 2", ChannelText.format(withStars, ChannelMarkup.Plain))
        assertEquals("run `a*b*c` and `1 &lt; 2`", ChannelText.format(withStars, ChannelMarkup.SlackMrkdwn))

        val nested = "write ```a`b``` here"
        assertEquals("write a`b here", ChannelText.format(nested, ChannelMarkup.Plain))
    }

    
    @Test fun unpairedInlineTripleBackticksDoNotSwallowText() {
        val text = "Use ``` for code\nnext paragraph"
        assertEquals(text, ChannelText.format(text, ChannelMarkup.Plain))
        assertEquals(text, ChannelText.format(text, ChannelMarkup.SlackMrkdwn))
    }

    
    @Test fun fencedCodeBlockFollowedByParagraphStillWorks() {
        val md = "Previous paragraph\n```kotlin\nval x = 1\n```\nnext paragraph"
        assertEquals("Previous paragraph\nval x = 1\nnext paragraph", ChannelText.format(md, ChannelMarkup.Plain))
        assertEquals("Previous paragraph\n```val x = 1```\nnext paragraph", ChannelText.format(md, ChannelMarkup.SlackMrkdwn))

        val inside = "```markdown\nuse ```x``` here\n```"
        assertEquals("use ```x``` here", ChannelText.format(inside, ChannelMarkup.Plain))
    }
}
