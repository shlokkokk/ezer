package com.shlok.ezer.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenTextTest {
    private fun says(answer: String, spoken: String) = assertEquals(spoken, SpokenText.of(answer))

    @Test fun `marks for the eye are not read`() {
        says("## Plan\n\n- **Buy** milk\n- [x] _call_ `mum`\n> ~~old~~ new", "Plan\n\nBuy milk\ncall mum\nold new")
        says("1. First\n2. Second", "1. First\n2. Second")
        says("a\n\n---\n\nb", "a\n\n\nb")
    }

    @Test fun `names and sums keep their signs`() {
        says("Set my_file_name to 2 * 3 * 4, below 5 < 6", "Set my_file_name to 2 * 3 * 4, below 5 < 6")
        says("It costs -5 and is #1", "It costs -5 and is #1")
    }

    @Test fun `links say their words and bare addresses their site`() {
        says("See [the page](https://a.example/x_(y)?q=1) [2] or https://www.b.example/long/path?x=1.", "See the page or b.example")
        says("![A cat](cat.png) sleeps", "A cat sleeps")
    }

    @Test fun `tables are read row by row and code is left out`() {
        says("| City | Rain |\n| --- | :-: |\n| Pune | yes |", "City, Rain\nPune, yes")
        says("Run this:\n```kotlin\nval a = 1\n```\nDone.", "Run this:\nDone.")
        says("```\nls\n```", "ls")
    }

    @Test fun `emoji are not named, other scripts stay whole`() {
        says("Done \uD83C\uDF89 \u2705 \uD83D\uDC69\u200D\uD83D\uDCBB at 20\u00B0", "Done at 20\u00B0")
        says("\u0928\u092E\u0938\u094D\u0924\u0947 **\u0926\u0941\u0928\u093F\u092F\u093E**", "\u0928\u092E\u0938\u094D\u0924\u0947 \u0926\u0941\u0928\u093F\u092F\u093E")
        says("**\u91CD\u8981**\u3067\u3059", "\u91CD\u8981\u3067\u3059")
    }
}
