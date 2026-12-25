package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.decision.DecisionConfig
import com.shlok.ezer.core.model.GeneratedImage
import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageDialect
import com.shlok.ezer.core.model.ImageError
import com.shlok.ezer.core.model.ImageModel
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.StreamingTtsModel
import com.shlok.ezer.core.model.TtsAudioPart
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsModel
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse
import com.shlok.ezer.core.model.VideoEndpoint
import com.shlok.ezer.core.model.VideoOutput
import com.shlok.ezer.core.model.VideoRequest
import com.shlok.ezer.core.model.decision.DecisionModel
import com.shlok.ezer.core.model.oauth.AccountSignInException
import com.shlok.ezer.core.model.usage.AllowanceSource
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okio.ByteString.Companion.toByteString
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import com.shlok.ezer.core.model.GeminiImageModel as OldGeminiImages
import com.shlok.ezer.core.model.GeminiTtsModel as OldGeminiVoice
import com.shlok.ezer.core.model.ModelCatalog as OldCatalog
import com.shlok.ezer.core.model.OpenAiImagesModel as OldImages
import com.shlok.ezer.core.model.OpenAiSpeechModel as OldVoice
import com.shlok.ezer.core.model.VendorImageModel as OldVendorImages
import com.shlok.ezer.core.model.VideoBackends as OldVideoBackends
import com.shlok.ezer.core.model.decision.GoogleDecisionModel as OldGoogleDecisions
import com.shlok.ezer.core.model.decision.SystemOneDecisionModel as OldSystemOne
import com.shlok.ezer.core.model.oauth.XaiAuth as OldXai
import com.shlok.ezer.core.model.usage.ProviderAllowanceClient as OldAllowances

/** A clock on which a second takes a millisecond, for those who only wait. */
@OptIn(InternalCoroutinesApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal object Hurry : CoroutineDispatcher(), Delay {
    private val one = Executors.newSingleThreadScheduledExecutor { Thread(it, "hurry").apply { isDaemon = true } }
    override fun dispatch(context: CoroutineContext, block: Runnable) = one.execute(block)
    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        one.schedule({ with(continuation) { resumeUndispatched(Unit) } }, timeMillis, TimeUnit.MICROSECONDS)
    }
    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): kotlinx.coroutines.DisposableHandle =
        one.schedule(block, timeMillis, TimeUnit.MICROSECONDS).let { planned -> kotlinx.coroutines.DisposableHandle { planned.cancel(false) } }
}

