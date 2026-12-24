package com.shlok.ezer.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class PartialStitchTest {
    private fun stitch(vararg parts: Triple<String, Long, Long>): PartialStitch =
        PartialStitch().also { s -> for ((text, start, duration) in parts) s.feed(text, start, duration) }

    private fun assertShown(carried: String, tail: String, s: PartialStitch) = assertEquals(carried to tail, s.carried to s.tail)

    @Test fun windowThatHasNotMovedReplacesTheWholeText() {
        val s = stitch(Triple("\u4eca\u5929\u6211\u4eec", 0, 1000), Triple("\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a", 0, 2000))
        assertShown("", "\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a", s)
    }

    @Test fun rewrittenHeadStillAlignsWithoutRepeatingText() {
        val s = stitch(
            Triple("\u4f60\u521a\u521a\u8bb2\u5230\u7684\u624b\u673a\uff0c\u5b83\u7684\u66f4\u5b83\u7684\u6210\u529f\u7387\u66f4\u4f4e\u3002\u6211\u89c9\u5f97\u4eca\u5929", 0, 15000),
            Triple("\u4ed6\u7684\u6210\u529f\u7387\u66f4\u4f4e\u3002\u6211\u89c9\u5f97\u4eca\u5929\u80fd\u7528\u5230\u7684", 5000, 20000),
        )
        assertShown("\u4f60\u521a\u521a\u8bb2\u5230\u7684\u624b\u673a\uff0c\u5b83\u7684\u66f4\u5b83\u7684\u6210\u529f\u7387\u66f4\u4f4e\u3002\u6211", "\u89c9\u5f97\u4eca\u5929\u80fd\u7528\u5230\u7684", s)
    }

    @Test fun headOfTheNewWindowKeepsTheTextAlreadyShown() {
        val s = stitch(
            Triple("\u6700\u8fd1\u5728\u7528\u7684\u51e0\u4e2a\u5de5\u5177\uff0c\u5b83\u4eec\u5176\u5b9e\u662f\u4e0d\u540c\u7684\u601d\u8def\uff0c\u4f53\u9a8c\u4e5f\u4e0d\u4e00\u6837\uff0c\u6bd4\u5982\u8fd9\u4e2a\u529f\u80fd", 0, 15000),
            Triple("\u53ea\u662f\u4e0d\u540c\u7684\u601d\u8def\u4f53\u4f46\u4e5f\u4e0d\u4e00\u6837\uff0c\u6bd4\u5982\u8fd9\u4e2a\u529f\u80fd\u5b83\u53ef\u4ee5\u76f4\u63a5\u64cd\u4f5c", 4000, 19000),
        )
        assertShown("\u6700\u8fd1\u5728\u7528\u7684\u51e0\u4e2a\u5de5\u5177\uff0c\u5b83\u4eec\u5176\u5b9e\u662f\u4e0d\u540c\u7684\u601d\u8def\uff0c\u4f53\u9a8c", "\u4e5f\u4e0d\u4e00\u6837\uff0c\u6bd4\u5982\u8fd9\u4e2a\u529f\u80fd\u5b83\u53ef\u4ee5\u76f4\u63a5\u64cd\u4f5c", s)
    }

    @Test fun shortOverlapSwitchesAtTheWindowStart() {
        val s = stitch(Triple("\u7532\u4e59\u4e19\u4e01\u620a\u5df1\u5e9a\u8f9b", 0, 8000), Triple("\u4e19\u4e01\u620a\u5df1\u5e9a\u8f9b\u58ec\u7678", 2000, 10000))
        assertShown("\u7532\u4e59", "\u4e19\u4e01\u620a\u5df1\u5e9a\u8f9b\u58ec\u7678", s)
    }

    @Test fun unalignedTextFallsBackToTime() {
        assertShown("\u7532\u4e59", "\u5b50\u4e11\u5bc5\u536f\u8fb0\u5df3", stitch(Triple("\u7532\u4e59\u4e19\u4e01\u620a\u5df1\u5e9a\u8f9b\u58ec\u7678", 0, 10000), Triple("\u5b50\u4e11\u5bc5\u536f\u8fb0\u5df3", 2000, 12000)))
        assertShown("", "\u5b50\u4e11", stitch(Triple("\u7532\u4e59", 0, 0), Triple("\u5b50\u4e11", 1000, 1000)))
    }

    @Test fun latinWordsAreNotSplit() {
        val s = stitch(
            Triple("\u6bd4\u5982\u8bf4 computer use \u8fd9\u4e2a\u529f\u80fd\u53ef\u4ee5\u76f4\u63a5\u64cd\u4f5c\u7535\u8111", 0, 15000),
            Triple("computer use \u8fd9\u4e2a\u529f\u80fd\u53ef\u4ee5\u76f4\u63a5\u64cd\u4f5c\u7535\u8111\u754c\u9762\uff0c\u4f46\u662f", 1500, 16500),
        )
        assertShown("\u6bd4\u5982\u8bf4 computer ", "use \u8fd9\u4e2a\u529f\u80fd\u53ef\u4ee5\u76f4\u63a5\u64cd\u4f5c\u7535\u8111\u754c\u9762\uff0c\u4f46\u662f", s)
    }

    @Test fun spaceSeparatedTextSwitchesBetweenWords() {
        val s = stitch(
            Triple("I have been using a few tools lately because they take quite different approaches", 0, 15000),
            Triple("Using a few tools lately because they take quite different approaches and the experience", 1000, 16000),
        )
        assertShown("I have been using a few ", "tools lately because they take quite different approaches and the experience", s)
    }

    @Test fun punctuationAndCaseAreIgnoredWhenAligning() {
        val s = stitch(
            Triple("\u4eca\u5929\uff0c\u6211\u4eec\u6765\u804a\u4e00\u804a API \u7684\u7528\u6cd5\u548c\u5b83\u7684\u9650\u5236\u8fd8\u6709\u4ef7\u683c", 0, 15000),
            Triple("\u6211\u4eec\u6765\u804a\u4e00\u804aapi\u7684\u7528\u6cd5\uff0c\u548c\u5b83\u7684\u9650\u5236\u8fd8\u6709\u4ef7\u683c\u4ee5\u53ca", 1000, 16000),
        )
        assertShown("\u4eca\u5929\uff0c\u6211\u4eec\u6765\u804a\u4e00\u804a API ", "\u7684\u7528\u6cd5\uff0c\u548c\u5b83\u7684\u9650\u5236\u8fd8\u6709\u4ef7\u683c\u4ee5\u53ca", s)
    }

    @Test fun emptyPartialChangesNothingAndResetStartsOver() {
        val s = stitch(Triple("\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a", 0, 15000), Triple("\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3", 1000, 16000))
        s.feed("", 2000, 17000)
        assertShown("\u4eca\u5929", "\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3", s)
        s.reset()
        assertShown("", "", s)
        s.feed("\u7b2c\u4e8c\u6bb5", 19000, 20000)
        assertShown("", "\u7b2c\u4e8c\u6bb5", s)
    }
}
