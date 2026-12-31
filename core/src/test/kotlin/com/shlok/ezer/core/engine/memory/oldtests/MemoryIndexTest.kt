package com.shlok.ezer.core.engine.memory.oldtests

import com.shlok.ezer.core.engine.memory.*

import java.text.Normalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryIndexTest {
    /** Han text has no spaces, so it is split into pairs whatever language the app runs in. */
    @Test fun tokenizeBigramsSingleHanAndWords() {
        assertEquals(listOf("\u4E0D\u8981", "\u8981\u9999", "\u9999\u83DC"), Tokenize.terms("\u4E0D\u8981\u9999\u83DC"))
        assertEquals(listOf("\u9999"), Tokenize.terms("\u9999"))
        assertEquals(listOf("\u7528", "didi", "\u6253\u8F66", "100"), Tokenize.terms("\u7528 DiDi \u6253\u8F66,100"))
        assertEquals(listOf("\u9999\u83DC", "\u9999", "\u83DC", "\u8FA3"), Tokenize.terms("\u9999\u83DC \u8FA3", withUnigrams = true))
        assertEquals(listOf("use", "didi", "for", "rides"), Tokenize.terms("Use DiDi for rides"))
    }

    @Test fun singleSharedTermHitsWithOneItemAndWith499Distractors() {
        val target = mem("Takeout without cilantro", keywords = listOf("takeout"))
        assertEquals(target, MemoryIndex(listOf(target)).search("Order takeout", 8).single().first)
        val big = MemoryIndex(distractors(499) + target).search("Order takeout", 8)
        assertEquals(target, big.single().first)
        assertTrue(big.single().second >= MemoryContext.MIN_SCORE)
    }

    @Test fun singleRareTermWithoutKeywordNoHit() {
        val index = MemoryIndex(distractors(20) + mem("User always pays with PayPal later", keywords = listOf("PayPal", "Pay")))
        assertTrue(index.search("Let us talk about it later", 8).isEmpty())
        assertTrue(MemoryIndex(listOf(mem("Takeout without cilantro"))).search("Order takeout", 8).isEmpty())
    }

    @Test fun stopTermOnlyNoHit() {
        val index = MemoryIndex(distractors(499) + mem("The user and the takeout for me"))
        assertTrue(index.search("what can we look for with the user today", 8).isEmpty())
    }

    @Test fun commonSingleTermNotRelevant() {
        val many = (1..60).map { mem("Takeout order $it has arrived") }
        assertTrue(MemoryIndex(many).search("takeout", 8).isEmpty())
    }

    @Test fun singleCharKeywordMatches() {
        val target = mem("Light meals", keywords = listOf("\u8FA3"))
        assertEquals(target, MemoryIndex(distractors(10) + target).search("\u4E0D\u8981\u8FA3\u7684", 8).single().first)
    }

    @Test fun hanBigramMatches() {
        val target = mem("\u4E0D\u8981\u9999\u83DC", keywords = listOf("\u9999\u83DC"))
        val hits = MemoryIndex(distractors(10) + target).search("\u5916\u5356\u9999\u83DC", limit = 3)
        assertEquals(target, hits.first().first)
        assertEquals(1, hits.size)
    }

    @Test fun keywordsBridgeSynonyms() {
        val target = mem("Meals without chili", keywords = listOf("takeout", "taste"))
        val hits = MemoryIndex(distractors(10) + target).search("Order takeout", limit = 3)
        assertEquals(target, hits.single().first)
    }

    @Test fun pendingExcludedByDefault() {
        val pending = mem("Compare prices before ordering takeout", kind = MemoryKind.procedure, status = MemoryStatus.pending, keywords = listOf("takeout"))
        val index = MemoryIndex(distractors(5) + pending)
        assertTrue(index.search("takeout", limit = 8).isEmpty())
        assertEquals(pending, index.search("takeout", limit = 8, includePending = true).single().first)
    }

    @Test fun englishCaseInsensitive() {
        val target = mem("Use DiDi for rides", keywords = listOf("didi"))
        val hits = MemoryIndex(distractors(5) + target).search("didi", limit = 8)
        assertEquals(target, hits.single().first)
    }

    @Test fun tokenizeNonLatinWords() {
        assertEquals(listOf("не", "добавляй", "кинзу", "в", "суп"), Tokenize.terms("Не добавляй кинзу в суп"))
        val nfd = Normalizer.normalize("rau mùi", Normalizer.Form.NFD)
        assertEquals(listOf("rau", nfd.substringAfter(' ')), Tokenize.terms(nfd))
        assertEquals(listOf("\u7528", "didi", "\u6253\u8F66"), Tokenize.terms("\u7528DiDi\u6253\u8F66"))
    }

    @Test fun russianQueryMatches() {
        val target = mem("Не добавляй кинзу в суп", keywords = listOf("кинза"))
        val index = MemoryIndex(distractors(10) + target)
        assertEquals(target, index.search("кинзу в суп", limit = 8).single().first)
        assertTrue(index.search("москва погода", limit = 8).isEmpty())
    }

    @Test fun arabicQueryMatches() {
        val target = mem("لا تضف الكزبرة إلى الشوربة", keywords = listOf("كزبرة"))
        val index = MemoryIndex(distractors(10) + target)
        assertEquals(target, index.search("الكزبرة الشوربة", limit = 8).single().first)
        assertTrue(index.search("الطقس في القاهرة", limit = 8).isEmpty())
    }

    @Test fun koreanQueryMatches() {
        val target = mem("김치찌개에 고수를 넣지 마", keywords = listOf("고수"))
        val index = MemoryIndex(distractors(10) + target)
        assertEquals(target, index.search("고수를 넣지", limit = 8).single().first)
        assertTrue(index.search("서울 날씨", limit = 8).isEmpty())
    }

    @Test fun vietnameseDiacriticsQueryMatches() {
        val target = mem("Đừng cho rau mùi vào phở", keywords = listOf("rau mùi"))
        val index = MemoryIndex(distractors(10) + target)
        assertEquals(target, index.search("rau mùi", limit = 8).single().first)
        assertTrue(index.search("thời tiết hôm nay", limit = 8).isEmpty())
    }

    @Test fun rankedByScoreAndLimited() {
        val strong = mem("Takeout without cilantro without scallions")
        val weak = mem("Takeout noodles without broth")
        val hits = MemoryIndex(distractors(10) + weak + strong).search("Takeout without cilantro", limit = 1)
        assertEquals(listOf(strong), hits.map { it.first })
    }

    @Test fun lookupFindsEveryItemContainingTheSharedWord() {
        val home = mem("User lives in Seattle")
        val food = mem("User likes Seattle food")
        val index = MemoryIndex(listOf(home, food))
        assertTrue(index.search("Seattle", 8).isEmpty())
        assertEquals(setOf(home, food), index.lookup("Seattle", 8).map { it.first }.toSet())
    }

    @Test fun lookupMatchesKeywordsAndKeepsPendingOutByDefault() {
        val keyworded = mem("User likes local food", keywords = listOf("Seattle"))
        val pending = mem("Read reviews before ordering Seattle food", kind = MemoryKind.procedure, status = MemoryStatus.pending)
        val index = MemoryIndex(distractors(10) + keyworded + pending)
        assertEquals(listOf(keyworded), index.lookup("Seattle", 8).map { it.first })
        assertEquals(setOf(keyworded, pending), index.lookup("Seattle", 8, includePending = true).map { it.first }.toSet())
    }

    @Test fun lookupNeedsEveryQueryWordAndKeepsCaseInsensitive() {
        val target = mem("User lives in Seattle, eats no cilantro")
        val index = MemoryIndex(listOf(target) + distractors(10))
        assertEquals(listOf(target), index.lookup("Seattle cilantro", 8).map { it.first })
        assertTrue(index.lookup("Seattle scallions", 8).isEmpty())
        val ride = mem("Use DiDi for rides")
        assertEquals(listOf(ride), MemoryIndex(listOf(ride)).lookup("didi", 8).map { it.first })
    }
}