/** The old and the new part get the same questions and the same answers. Every difference has to be a wanted one. */
class ServicesOldNewTest {
    private fun compare(about: String, answer: (Asked, Int) -> Said, old: suspend (OkHttpClient) -> Any?, new: suspend (OkHttpClient) -> Any?) {
        val (before, after) = listOf(old, new).map { ask ->
            val wire = Wire(answer)
            var result = ""
            runBlocking(Hurry) { result = runCatching { ask(wire.http) }.fold(::write, ::write) }
            synchronized(wire.asked) { wire.asked.map(Asked::toString) } to result
        }
        compared++
        if (before == after) return
        val requests = before.first.zip(after.first).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> (a.commonPrefixWith(b).length - 30).coerceAtLeast(0).let { at -> " | ${a.drop(at).take(200)} => ${b.drop(at).take(200)}" } }
            ?: if (before.first.size == after.first.size) "" else " | ${before.first.size} => ${after.first.size} requests"
        val line = "$about | ${before.second} -> ${after.second}$requests".replace("\n", "~")
        if (ServiceDifferences.reason(line) == null) unwanted += line
    }

    private fun write(value: Any?): String = when (value) {
        is ImageResponse -> value.images.joinToString(transform = ::write) + value.usage
        is GeneratedImage -> "${value.mime} ${value.width}x${value.height} ${value.bytes.toByteString().sha1().hex()} ${value.revisedPrompt}"
        is VideoOutput -> "video ${value.bytes?.size} ${value.url} ${value.mime} ${value.jobId} ${value.durationMs}"
        is TtsResponse -> "sound ${value.bytes.size} ${value.bytes.toByteString().sha1().hex()} ${value.mime} ${value.sampleRate}"
        else -> value.toString()
    }
    private fun write(error: Throwable): String = when (error) {
        is ImageError.NotFetched -> "NotFetched ${write(error.reason)}"
        is ImageError -> error.javaClass.simpleName
        is AccountSignInException -> "$error"
        is ModelError -> OldNewBench.write(error)
        else -> error.javaClass.simpleName
    }

    private val refusals = listOf(
        says("""{"error":{"message":"no such","code":"model_not_found"}}""", 404), says("{}", 401), says("""{"error":{"message":"country"}}""", 403), says("{}", 402), says("""{"error":{"message":"slow"}}""", 429), says("<html>x</html>", 500),
        says("""{"error":{"message":"bad size"}}""", 400), says("""{"error":{"code":"content_policy_violation","message":"no"}}""", 400), says("", 503), says("{}"), says("<html>"), says("[]"), says(""),
    )

    @Test fun pictures() {
        fun pairs(name: String, base: String = "https://p.example/v1/"): (OkHttpClient) -> Pair<ImageModel, ImageModel> = { http ->
            when (name) {
                "OpenAI" -> OldImages(base, "KEY", "m", drawAll, http, mapOf("User-Agent" to "UA")) to OpenAiImagesModel(base, "KEY", "m", drawAll, http, mapOf("User-Agent" to "UA"))
                "Gemini" -> OldGeminiImages(base, "KEY", "m", drawAll, http) to GeminiImageModel(base, "KEY", "m", drawAll, http)
                else -> ImageDialect.valueOf(name).let { OldVendorImages(it, base, "KEY", "wan2.7-m", drawAll, http) to VendorImageModel(it, base, "KEY", "wan2.7-m", drawAll, http) }
            }
        }
        val full = """{"data":[{"b64_json":"$png64","revised_prompt":"R"},{"url":"https://cdn.example/a"}],"usage":{"input_tokens":5,"output_tokens":6},"images":[{"url":"https://cdn.example/a"}],"output":{"choices":[{"message":{"content":[{"image":"https://cdn.example/a"}]}}]},"candidates":[{"content":{"parts":[{"text":"T"},{"inlineData":{"mimeType":"image/png","data":"$png64"}}]}}],"usageMetadata":{"promptTokenCount":3,"candidatesTokenCount":4}}"""
        val mini = """{"data":{"image_urls":["https://cdn.example/a"],"image_base64":[]},"base_resp":{"status_code":0}}"""
        val pictures = listOf(ImageReference(png(), "image/png"), ImageReference(png(5, 5), "image/jpeg"))
        for (name in listOf("OpenAI", "Gemini") + ImageDialect.entries.map { it.name }) {
            val both = pairs(name)
            fun ask(about: String, wish: ImageRequest, answer: (Asked, Int) -> Said) = compare("picture $name $about", answer, { both(it).first.generate(wish) }, { both(it).second.generate(wish) })
            val good = { asked: Asked, _: Int -> if ("cdn" in asked.url.host) Said(200, png(), "image/png") else says(if (name == "MiniMax") mini else full) }
            for (aspect in ImageAspect.entries) for (count in listOf(1, 3)) for (given in 0..2) ask("$aspect $count $given", ImageRequest("a \u4E2D \"b\"", aspect, count, pictures.take(given)), good)
            for (refusal in refusals) ask("${refusal.status} ${refusal.body.decodeToString()}", ImageRequest("x")) { _, _ -> refusal }
            for (base in listOf("https://p.example", "https://p.example/compatible-mode/v1", "https://p.example/api/v1", "https://p.example/api/paas/v4", "https://p.example/anthropic/v1/", "https://p.example/v1beta", "junk", " https://p.example/v1 "))
                for (given in 0..1) compare("picture $name $base $given", good, { pairs(name, base)(it).first.generate(ImageRequest("x", references = pictures.take(given))) }, { pairs(name, base)(it).second.generate(ImageRequest("x", references = pictures.take(given))) })
            for (status in listOf(403, 404, 500)) ask("load $status", ImageRequest("x")) { asked, n -> if ("cdn" in asked.url.host) says("", status) else good(asked, n) }
        }
    }

    @Test fun videos() {
        for (films in Films.entries) {
            val (old, new) = OldVideoBackends.of(films.id)!! to VideoBackends.of(films.id)!!
            val base = old.defaultBaseUrl ?: mapOf("openai-videos" to "https://api.openai.com/v1", "dashscope-wan" to "https://dashscope-intl.aliyuncs.com/api/v1", "minimax-hailuo" to "https://api.minimax.io/v1", "zhipu-cogvideo" to "https://api.z.ai/api/paas/v4",
                "siliconflow-video" to "https://api.siliconflow.com/v1").getValue(films.id)
            same("$films models", old.models + old.modelHint + old.defaultBaseUrl, new.models + new.modelHint + new.defaultBaseUrl)
            for (model in old.models) {
                val can = old.capabilities(model)
                same("$films $model", can, new.capabilities(model))
                fun ask(about: String, wish: VideoRequest, answer: (Asked, Int) -> Said) = compare("video $films $model $about", answer, { old.create(VideoEndpoint(base, "KEY", model, it)).generate(wish) {} }, { new.create(VideoEndpoint(base, "KEY", model, it)).generate(wish) {} })
                fun answers(state: (Int) -> Said): (Asked, Int) -> Said {
                    // The old part and the new one ask one after the other.
                    val asked = HashMap<Int, Int>()
                    return { one, n -> when { films.orders(one) -> says(films.taken).also { asked.clear() }; "retrieve" in one.path -> says("""{"file":{"download_url":"https://cdn.example/v"}}"""); one.path.endsWith("/content") -> Said(200, ByteArray(9), "video/mp4"); else -> state(asked.merge(0, 1, Int::plus)!! - 1) } }
                }
                for (aspect in can.aspects + "7:5") for (resolution in can.resolutions + "9p") for (seconds in listOf(can.durations.first, 6, 99)) for (frame in listOf(null, png()))
                    ask("$aspect $resolution $seconds ${frame != null}", VideoRequest("a \"b\"", seconds, aspect, resolution, frame, frame?.let { "image/png" }), answers { says(films.ready) })
                val usual = VideoRequest("x", can.durationsFor(can.resolutions.first()).first(), can.aspects.first(), can.resolutions.first())
                for (refusal in refusals) ask("order ${refusal.status} ${refusal.body.decodeToString()}", usual) { _, _ -> refusal }
                ask("runs", usual, answers { n -> says(if (n < 3) films.runs else films.ready) })
                ask("failed", usual, answers { says(films.failed) })
                ask("busy once", usual, answers { n -> if (n == 0) says("", 503) else says(films.ready) })
                ask("junk once", usual, answers { n -> if (n == 0) says("<html>") else says(films.ready) })
            }
        }
        for (url in listOf("https://api.openai.com", "https://api.openai.com/v1/", "http://api.openai.com", "https://api.klingai.com", "https://klingai.com", "https://api.z.ai/v1", "https://api.z.ai/api/paas/v4", "https://API.MINIMAX.IO/v1", "junk", "", "https://api.openai.com:8443/v1", "https://a@api.openai.com/v1"))
            same("video host $url", OldVideoBackends.forBaseUrl(url)?.id, VideoBackends.forBaseUrl(url)?.id)
    }

    @Test fun speech() {
        val can = TtsCapabilities(maxChars = 20, formats = setOf("wav", "mp3", "pcm"))
        val samples = ByteArray(1_000) { it.toByte() }
        val wav = Pcm16.wav(samples, 16_000)
        val header = mapOf("x-audio-sample-rate" to "16000", "x-audio-channels" to "1")
        fun wavSized(size: Int) = wav.copyOf().also { java.nio.ByteBuffer.wrap(it).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(40, size) }
        val sounds = mapOf(
            "wav" to Said(200, wav, "audio/wav"), "wav -1" to Said(200, wavSized(-1), "audio/wav"), "wav 0" to Said(200, wavSized(0), "audio/wav"), "wav short" to Said(200, wavSized(10), "audio/wav"), "mp3" to Said(200, byteArrayOf(-1, -5) + samples, "audio/mpeg"), "id3" to Said(200, "ID3".toByteArray() + samples),
            "ogg" to Said(200, "OggS".toByteArray() + samples), "raw" to Said(200, samples, "audio/pcm", header), "raw odd" to Said(200, samples + 1, "audio/pcm", header), "raw unknown" to Said(200, samples, "audio/pcm"), "raw bad rate" to Said(200, samples, "audio/pcm", mapOf("x-audio-sample-rate" to "x")),
            "empty" to Said(200, ByteArray(0), "audio/pcm", header), "json" to says("""{"error":"x"}"""),
        )
        val wishes = listOf(TtsRequest("Hi \"x\"", "v"), TtsRequest("Hi", "v", 1.25f, "mp3"), TtsRequest("Hi", "v", format = "pcm"), TtsRequest("Hi"), TtsRequest(" ", "v"), TtsRequest("x".repeat(21), "v"), TtsRequest("Hi", "v", format = "ogg"))
        suspend fun hear(model: StreamingTtsModel, wish: TtsRequest): String {
            var raw = ByteArray(0)
            val seen = StringBuilder()
            val end = runCatching { model.streamAudio(wish).collect { part -> when (part) { is TtsAudioPart.Pcm -> { raw += part.bytes; seen.append("") } ; is TtsAudioPart.Complete -> seen.append(write(part.response)) } } }.exceptionOrNull()
            return "$seen raw ${raw.size} ${raw.toByteString().sha1().hex()} ${end?.let(::write)}"
        }
        for (base in listOf("https://v.example/v1", "https://api.openai.com/v1", "junk")) for (wish in wishes) for ((about, sound) in sounds) {
            fun pair(http: OkHttpClient) = OldVoice(base, "KEY", "m", can, http) to OpenAiSpeechModel(base, "KEY", "m", can, http)
            compare("speech $base ${wish.text.take(3)} ${wish.voice} ${wish.format} $about", { _, _ -> sound }, { pair(it).first.synthesize(wish) }, { pair(it).second.synthesize(wish) })
            compare("stream $base ${wish.text.take(3)} ${wish.voice} ${wish.format} $about", { _, _ -> sound }, { hear(pair(it).first, wish) }, { hear(pair(it).second, wish) })
        }
        for (refusal in refusals + says("""{"error":{"message":"Unknown parameter: 'stream_format'"}}""", 400)) {
            fun pair(http: OkHttpClient) = OldVoice("https://v.example/v1", "KEY", "m", can, http) to OpenAiSpeechModel("https://v.example/v1", "KEY", "m", can, http)
            val about = "${refusal.status} ${refusal.body.decodeToString()}"
            val once = { _: Asked, n: Int -> if (n == 0) refusal else Said(200, wav, "audio/wav") }
            compare("speech $about", once, { pair(it).first.synthesize(wishes[0]) }, { pair(it).second.synthesize(wishes[0]) })
            compare("stream $about", once, { hear(pair(it).first, wishes[0]) }, { hear(pair(it).second, wishes[0]) })
        }
        fun google(mime: String, sound: ByteArray) = says("""{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"$mime","data":"${Base64.getEncoder().encodeToString(sound)}"}}]}}]}""")
        val said = listOf("audio/L16;codec=pcm;rate=16000", "audio/L16", "audio/wav", "audio/pcm;rate=0", "").flatMap { mime -> listOf(samples, wav, ByteArray(0)).map { google(mime, it) } }
        for ((n, answer) in (said + refusals).withIndex()) for (wish in if (n == 0) wishes else wishes.take(1)) {
            fun pair(http: OkHttpClient): Pair<TtsModel, TtsModel> = OldGeminiVoice(apiKey = "KEY", model = "m", capabilities = can, http = http) to GeminiTtsModel(apiKey = "KEY", model = "m", capabilities = can, http = http)
            compare("google voice ${answer.status} ${answer.body.decodeToString().replace(Regex("[A-Za-z0-9+/]{99,}"), "~")} ${wish.format} ${wish.voice}", { _, _ -> answer }, { pair(it).first.synthesize(wish) }, { pair(it).second.synthesize(wish) })
        }
    }

    @Test fun lists() {
        val entries = listOf(
            """{"id":"a"}""", """{"id":"b","name":"N","context_length":128000,"architecture":{"input_modalities":["text","image"],"output_modalities":["text"]},"supported_parameters":["tools","reasoning"]}""", """{"id":"c","architecture":{"modality":"text+image->text"}}""",
            """{"id":"d","type":"embedding"}""", """{"id":"e","capabilities":{"vision":true,"function_calling":false,"reasoning":{"supported":true,"effort":["low","high"]}}}""", """{"id":"f","context_window":"5000","supports_reasoning":true,"supports_image_in":false}""", """{"slug":"g","display_name":"G","visibility":"hide"}""",
            """{"slug":"h","visibility":"list","supported_reasoning_levels":[{"effort":"high"},{"effort":"low"}]}""", """{"id":"i","api":{"responses":{"base_url":"https://r.example"},"messages":{"base_url":"https://m.example"}}}""", """{"id":"j","api":{"other":{"base_url":"https://r.example"}}}""",
            """{"id":"k","api":{"chat-completions":{"base_url":"https://r.example","compatibility":{"reasoning_field":"reasoning"}}}}""", """{"id":"l","supported_endpoints":["/v1/responses","/chat/completions"]}""", """{"id":"m","limit":{"context":77},"modalities":{"input":["text"],"output":["image"]}}""", """{"id":""}""", """{"x":1}""", "5", "null",
            """{"id":"n","max_context_length":-5,"effort":{"supported_levels":["max"]}}""", """{"id":"o","type":"vlm","architecture":{"output_modalities":["image"]}}""", """{"id":7}""",
        )
        val anthropic = """{"data":[{"id":"a","display_name":"A","max_input_tokens":200000,"capabilities":{"image_input":{"supported":true},"thinking":{"supported":true,"types":{"adaptive":{"supported":true},"enabled":{"supported":false}}},"effort":{"supported":true,"max":{"supported":true},"low":{"supported":true}}}},{"id":"b"}],"has_more":false}"""
        val gemini = """{"models":[{"name":"models/a","displayName":"A","inputTokenLimit":9,"thinking":true,"supportedGenerationMethods":["generateContent"]},{"name":"models/b","supportedGenerationMethods":["embedContent"]},{"name":"c"}]}"""
        val bodies = entries.map { """{"data":[$it]}""" } + listOf("""{"data":[${entries.joinToString(",")}]}""", """{"models":[${entries.joinToString(",")}]}""", """{"data":[]}""", """{"data":{}}""", """[{"id":"a"}]""", anthropic, gemini)
        for (base in listOf("https://l.example/v1/", "https://l.example", "junk", "https://api.cloudflare.com/client/v4/accounts/x/ai/v1")) for (answer in bodies.map { says(it) } + refusals) {
            val about = "$base ${answer.status} ${answer.body.decodeToString().take(300)}"
            compare("list openai $about", { _, _ -> answer }, { OldCatalog(it).openAiCompat(base, "KEY", mapOf("User-Agent" to "UA")) }, { ModelCatalog(it).openAiCompat(base, "KEY", mapOf("User-Agent" to "UA")) })
            compare("list anthropic $about", { _, _ -> answer }, { OldCatalog(it).anthropic(base, "KEY") }, { ModelCatalog(it).anthropic(base, "KEY") })
            compare("list gemini $about", { _, _ -> answer }, { OldCatalog(it).gemini(base, "KEY") }, { ModelCatalog(it).gemini(base, "KEY") })
        }
    }

    @Test fun decisions() {
        fun answer(choice: String, a: String, b: String, fits: String, more: String = "") = says("""{"answers":{"choice":{"type":"choice","choice":"$choice","probabilities":{"a":$a,"b":$b}$more},"applicable":{"type":"noul","noul":$fits}},"usage":{"input_tokens":7,"output_tokens":2}}""")
        val answers = listOf(
            answer("a", "0.9", "0.1", "0.8"), answer("b", "0.9", "0.1", "0.8"), answer("a", "0.9", "0.105", "0.8"), answer("a", "0.9", "0.2", "0.8"), answer("a", "0.5", "0.5", "1"), answer("a", "\"0.9\"", "0.1", "0.8"), answer("a", "0.9", "0.1", "2"), answer("a", "1", "0", "0", ",\"confidence\":0.5"),
            answer("a", "1", "0", "0", ",\"confidence\":\"x\""), answer("c", "1", "0", "0"), says("""{"answers":{}}"""), answer("a", "NaN", "0", "0"),
        ) + refusals
        for (answer in answers) for ((about, options, fits) in listOf(Triple("usual", mapOf("a" to "A", "b" to "B"), "F?"), Triple("no fit", mapOf("a" to "A", "b" to "B"), null), Triple("empty", emptyMap(), "F?"), Triple("blank", mapOf("a" to ""), "F?"))) {
            for (google in listOf(true, false)) for (url in listOf("https://d.example/x", "http://d.example/x", DecisionConfig.GOOGLE_ENDPOINT)) {
                val used = StringBuilder()
                fun old(http: OkHttpClient): DecisionModel = if (google) OldGoogleDecisions(url, "KEY", "m", http, { usage, n -> used.append("$usage $n") }) else OldSystemOne(url, "KEY", "m", http, onUsage = { usage, n -> used.append("$usage $n") })
                fun new(http: OkHttpClient): DecisionModel = if (google) GoogleDecisionModel(url, "KEY", "m", http, { usage, n -> used.append("$usage $n") }) else SystemOneDecisionModel(url, "KEY", "m", http, onUsage = { usage, n -> used.append("$usage $n") })
                suspend fun ask(model: DecisionModel): String { used.clear(); return runCatching { model.choose(JsonPrimitive("s"), "Which?", options, fits) }.fold(::write, ::write) + " used $used" }
                compare("decision $google $url $about ${answer.status} ${answer.body.decodeToString()}", { _, _ -> answer }, { ask(old(it)) }, { ask(new(it)) })
            }
        }
    }

    @Test fun accounts() {
        val bodies = listOf(
            """{"balance_infos":[{"currency":"USD","total_balance":"1.50"},{"currency":"EUR","total_balance":"2"}]}""", """{"balance_infos":[]}""", """{"balance_infos":[{"currency":"usd","total_balance":"1"}]}""", """{"code":0,"data":{"available_balance":3.2},"status":true}""", """{"code":5,"data":{"available_balance":3.2},"status":true}""",
            """{"code":20000,"status":true,"data":{"totalBalance":"7.10"}}""", """{"data":{"limit_remaining":4.5,"limit_reset":"monthly"}}""", """{"data":{"limit_remaining":null}}""", """{"data":{}}""",
        )
        for (source in AllowanceSource.entries) for (answer in bodies.map { says(it) } + refusals)
            compare("allowance $source ${answer.status} ${answer.body.decodeToString()}", { _, _ -> answer }, { OldAllowances(it).query(source, "KEY") }, { ProviderAllowanceClient(it).query(source, "KEY") })

        val found = """{"issuer":"https://auth.x.ai","device_authorization_endpoint":"https://auth.x.ai/d","token_endpoint":"https://auth.x.ai/t","userinfo_endpoint":"https://auth.x.ai/u"}"""
        val device = """{"device_code":"DC","user_code":"UC","verification_uri":"https://accounts.x.ai/v","expires_in":60,"interval":5}"""
        val token = """{"access_token":"AT","refresh_token":"RT","expires_in":100,"scope":"openid api:access"}"""
        val pending = says("""{"error":"authorization_pending"}""", 400)
        val polls = mapOf(
            "good" to listOf(says(token)), "waits" to listOf(pending, says("""{"error":"slow_down"}""", 400), says(token)), "odd" to listOf(says("", 500), says(token)), "denied" to listOf(says("""{"error":"access_denied"}""", 400)), "expired" to listOf(says("""{"error":"expired_token"}""", 400)), "never" to listOf(pending),
            "500" to listOf(says("", 500)), "html" to listOf(says("<html>")), "no token" to listOf(says("{}")), "scope" to listOf(says("""{"access_token":"AT","scope":"openid"}""")),
        )
        for ((about, answers) in polls) for ((about2, first, second) in listOf(Triple("", says(found), says(device)), Triple("page", says(found), says(device.replace("accounts.x.ai", "evil.example"))), Triple("evil", says(found.replace("https://auth.x.ai/t", "https://auth.x.ai@evil.example/t")), says(device)),
            Triple("issuer", says(found.replace("\"https://auth.x.ai\"", "\"https://b.example\"")), says(device)), Triple("no code", says(found), says("{}")), Triple("no list", says("", 500), says(device)), Triple("refused", says(found), says("""{"error":"x"}""", 400)))) {
            var n = 0
            val wire = { asked: Asked, _: Int -> when { asked.path.endsWith("configuration") -> first.also { n = 0 }; asked.path == "/d" -> second; asked.path == "/t" -> answers[minOf(n++, answers.size - 1)]; else -> says("""{"sub":"u","email":"u@x.example"}""") } }
            val opened = ArrayList<String>()
            suspend fun run(sign: suspend (clock: () -> Long, sleep: suspend (Long) -> Unit) -> String): String { opened.clear(); var time = 0L; return runCatching { sign({ time }, { time += it }) }.fold({ it }, ::write).replace(Regex("\"expiresAtMs\":\\d+"), "") + opened }
            compare("xai $about $about2", wire, { http -> run { clock, sleep -> OldXai(http, now = clock).signIn({ opened += it }, {}, sleep).toJson() } }, { http -> run { clock, sleep -> XaiAuth(http, now = clock).signIn({ opened += it }, {}, sleep).toJson() } })
        }
    }

    companion object {
        private var compared = 0
        private val unwanted = java.util.Collections.synchronizedList(ArrayList<String>())
        private fun same(about: String, old: Any?, new: Any?) {
            compared++
            if (old != new && ServiceDifferences.reason("$about | $old -> $new") == null) unwanted += "$about | $old -> $new"
        }

        @AfterClass @JvmStatic fun report() {
            System.getenv("SERVICE_DIFFERENCES")?.let { java.io.File(it).writeText(unwanted.joinToString("\n")) }
            println("$compared compared, ${unwanted.size} unwanted")
            assertTrue("${unwanted.size} of $compared are different:\n" + unwanted.take(60).joinToString("\n") { it.take(700) }, unwanted.isEmpty())
        }
    }
}
