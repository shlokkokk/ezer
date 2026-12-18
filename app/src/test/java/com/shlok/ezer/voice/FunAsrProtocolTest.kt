package com.shlok.ezer.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FunAsrProtocolTest {
    @Test fun openingAndClosingAreThePlainTextCommands() {
        val p = FunAsrProtocol()
        assertEquals(listOf("START"), p.opening())
        assertEquals(listOf("STOP"), p.closing())
        assertEquals(0L, p.packetGapMs)
    }

    @Test fun languageIsSentBeforeStart() {
        assertEquals(listOf("LANGUAGE:\u4e2d\u6587", "START"), FunAsrProtocol(AsrLanguage.Chinese).opening())
        assertEquals(listOf("LANGUAGE:\u82f1\u6587", "START"), FunAsrProtocol(AsrLanguage.English).opening())
        assertEquals(listOf("LANGUAGE:\u7ca4\u8bed", "START"), FunAsrProtocol(AsrLanguage.Cantonese).opening())
        assertEquals(listOf("START"), FunAsrProtocol(AsrLanguage.Auto).opening())
        assertEquals(LiveAsrUpdate.None, FunAsrProtocol(AsrLanguage.Chinese).read("""{"event": "language_set", "language": "\u4e2d\u6587"}"""))
    }

    @Test fun snapshotsReplaceTheWholeTextAndFinalWaitsForStopped() {
        val p = FunAsrProtocol()
        assertEquals(LiveAsrUpdate.Started, p.read("""{"event": "started"}"""))
        assertEquals(LiveAsrUpdate.Text("", ""), p.read("""{"sentences": [], "partial": "", "partial_start_ms": 0, "duration_ms": 500, "is_final": false}"""))
        assertEquals(LiveAsrUpdate.Text("", "\u4f60\u597d\uff0c\u5e2e\u3002"), p.read("""{"sentences": [], "partial": "\u4f60\u597d\uff0c\u5e2e\u3002", "partial_start_ms": 0, "duration_ms": 1000, "is_final": false}"""))
        assertEquals(
            LiveAsrUpdate.Text("\u5148\u6253\u5f00\u5fae\u4fe1\u3002", "\u7ed9\u5f20\u4e09\u53d1\u6d88\u606f"),
            p.read("""{"sentences": [{"text": "\u5148\u6253\u5f00\u5fae\u4fe1\u3002", "start": 0, "end": 1800, "spk": 0}], "partial": "\u7ed9\u5f20\u4e09\u53d1\u6d88\u606f", "partial_start_ms": 1800, "duration_ms": 3000, "is_final": false}"""),
        )
        val final = """{"sentences": [{"text": "\u5148\u6253\u5f00\u5fae\u4fe1\u3002", "start": 0, "end": 1800}, {"text": "\u7ed9\u5f20\u4e09\u53d1\u4e00\u6761\u6d88\u606f\u3002", "start": 1800, "end": 6867}], "partial": "", "partial_start_ms": 0, "duration_ms": 6867, "is_final": true}"""
        assertEquals(LiveAsrUpdate.Text("\u5148\u6253\u5f00\u5fae\u4fe1\u3002\u7ed9\u5f20\u4e09\u53d1\u4e00\u6761\u6d88\u606f\u3002", ""), p.read(final))
        assertEquals(LiveAsrUpdate.Ended("\u5148\u6253\u5f00\u5fae\u4fe1\u3002\u7ed9\u5f20\u4e09\u53d1\u4e00\u6761\u6d88\u606f\u3002"), p.read("""{"event": "stopped"}"""))
    }

    @Test fun textThatSlidesOutOfThePartialWindowIsKept() {
        val p = FunAsrProtocol()
        fun partial(text: String, start: Long, duration: Long) =
            p.read("""{"sentences": [], "partial": "$text", "partial_start_ms": $start, "duration_ms": $duration, "is_final": false}""")
        assertEquals(LiveAsrUpdate.Text("", "\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3\u8bc6\u522b\u7684\u95ee\u9898\uff0c\u9996\u5148\u9700\u8981\u6253\u5f00\u8bbe\u7f6e\u9875\u9762\u3002"), partial("\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3\u8bc6\u522b\u7684\u95ee\u9898\uff0c\u9996\u5148\u9700\u8981\u6253\u5f00\u8bbe\u7f6e\u9875\u9762\u3002", 0, 15000))
        assertEquals(
            LiveAsrUpdate.Text("\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3", "\u8bc6\u522b\u7684\u95ee\u9898\uff0c\u9996\u5148\u9700\u8981\u6253\u5f00\u8bbe\u7f6e\u9875\u9762\uff0c\u7136\u540e"),
            partial("\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3\u8bc6\u522b\u7684\u95ee\u9898\uff0c\u9996\u5148\u9700\u8981\u6253\u5f00\u8bbe\u7f6e\u9875\u9762\uff0c\u7136\u540e", 1000, 16000),
        )
        assertEquals(
            LiveAsrUpdate.Text("\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3\u8bc6\u522b\u7684\u95ee\u9898\uff0c", "\u9996\u5148\u9700\u8981\u6253\u5f00\u8bbe\u7f6e\u9875\u9762\uff0c\u7136\u540e\u627e\u5230"),
            partial("\u804a\u8bed\u97f3\u8bc6\u522b\u7684\u95ee\u9898\u3002\u9996\u5148\u9700\u8981\u6253\u5f00\u8bbe\u7f6e\u9875\u9762\uff0c\u7136\u540e\u627e\u5230", 2000, 17000),
        )
        assertEquals(
            LiveAsrUpdate.Text("\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3\u8bc6\u522b\u7684\u95ee\u9898\uff0c", "\u9996\u5148\u9700\u8981\u6253\u5f00\u8bbe\u7f6e\u9875\u9762\uff0c\u7136\u540e\u627e\u5230\u6a21\u578b"),
            partial("\u804a\u8bed\u97f3\u8bc6\u522b\u7684\u95ee\u9898\uff0c\u9996\u5148\u9700\u8981\u6253\u5f00\u8bbe\u7f6e\u9875\u9762\uff0c\u7136\u540e\u627e\u5230\u6a21\u578b", 2000, 17500),
        )
        val whole = "\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3\u8bc6\u522b\u7684\u95ee\u9898\uff0c\u9996\u5148\u9700\u8981\u6253\u5f00\u8bbe\u7f6e\u9875\u9762\uff0c\u7136\u540e\u627e\u5230\u6a21\u578b\u3002"
        assertEquals(
            LiveAsrUpdate.Text(whole, ""),
            p.read("""{"sentences": [{"text": "$whole", "start": 0, "end": 17800}], "partial": "", "partial_start_ms": 18000, "duration_ms": 18500, "is_final": false}"""),
        )
        assertEquals(
            LiveAsrUpdate.Text(whole, "\u7b2c\u4e8c\u6bb5"),
            p.read("""{"sentences": [{"text": "$whole", "start": 0, "end": 17800}], "partial": "\u7b2c\u4e8c\u6bb5", "partial_start_ms": 19000, "duration_ms": 20000, "is_final": false}"""),
        )
    }

    @Test fun finalIgnoresCarriedText() {
        val p = FunAsrProtocol()
        p.read("""{"sentences": [], "partial": "\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a", "partial_start_ms": 0, "duration_ms": 15000, "is_final": false}""")
        assertEquals(
            LiveAsrUpdate.Text("\u4eca\u5929", "\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3"),
            p.read("""{"sentences": [], "partial": "\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3", "partial_start_ms": 1000, "duration_ms": 16000, "is_final": false}"""),
        )
        assertEquals(
            LiveAsrUpdate.Text("\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3\u8bc6\u522b\u3002", ""),
            p.read("""{"sentences": [{"text": "\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3\u8bc6\u522b\u3002", "start": 0, "end": 16500}], "partial": "", "partial_start_ms": 0, "duration_ms": 16500, "is_final": true}"""),
        )
        assertEquals(LiveAsrUpdate.Ended("\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3\u8bc6\u522b\u3002"), p.read("""{"event": "stopped"}"""))
    }

    @Test fun emptyPartialKeepsCarriedText() {
        val p = FunAsrProtocol()
        p.read("""{"sentences": [], "partial": "\u4eca\u5929\u6211\u4eec\u6765\u804a\u4e00\u804a", "partial_start_ms": 0, "duration_ms": 15000, "is_final": false}""")
        p.read("""{"sentences": [], "partial": "\u6211\u4eec\u6765\u804a\u4e00\u804a\u8bed\u97f3", "partial_start_ms": 1000, "duration_ms": 16000, "is_final": false}""")
        assertEquals(
            LiveAsrUpdate.Text("\u4eca\u5929", ""),
            p.read("""{"sentences": [], "partial": "", "partial_start_ms": 16500, "duration_ms": 16500, "is_final": false}"""),
        )
    }

    @Test fun recordedLongUtterancePreviewNeverStraysFromTheFinalText() {
        val lines = FunAsrProtocolTest::class.java.getResource("/voice/funasr-long-utterance.jsonl")!!.readText().trim().lines()
        fun letters(text: String) = text.filter(Char::isLetterOrDigit).lowercase()
        val final = (FunAsrProtocol().read(lines.last()) as LiveAsrUpdate.Text).stable
        val p = FunAsrProtocol()
        var stitched = 0
        for (line in lines.dropLast(1)) {
            val locked = "\"sentences\": []" !in line
            val text = p.read(line) as LiveAsrUpdate.Text
            if (locked) { assertTrue(text.stable, final.startsWith(text.stable.take(20))); continue }
            if (text.stable.isEmpty()) continue
            stitched++
            assertTrue("${text.stable}|${text.tail}", letters(final).startsWith(letters(text.stable + text.tail)))
        }
        assertEquals(18, stitched)
        assertEquals(LiveAsrUpdate.Text(final, ""), p.read(lines.last()))
        assertEquals(LiveAsrUpdate.Ended(final), p.read("""{"event": "stopped"}"""))
    }

    @Test fun deployGuidePointsAtADocInThisRepo() {
        val path = FunAsrProtocol.DEPLOY_GUIDE.substringAfter("/blob/main/", "")
        assertTrue(path, path.isNotEmpty() && java.io.File("..", path).isFile)
    }

    @Test fun stoppedWithoutFinalIsEmpty() {
        assertEquals(LiveAsrUpdate.Ended(""), FunAsrProtocol().read("""{"event": "stopped"}"""))
    }

    @Test fun acknowledgementsDoNotChangeText() {
        val p = FunAsrProtocol()
        assertEquals(LiveAsrUpdate.None, p.read("""{"event": "hotwords_set", "hotwords": ["Ezer"]}"""))
        assertEquals(LiveAsrUpdate.None, p.read("""{"event": "language_set", "language": "\u4e2d\u6587"}"""))
    }

    @Test fun latinSentencesAreJoinedWithASpace() {
        val p = FunAsrProtocol()
        val update = p.read("""{"sentences": [{"text": "Open ChatApp"}, {"text": "and send a message"}], "partial": "", "is_final": true}""")
        assertEquals(LiveAsrUpdate.Text("Open ChatApp and send a message", ""), update)
    }

    @Test fun addressesAreNormalized() {
        assertEquals("ws://192.168.1.10:10095", FunAsrProtocol.normalize("192.168.1.10"))
        assertEquals("ws://192.168.1.10:10095", FunAsrProtocol.normalize(" 192.168.1.10:10095 "))
        assertEquals("ws://asr.lan", FunAsrProtocol.normalize("ws://asr.lan/"))
        assertEquals("ws://asr.lan:8080/asr", FunAsrProtocol.normalize("http://asr.lan:8080/asr/"))
        assertEquals("wss://asr.example.com/ws?room=1", FunAsrProtocol.normalize("https://asr.example.com/ws?room=1"))
        assertEquals("ws://[fd00::5]:10095", FunAsrProtocol.normalize("ws://[fd00::5]:10095"))
        for (url in listOf("ws://192.168.1.10:10095", "wss://asr.example.com/ws?room=1", "ws://[fd00::5]:10095")) {
            assertEquals(url, FunAsrProtocol.normalize(url))
        }
    }

    @Test fun badAddressesAreRejected() {
        for (bad in listOf("", "  ", "ftp://host", "ws://", "ws://user:pass@host:10095", "two words", "ws://host:port")) {
            assertNull(bad, FunAsrProtocol.normalize(bad))
        }
    }

    @Test fun hostOfDropsPathAndQuery() {
        assertEquals("192.168.1.10:10095", FunAsrProtocol.hostOf("ws://192.168.1.10:10095"))
        assertEquals("asr.example.com", FunAsrProtocol.hostOf("wss://asr.example.com/ws?token=x"))
    }
}
