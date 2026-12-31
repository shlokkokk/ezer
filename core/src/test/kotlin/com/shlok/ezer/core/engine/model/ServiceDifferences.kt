package com.shlok.ezer.core.engine.model

/** The differences of the services that are wanted. Each name stands with its reason in the list of the part. */
internal object ServiceDifferences {
    private const val SOUND = "sound \\d+ \\w+"
    private const val WAV = "$SOUND audio/wav (?:16000|24000)"
    private const val NO_RAW = "(?: raw 0 \\w+ null)?"

    /** The name, what was asked, and what came of it before and now. */
    private class Wanted(val name: String, about: String, result: String) {
        val line = Regex("^$about \\| $result( \\| .*)?$")
    }

    private val all = listOf(
        // Pictures.
        Wanted("token numbers and prompt of all services", "picture (?:DashScope|Seedream|Zhipu|SiliconFlow|Xai) .*", "image/png 4x3 (\\w+) null((?:, image/png 4x3 \\w+ null)?)null -> image/png 4x3 \\1 (?:R|null)\\2Usage\\(.*\\)"),
        Wanted("one lost picture of several", "picture (?:OpenAI|Seedream|Zhipu|Xai) load \\d+", "NotFetched .* -> image/png .*"),
        Wanted("three tries to load", "picture \\w+ load 500", "(NotFetched .*) -> \\1 \\| 2 => 4 requests"),
        Wanted("an address nobody can use", "picture \\w+ junk \\d", "IllegalArgumentException -> BadResponse.*"),
        Wanted("a blank behind the address", "picture OpenAI  https://p.example/v1  \\d", "(.*) -> \\1 \\| .*/v1%20/images.*"),
        Wanted("one table of errors", "(?:picture Gemini|google voice) 402 .*", "Server 402 \\{\\} -> QuotaExceeded"),
        Wanted("one table of errors", "(?:picture Gemini|google voice) 400 .*content_policy_violation.*", "Server 400 no -> ContentRefused"),
        // Videos.
        Wanted("an unclear order", "video .* order (?:200|5\\d\\d) .*", "(?:BadResponse|Server).* -> Unconfirmed"),
        Wanted("a state nobody can read", "video .* junk once", "BadResponse -> video .*"),
        Wanted("a shape or size the service does not have", "video OpenAi .* (?:7:5 \\w+|\\S+ 9p) \\d+ \\w+", "video .* -> Unsupported"),
        Wanted("the first picture gives the shape", "video (?:Wan wan2.7-i2v|Hailuo|Kling).* 7:5 .* true", "Unsupported -> video .*"),
        Wanted("no compression", "video OpenAi .*", "(video .*) -> \\1 \\| .*Accept-Encoding, identity.*"),
        Wanted("an address with a user name", "video host https://a@api.*", "openai-videos -> null"),
        // Speech.
        Wanted("a WAV file tells its rate", "(?:speech|stream|google voice) .*", "($SOUND audio/wav) null($NO_RAW) -> \\1 16000\\2"),
        Wanted("raw sound becomes a file", "(?:speech|stream|google voice) .*", "(?:$SOUND audio/(?:pcm|wav) (?:null|24000)$NO_RAW|BadAudio) -> $WAV$NO_RAW"),
        Wanted("a file stays a file", "speech .* pcm (?:mp3|id3|ogg)", "$SOUND audio/wav 24000 -> $SOUND audio/(?:mpeg|ogg) null"),
        Wanted("no sound is an error", "(?:speech|stream|google voice) .*", "$SOUND audio/\\w+ (?:null|16000|24000)$NO_RAW -> (?: raw 0 \\w+ )?BadAudio"),
        Wanted("speech is ordered once", "stream .* (?:json|raw unknown)", ".* ->  raw (?:0 \\w+ BadAudio|1000 \\w+ null) \\| 2 => 1 requests"),
        Wanted("speech is ordered once", "stream .* json", "( raw 0 \\w+ BadAudio) -> \\1 \\| 2 => 1 requests"),
        Wanted("a format that is not offered", "stream .* ogg [\\w -]+", ".* ->  raw 0 \\w+ Unsupported"),
        // Decisions.
        Wanted("nothing sent, nothing counted", "decision .*", "InvalidRequest(?: used null 0)? -> InvalidRequest used "),
    )

    /** [line] is "question | old -> new" and, behind it, the first request that is not the same. */
    fun reason(line: String): String? = all.firstOrNull { it.line.matches(line) }?.name
}
