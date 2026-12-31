package com.shlok.ezer.core.engine.prompt

import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.prompt.PersonaStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlin.random.Random
import com.shlok.ezer.core.prompt.Feedback as FormerFeedback
import com.shlok.ezer.core.prompt.PersonaPrompt as FormerPersona
import com.shlok.ezer.core.prompt.PromptVersion as FormerVersion

class PromptOldNewTest {
    private val pieces = listOf(
        "Ezer", "Android", "google", "gооgle", " ", "  ", "\n", "\r\n", "\t", "<persona>", "</ persona >", "</per\u200Dsona>", "＜/persona x＞", "<personas>", "<b>", "\"", "&", "&amp;", "\u202E", "\u2066", "\u0000", "\u0007", "é", "e\u0301",
        "नमस्ते", "مرحبا", "名前", "😀", "👩\u200D💻", "👍🏽", "🇮🇳", "-", "·", "'", "’", "\u200C", "\u200D", "!", ".", "/", "System", "UI", "play", "store", "security", "x".repeat(30), "٣", "Αndroid", "{{name}}", "\uD83D",
    )

    private fun text(r: Random, most: Int) = List(r.nextInt(most)) { pieces.random(r) }.joinToString("")

    @Test fun `names and own words come out as before`() {
        repeat(20_000) { seed ->
            val r = Random(seed)
            val name = text(r, 6)
            val body = if (seed % 50 == 0) text(r, 8).repeat(2_000) else text(r, 12)
            val style = PersonaStyle(PersonaStyle.Base.entries.random(r), PersonaStyle.Level.entries.random(r), PersonaStyle.Level.entries.random(r), PersonaStyle.Level.entries.random(r))
            assertEquals(FormerPersona.nickname(name), PersonaPrompt.nickname(name))
            assertEquals(name, FormerPersona.nicknameAccepted(name), PersonaPrompt.nicknameAccepted(name))
            assertEquals(name, FormerPersona.imitates(name), PersonaPrompt.imitates(name))
            assertEquals(FormerPersona.content(body, style), PersonaPrompt.content(body, style))
            // Before, a long name could end in half an emoji.
            assertEquals(FormerPersona.escapeName(name).trimEnd { it.isHighSurrogate() }, PersonaPrompt.escapeName(name).trimEnd { it.isHighSurrogate() })
            if (seed % 20 == 0) assertEquals(FormerPersona.layer("Me", body, style, name), PersonaPrompt.layer("Me", body, style, name))
        }
        assertFalse(PersonaPrompt.escapeName("x".repeat(39) + "😀").last().isHighSurrogate())
    }

    @Test fun `every text for the model is the one it was`() {
        assertEquals(FormerFeedback.keys.toList(), Feedback.keys.toList())
        for (key in Feedback.keys) assertEquals(runCatching { FormerFeedback[key] }.getOrNull(), runCatching { Feedback[key] }.getOrNull())
        assertEquals(FormerFeedback.section("failure."), Feedback.section("failure."))
        val odd = "intro\n## a\n\none\n\n## A b\ntwo\n## b.c_1\n## d\n\n\n"
        assertEquals(FormerFeedback.parse(odd), Feedback.parse(odd))
        val tools = listOf(ToolSpec("a", "does ä", "{}"), ToolSpec("b", "", "{\"type\":\"object\"}"))
        assertEquals(FormerVersion.of("Sys", tools), PromptVersion.of("Sys", tools))
        assertEquals(FormerVersion.of("", emptyList()), PromptVersion.of("", emptyList()))
    }
}
