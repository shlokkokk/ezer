package com.shlok.ezer.core.engine.memory

import com.shlok.ezer.core.learn.memory.MemoryConfirmations as OldConfirmations
import com.shlok.ezer.core.learn.memory.MemoryIndex as OldIndex
import com.shlok.ezer.core.learn.memory.MemoryItem as OldItem
import com.shlok.ezer.core.learn.memory.MemoryKind as OldKind
import com.shlok.ezer.core.learn.memory.MemorySource as OldSource
import com.shlok.ezer.core.learn.memory.MemoryStatus as OldStatus
import com.shlok.ezer.core.learn.memory.NumberText as OldNumberText
import com.shlok.ezer.core.learn.memory.SensitiveFilter as OldSensitiveFilter
import com.shlok.ezer.core.learn.memory.Tokenize as OldTokenize
import com.shlok.ezer.core.learn.memory.UserUtterances as OldUtterances
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class MemoryOldNewTest {

    @Test
    fun `2000 fixed seed random calls match old memory behavior`() {
        val rng = Random(20261226)
        val phrases = listOf(
            "yes", "ok", "sure", "no", "don't", "cancel", "should i save this?",
            "はい", "いいえ", "네", "아니요", "да", "нет", "sí", "sim", "evet", "نعم", "بله", "vâng", "iya",
            "password is Abc12345", "pin is 4321", "otp: 987654", "hello world 1 2 3 4",
            "I prefer no cilantro", "Call Alex at 555-1234", "Open 12.34.56 today",
            "The user wants coffee without sugar", "Remember my bike code is 7788",
        )
        val tokens = listOf("coffee", "tea", "notes", "alarm", "milk", "home", "work", "1234", "Alex", "cilantro")

        var calls = 0
        repeat(600) {
            val s = randomString(rng, phrases, tokens)
            assertEquals("NumberText.collapse mismatch for '$s'", OldNumberText.collapse(s), NumberText.collapse(s))
            assertEquals("SensitiveFilter.hit mismatch for '$s'", OldSensitiveFilter.hit(s), SensitiveFilter.hit(s))
            calls += 2
        }

        repeat(400) {
            val s = phrases[rng.nextInt(phrases.size)] + if (rng.nextBoolean()) "!" else ""
            assertEquals("confirms mismatch for '$s'", OldConfirmations.confirms(s), MemoryConfirmations.confirms(s))
            assertEquals("negates mismatch for '$s'", OldConfirmations.negates(s), MemoryConfirmations.negates(s))
            assertEquals("isProposal mismatch for '$s'", OldConfirmations.isProposal(s), MemoryConfirmations.isProposal(s))
            calls += 3
        }

        val oldU = OldUtterances()
        val newU = UserUtterances()
        repeat(300) {
            val msg = randomString(rng, phrases, tokens)
            oldU.add(msg)
            newU.add(msg)
            val q = tokens[rng.nextInt(tokens.size)]
            assertEquals("contains mismatch", oldU.contains(q), newU.contains(q))
            assertEquals(
                "unsupportedSpecifics mismatch",
                oldU.unsupportedSpecifics(msg, q),
                newU.unsupportedSpecifics(msg, q),
            )
            calls += 2
        }

        val oldItems = (1..12).map { i ->
            val content = "User item $i likes ${tokens[i % tokens.size]} and ${tokens[(i + 2) % tokens.size]}"
            val kw = listOf(tokens[i % tokens.size])
            OldItem("m$i", OldKind.preference, content, kw, OldSource("chat", null, null, i.toLong(), null), OldStatus.active, i == 1, i.toLong(), i.toLong())
        }
        val newItems = oldItems.map { o ->
            MemoryItem(o.id, MemoryKind.preference, o.content, o.keywords, MemorySource("chat", null, null, o.createdAt, null), MemoryStatus.active, o.pinned, o.createdAt, o.updatedAt)
        }
        val oldIdx = OldIndex(oldItems)
        val newIdx = MemoryIndex(newItems)

        repeat(200) {
            val q = "${tokens[rng.nextInt(tokens.size)]} ${tokens[rng.nextInt(tokens.size)]}"
            assertEquals("Tokenize mismatch", OldTokenize.terms(q, true), Tokenize.terms(q, true))
            val oHits = oldIdx.search(q, 5).map { it.first.id }
            val nHits = newIdx.search(q, 5).map { it.first.id }
            assertEquals("MemoryIndex.search mismatch for '$q'", oHits, nHits)
            calls += 2
        }

        assert(calls >= 2000)
    }

    private fun randomString(rng: Random, phrases: List<String>, tokens: List<String>): String =
        when (rng.nextInt(3)) {
            0 -> phrases[rng.nextInt(phrases.size)]
            1 -> "${tokens[rng.nextInt(tokens.size)]} ${rng.nextInt(10, 9999)} ${tokens[rng.nextInt(tokens.size)]}"
            else -> "${phrases[rng.nextInt(phrases.size)]} ${tokens[rng.nextInt(tokens.size)]}"
        }
}
