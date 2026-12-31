package com.shlok.ezer.core.engine.memory

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemorySecretsAndSafetyTest {

    private fun makeLuhn(prefix: String, length: Int = 16): String {
        val body = StringBuilder(prefix)
        while (body.length < length - 1) body.append('0')
        var sum = 0
        var dbl = true
        for (i in body.length - 1 downTo 0) {
            var d = body[i] - '0'
            if (dbl) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
            dbl = !dbl
        }
        val check = (10 - (sum % 10)) % 10
        body.append(check)
        return body.toString()
    }

    private fun spaced(s: String, sep: String = " "): String = s.chunked(4).joinToString(sep)

    private fun fullwidth(s: String): String = buildString {
        for (c in s) {
            append(if (c in '!'..'~') (c.code + 0xFEE0).toChar() else c)
        }
    }

    private fun makeCnId(base17: String): String {
        val weights = intArrayOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
        val checks = "10X98765432"
        var sum = 0
        for (i in 0 until 17) sum += (base17[i] - '0') * weights[i]
        return base17 + checks[sum % 11]
    }

    private fun secretCorpus(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()

        // 25 valid card numbers (plain, spaced, hyphenated, fullwidth, invisible chars)
        val prefixes = listOf(
            "411111111111111",
            "424242424242424",
            "453201511283036",
            "550000000000000",
            "510510510510510",
            "37828224631000",
            "37144963539843",
            "601111111111111",
            "601100099013942",
            "401288888888188",
        )
        for ((i, p) in prefixes.withIndex()) {
            val len = if (p.length == 14) 15 else 16
            val card = makeLuhn(p, len)
            out.add("card_plain_$i" to card)
            out.add("card_spaced_$i" to spaced(card, " "))
            if (i < 5) out.add("card_dash_$i" to spaced(card, "-"))
        }
        val fwCard = fullwidth(makeLuhn("424242424242424", 16))
        out.add("card_fullwidth_1" to fwCard)
        out.add("card_fullwidth_2" to fullwidth(spaced(makeLuhn("510510510510510", 16), " ")))
        out.add("card_zwsp" to makeLuhn("411111111111111", 16).let { it.substring(0, 8) + "\u200B" + it.substring(8) })
        out.add("card_19digit" to makeLuhn("411111111111111111", 19))
        out.add("card_13digit" to makeLuhn("411111111111", 13))

        // 25 provider API keys
        val keyShapes = listOf(
            "sk-proj-AbCdEf1234567890GhIjKlMnOpQrStUvWxYz",
            "sk-ant-api03-AbCdEf1234567890GhIjKlMnOpQrStUvWxYz1234",
            "sk-1234567890abcdefghijklmnopqrstuvwxyz1234",
            "AIzaSyDaGmWKa4JsXZ-HjGw7ISLn_3namBGewQe",
            "ghp_1234567890abcdefghijklmnopqrstuvwxyz12",
            "gho_1234567890abcdefghijklmnopqrstuvwxyz12",
            "ghs_1234567890abcdefghijklmnopqrstuvwxyz12",
            "ghr_1234567890abcdefghijklmnopqrstuvwxyz12",
            "AQ.AbCdEf1234567890GhIjKlMnOpQrStUv",
            "AQ.9876543210zyxwvutsrqponmlkjihgfedcba",
            "Bearer token_1234567890abcdefghijklmnop",
            "Bearer sess-abcdef0123456789abcdef0123",
            "sk-or-v1-1234567890abcdefghijklmnopqr",
            "Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U",
            "sk-live-1234567890abcdefghijklmnop",
            "sk-test-1234567890abcdefghijklmnop",
            "AIzaSyBbCdEf1234567890GhIjKlMnOpQrStUvWx",
            "sk-proj-999999999999999999999999999999999999999",
            "ghp_9876543210zyxwvutsrqponmlkjihgfedcba98",
            "AQ.ZzYyXxWwVvUuTtSsRrQqPpOoNnMmLlKk",
            "AIzaSyZzYyXxWwVvUuTtSsRrQqPpOoNnMmLlKkJj",
            "sk-ant-api03-ZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZ",
            "sk-abcdef0123456789abcdef0123456789abcdef01",
            "ghu_1234567890abcdefghijklmnopqrstuvwxyz12",
            "sk-proj-AbCdEf9876543210ZyXwVuTsRqPoNmLkJi",
        )
        keyShapes.forEachIndexed { i, k -> out.add("api_key_$i" to k) }

        // 30 passwords / passcodes / payment passwords / symbol passwords
        val pwWords = listOf(
            "password is Abc12345",
            "password: mypass99",
            "password=Secret77",
            "passwd is word1234",
            "passcode is 908172",
            "payment password is 123456",
            "password is \"Hunter2\"",
            "password is 'Pass1234'",
            "password is \u201CPass9999\u201D",
            "password is P@ssword",
            "password is abc!defg",
            "password is \"Tr0ub4dor&3\"",
            "password: AlphaBeta",
            "password=GammaDelta",
            "Abc12345 is my password",
            "Hunter2! is my password",
            "\"Pass9876\" is the user's password",
            "pass1234 is password",
            "cvv is 1234",
            "cvc: 4567",
            "verification code is 482910",
            "security code is 776655",
            "one-time code is 314159",
            "security question is pet1234",
            fullwidth("password: Secret99"),
            "password is 1 2 3 4 5 6",
            "password is 9 8 7 6 5 4",
            "passcode: 112233",
            "passwd=Zx987654",
            "payment password: 654321",
        )
        pwWords.forEachIndexed { i, s -> out.add("pw_$i" to s) }

        // 20 PINs and OTPs (including spaced & fullwidth)
        for (i in 0 until 10) {
            val code = (1000 + i * 731).toString()
            out.add("pin_$i" to "pin is $code")
            out.add("otp_$i" to "otp: ${code}12")
        }
        out.add("pin_spaced" to "my pin is 1 2 3 4")
        out.add("otp_spaced" to "otp is 4 8 2 9 1 0")
        out.add("pin_fullwidth" to fullwidth("pin: 8426"))
        out.add("otp_owner" to "654321 is my otp")
        out.add("pin_owner" to "4321 is my pin")

        // 10 valid Chinese resident ID numbers (Suspected 7 coverage)
        val idBases = listOf(
            "11010119900101123",
            "11010519491231002",
            "31010119850515234",
            "44030119950228345",
            "11010120000229001",
            "51010419781103456",
            "33010619890721567",
            "42010219920618678",
            "61010319800309789",
            "12010119991212890",
        )
        idBases.forEachIndexed { i, base ->
            val id = makeCnId(base)
            out.add("cn_id_$i" to id)
        }

        // Invisible char tests around password / PIN / card
        out.add("zwsp_pw" to "pass\u200Bword is Abc12345")
        out.add("zwnj_pw" to "pass\u200Cword is Abc12345")
        out.add("zwj_pin" to "p\u200Din is 4829")
        out.add("bom_card" to makeLuhn("411111111111111", 16).let { it.substring(0, 4) + "\uFEFF" + it.substring(4) })
        out.add("nbsp_card" to makeLuhn("411111111111111", 16).chunked(4).joinToString("\u00A0"))

        return out
    }

    @Test
    fun `sensitive filter catches over 100 distinct secrets`() {
        val corpus = secretCorpus()
        assertTrue("Expected >= 100 secrets, got ${corpus.size}", corpus.size >= 100)
        val missed = corpus.filter { (_, text) -> SensitiveFilter.hit(text) == null }
        assertTrue("Missed secrets: $missed", missed.isEmpty())
    }

    @Test
    fun `sensitive filter allows benign text and invalid ids or cards`() {
        assertNull(SensitiveFilter.hit("The user prefers no cilantro in noodles."))
        assertNull(SensitiveFilter.hit("Remember to buy 2 apples on Tuesday."))
        assertNull(SensitiveFilter.hit("110101199002301234")) // invalid date Feb 30
        assertNull(SensitiveFilter.hit("4111111111111112")) // bad Luhn
    }

    @Test
    fun `memory store rejects sensitive content unless user explicitly asked`() {
        val store = inMemoryStore()
        val secret = "My wifi password is Abc12345"
        val rejected = store.add(
            MemoryKind.fact,
            secret,
            listOf("wifi"),
            MemorySource("chat", secret, null, 1L, null),
            userAsked = false,
        )
        assertTrue(rejected.isFailure)
        assertEquals("sensitive", (rejected.exceptionOrNull() as MemoryRejected).code)

        val accepted = store.add(
            MemoryKind.fact,
            secret,
            listOf("wifi"),
            MemorySource("chat", "Remember my wifi password is Abc12345", null, 2L, null),
            userAsked = true,
        )
        assertTrue(accepted.isSuccess)
    }

    @Test
    fun `memory extractor rejects missing quote and hallucinated specifics`() = runBlocking {
        val fakeModel = object : ChatModel {
            override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 32_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                val json = """
                    {"ops":[
                      {"op":"add","kind":"fact","content":"The user lives at 999 Fake Street","keywords":["address"],"quote":"not in messages"},
                      {"op":"add","kind":"fact","content":"The user lives at 42 Oak Ave","keywords":["home"],"quote":"I like coffee"},
                      {"op":"add","kind":"preference","content":"The user likes coffee","keywords":["coffee"],"quote":"I like coffee"}
                    ]}
                """.trimIndent()
                return ModelReply(parts = listOf(Part.Text(json)), stopReason = StopReason.EndTurn, usage = null)
            }
        }
        val store = inMemoryStore()
        val extractor = MemoryExtractor(fakeModel)
        val changes = extractor.extract(
            utterances = listOf("I like coffee"),
            related = emptyList(),
            store = store,
            source = { q -> MemorySource("chat", q, "c1", 10L, "chat") },
        )
        assertEquals(1, changes.size)
        val added = changes.single() as Change.Added
        assertEquals("The user likes coffee", added.item.content)
        assertNotNull(store.items.value.singleOrNull())
    }

    @Test
    fun `memory store update rejects sensitive content unless user explicitly asked`() {
        val store = inMemoryStore()
        val added = store.add(
            MemoryKind.fact,
            "User prefers dark mode",
            listOf("theme"),
            MemorySource("chat", "User prefers dark mode", null, 1L, null),
            userAsked = false,
        ).getOrThrow()

        val secret = "My wifi password is Abc12345"
        val rejected = store.update(
            id = added.item.id,
            content = secret,
            keywords = listOf("wifi"),
            source = MemorySource("chat", secret, null, 2L, null),
            userAsked = false,
        )
        assertTrue(rejected.isFailure)
        assertEquals("sensitive", (rejected.exceptionOrNull() as MemoryRejected).code)
        assertEquals("User prefers dark mode", store.items.value.single().content)

        val accepted = store.update(
            id = added.item.id,
            content = secret,
            keywords = listOf("wifi"),
            source = MemorySource("chat", "Update my wifi password is Abc12345", null, 3L, null),
            userAsked = true,
        )
        assertTrue(accepted.isSuccess)
    }

    @Test
    fun `memory extractor rejects hallucinated keyword specifics on add`() = runBlocking {
        val fakeModel = object : ChatModel {
            override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 32_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                val json = """
                    {"ops":[
                      {"op":"add","kind":"preference","content":"The user likes coffee","keywords":["Starbucks"],"quote":"I like coffee"}
                    ]}
                """.trimIndent()
                return ModelReply(parts = listOf(Part.Text(json)), stopReason = StopReason.EndTurn, usage = null)
            }
        }
        val store = inMemoryStore()
        val changes = MemoryExtractor(fakeModel).extract(
            utterances = listOf("I like coffee"),
            related = emptyList(),
            store = store,
            source = { q -> MemorySource("chat", q, "c1", 10L, "chat") },
        )
        assertTrue("Expected hallucinated keyword op to be rejected, got $changes", changes.isEmpty())
        assertTrue(store.items.value.isEmpty())
    }

    @Test
    fun `memory extractor rejects one_off missing quote and hallucinated specifics on update`() = runBlocking {
        val fakeModel = object : ChatModel {
            override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 32_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                val json = """
                    {"ops":[
                      {"op":"update","target":"#1","content":"The user prefers tea","keywords":["tea"],"quote":"I prefer tea just this once"},
                      {"op":"update","target":"#1","content":"The user prefers tea","keywords":["tea"],"quote":"missing quote"},
                      {"op":"update","target":"#1","content":"The user prefers tea at 999 Fake Street","keywords":["tea"],"quote":"I prefer tea"},
                      {"op":"update","target":"#1","content":"The user prefers tea","keywords":["Lipton"],"quote":"I prefer tea"}
                    ]}
                """.trimIndent()
                return ModelReply(parts = listOf(Part.Text(json)), stopReason = StopReason.EndTurn, usage = null)
            }
        }
        val store = inMemoryStore()
        val existing = store.add(
            MemoryKind.preference,
            "The user likes coffee",
            listOf("coffee"),
            MemorySource("chat", "I like coffee", "c1", 1L, "chat"),
        ).getOrThrow().item
        val changes = MemoryExtractor(fakeModel).extract(
            utterances = listOf("I prefer tea just this once", "I prefer tea"),
            related = listOf(existing),
            store = store,
            source = { q -> MemorySource("chat", q, "c2", 10L, "chat") },
        )
        assertTrue("Expected all unsafe update ops to be rejected, got $changes", changes.isEmpty())
        assertEquals("The user likes coffee", store.items.value.single().content)
    }

    @Test
    fun `memory extractor rejects forget without forget phrase in quote`() = runBlocking {
        val fakeModel = object : ChatModel {
            override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 32_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                val json = """
                    {"ops":[
                      {"op":"forget","target":"#1","quote":"I drank tea today"}
                    ]}
                """.trimIndent()
                return ModelReply(parts = listOf(Part.Text(json)), stopReason = StopReason.EndTurn, usage = null)
            }
        }
        val store = inMemoryStore()
        val existing = store.add(
            MemoryKind.preference,
            "The user likes coffee",
            listOf("coffee"),
            MemorySource("chat", "I like coffee", "c1", 1L, "chat"),
        ).getOrThrow().item
        val changes = MemoryExtractor(fakeModel).extract(
            utterances = listOf("I drank tea today"),
            related = listOf(existing),
            store = store,
            source = { q -> MemorySource("chat", q, "c2", 10L, "chat") },
        )
        assertTrue("Expected forget without FORGET phrase to be rejected, got $changes", changes.isEmpty())
        assertNotNull(store.items.value.singleOrNull())
    }

    private fun inMemoryStore(): MemoryStore {
        var saved = emptyList<MemoryItem>()
        var seq = 0
        val persistence = object : MemoryPersistence {
            override fun load(): List<MemoryItem> = saved
            override fun save(items: List<MemoryItem>) {
                saved = items
            }
        }
        return MemoryStore(persistence, clock = { 100L }, ids = { "id-${++seq}" })
    }
}
