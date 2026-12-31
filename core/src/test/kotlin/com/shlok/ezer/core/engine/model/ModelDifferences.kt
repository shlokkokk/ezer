package com.shlok.ezer.core.engine.model

/** The differences that are wanted. Each name stands with its reason in the list of the part. */
internal object ModelDifferences {
    private class Wanted(val name: String, val fits: (Case, Outcome, Outcome) -> Boolean)

    /** The name of the difference, or null when nobody wanted it. */
    fun reason(case: Case, old: Outcome, new: Outcome): String? = all.firstOrNull { it.fits(case, old, new) }?.name

    /** An error of [status] that got a better name because of [words]. Never more requests than before. */
    private fun error(name: String, result: String, words: String, before: String = "Server|Auth|RateLimited|ContextTooLong") = Wanted(name) { case, old, new ->
        refused.containsMatchIn(case.about) && Regex(words).containsMatchIn(case.about) && new.result.startsWith(result) && Regex(before).matchesAt(old.result, 0) && new.requests <= old.requests && new.shown == null
    }

    private val refused = Regex("^\\d{3} ")
    private fun Case.odd(vararg numbers: Int) = numbers.any { about.startsWith("odd $it ") }
    private fun String.plain() = replace("\\n\\n", "").replace("\n\n", "")
    private val broken = Regex("BadResponse|StreamCut")

    private val all = listOf(
        error("unknown model", "ModelNotFound", "does not exist|valid model"),
        error("too long", "ContextTooLong", "^413|too long|exceeds|context_length_exceeded"),
        error("empty account", "QuotaExceeded", "^402|credit balance|insufficient_quota"),
        error("wrong Gemini key", "Auth", "API key not valid"),
        error("country", "ModelNotAvailable", "Country|unsupported_country"),
        error("effort", "ReasoningEffortRejected", "reasoning_effort"),
        error("content", "ContentRefused", "content_filter|content_policy"),
        error("time to wait", "RateLimited", "rate_limit_exceeded|try again in|retry after"),
        error("overloaded", "Server 529", "overloaded"),
        error("408", "Network", "^408"),
        Wanted("web page") { case, old, new -> "<html>" in case.about && old.result.replace("<html>x</html>", "") == new.result },
        Wanted("no useless request") { case, old, new -> Regex("upstream|stream_options").containsMatchIn(case.about) && new.result == old.result && new.requests < old.requests },
        Wanted("time to wait") { case, old, new -> case.about.startsWith("wait") && old.result in setOf("RateLimited null", "RateLimited -1000") && new.result.startsWith("RateLimited") },
        Wanted("error in a good answer") { case, old, new ->
            Regex("^(in stream|in reply|empty error)").containsMatchIn(case.about) && (broken.matchesAt(old.result, 0) || (case.service == Service.Responses && "parts=[]" in old.result)) && new.requests == 1
        },
        Wanted("include") { case, old, new -> case.service == Service.Responses && "'include'" in case.about && old.requests == 1 && new.requests == 2 && "ModelReply" in new.result },

        Wanted("empty texts") { case, old, new ->
            old.result == new.result && when (case.service) {
                Service.Chat -> case.odd(3, 4, 11) || "''" in case.about
                Service.Anthropic -> case.odd(3, 4, 8, 12)
                Service.Gemini -> false
                Service.Responses -> case.odd(3, 4, 8)
            }
        },
        Wanted("broken arguments") { case, _, new -> case.odd(10) && new.sent.none { "oops" in it } },
        Wanted("foreign data") { case, old, new -> case.service == Service.Gemini && case.odd(13) && "encrypted_content" in old.sent[0] && "encrypted_content" !in new.sent[0] },
        Wanted("schema without a type") { case, old, new -> case.service == Service.Gemini && case.odd(0) && old.sent[0].replace("\"e\":{}", "\"e\":{\"type\":\"string\"}") == new.sent[0] },

        Wanted("written calls") { case, old, new -> writtenCalls(case, old, new) },
        Wanted("cut call") { case, old, new -> case.service == Service.Responses && "max_output_tokens" in case.sentBack() && old.result.replace("stopReason=ToolUse", "stopReason=MaxTokens").plain() == new.result.plain() },
        Wanted("cut call without a name") { case, old, new -> case.service == Service.Chat && "length" in case.sentBack() && broken.matchesAt(old.result, 0) && "stopReason=MaxTokens" in new.result },
        Wanted("parted summaries, all text shown") { case, old, new -> case.service == Service.Responses && old.result.plain() == new.result.plain() && (old.shown == new.shown || old.shown == null) },
        Wanted("stream for a whole reply") { case, old, new -> !case.stream && case.about.startsWith("stream") && old.result == "BadResponse false" && !new.result.startsWith("BadResponse") },
        Wanted("broken streams") { case, old, new -> case.about.startsWith("broken") && brokenStream(case, old, new) },
        Wanted("cut is never complete") { case, old, new -> case.service == Service.Chat && new.result == "StreamCut" && (old.result.startsWith("BadResponse true") || "stopReason=Other" in old.result) },
        Wanted("arguments as an object") { case, old, new -> "\"arguments\":{" in case.about && broken.matchesAt(old.result, 0) && "argsJson={\"a\":1}" in new.result },
        Wanted("empty answer") { case, old, new -> case.about == "" && old.result == "BadResponse false" && new.result == "StreamCut" },
        Wanted("odd finish of Gemini") { case, old, new -> case.service == Service.Gemini && "ToolCall" in new.result && old.result.replace("stopReason=ToolUse", "stopReason=Other") == new.result && Regex("OTHER|MALFORMED").containsMatchIn(case.about) },
        Wanted("refused or no reply") { case, _, new -> case.service == Service.Responses && ((case.about == "{}" && new.result == "BadResponse false") || ("content_filter" in case.about && new.result == "ContentRefused")) },
    )

    private fun Case.sentBack() = answers[0].getBody()!!.clone().readUtf8()

    private fun brokenStream(case: Case, old: Outcome, new: Outcome): Boolean = when (case.about.removePrefix("broken ").toInt()) {
        0, 3, 4 -> new.result == "StreamCut"
        2 -> new.result == "BadResponse true" && broken.matchesAt(old.result, 0)
        5 -> new.result == "BadResponse false"
        6, 7, 8, 9, 10 -> "parts=[Text(text=x)]" in new.result && "x" !in old.result
        else -> broken.matchesAt(new.result, 0)
    }

    /** One bracket for all: what stands in code, has an unknown name or stands alone behind a backtick is text now. Without tools it is dropped. */
    private fun writtenCalls(case: Case, old: Outcome, new: Outcome): Boolean {
        if (!case.about.startsWith("leak")) return false
        val quoted = '`' in case.about || "    <" in case.about
        val ran = "ToolCall(" in new.result
        if (ran) return case.tools.isNotEmpty() && !case.about.startsWith("leak thought") && "\"pay\"" !in case.about && (!quoted || "```\nx\n```" in case.about || "a ` b" in case.about) &&
            old.result.trimmed() == new.result.trimmed()
        return quoted || case.tools.isEmpty() || "\"pay\"" in case.about || (case.about.startsWith("leak thought") && "opaque=null" in old.result)
    }

    private fun String.trimmed() = replace(Regex("\\s+"), " ")
}
