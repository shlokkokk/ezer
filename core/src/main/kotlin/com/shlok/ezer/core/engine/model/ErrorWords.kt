package com.shlok.ezer.core.engine.model

/** Sentences of real services, in small letters. */
internal object ErrorWords {
    val NO_TOOLS = any(
        """(?:does not|doesn't|do not) support (?:tools?|functions?|function calling)\b""", """\b(?:tools?|tool use|tool calling|tool calls|function calling) (?:is|are) not (?:supported|enabled|available)""",
        "no endpoints found that support tool use", "requires --enable-auto-tool-choice",
    )
    val MODEL_CLOSED = any(
        "model.{0,80}not (?:been )?(?:activated|enabled|opened)", "modelnotopen", "not authorized to (?:access|use) (?:this|the) model", "(?:not have|no) (?:access|permission).{0,20} model",
        """model\b.{0,80}\b(?:deprecated|decommissioned|retired|discontinued|no longer (?:available|supported))""", "model_deprecated", "not a chat model", "model.{0,80}not supported (?:in|on|by|with) (?:the|this) .{0,30}endpoint",
        "(?<!\\bkey) is not supported for this endpoint",
    )
    val COUNTRY = any("unsupported_country", "country, region", "(?:country|region|location) (?:is )?not (?:supported|available|allowed)", "not (?:available|supported) in your (?:country|region|location)")
    val MODEL_UNKNOWN = any(
        "model[ _]not[ _](?:found|exists?)", """model\b.{0,120}\b(?:does not|doesn't) exist""", "not a valid model", "(?:invalid|unknown) model(?: name| id)?(?:$|[^ \\w]| [`'\"])", "no such model",
    )
    val EFFORT = Regex("""reasoning[._]effort|output_config\.effort|thinking_?level""")
    val REFUSES = any("not (?:be )?(?:supported?|allowed|permitted|available|accepted)", "unsupported", "invalid", "unknown", "unrecognized", "unexpected", "disabled", "must be", "expected", "extra")
    val QUOTA = any("insufficient_quota", "insufficient[ _]balance", "credit balance is too low")
    /** Not "limit: 60". */
    val ZERO_QUOTA = Regex("""limit: 0(?![\d.])""")
    val BAD_KEY = any("api_key_invalid", "api key not valid")
    val TOO_LONG = any(
        "context_length_exceeded", "exceed_context_size", "maximum context length", "max(?:imum)? (?:prompt|input) length", "longer than the maximum model length", "loaded with (?:a )?context length of only", "prompt (?:is too long|exceeds max length)", "(?:input|request|conversation) is too long",
        "exceeds? (?:the |this )?(?:model's |available |maximum )*context", "context (?:window|size|length) (?:is )?exceed", "than the (?:model's )?context", "input token count.{0,40}exceed",
        "\\btokens? (?:of [a-z ]{0,40})?exceeds? (?:the |max )", "too many (?:input |total )?tokens", "exceeded model token limit", "reduce the length of the (?:messages|prompt|input)", "range of input length should be",
        "tokens`? \\+ `?max_new_tokens", "\u8d85\u957f", "\u8d85\u8fc7.{0,10}\u957f\u5ea6",
    )
    private val ASKED_FOR = Regex("""limit (\d{1,12}), requested (\d{1,12})""")

    /** A minute limit that is smaller than this one request. Waiting would not help. */
    fun neverFits(words: String): Boolean = ASKED_FOR.find(words)?.destructured?.let { (limit, wanted) -> wanted.toLong() > limit.toLong() } == true

    /** Errors in a stream or in a 200 answer have a word where others have a status. */
    fun statusOf(word: String): Int? = word.toIntOrNull()?.takeIf { it in 400..599 } ?: STATUS.entries.firstOrNull { word.lowercase() in it.value }?.key

    private val STATUS = mapOf(
        400 to setOf("invalid_request_error", "invalid_argument", "bad_request"),
        401 to setOf("authentication_error", "invalid_api_key", "unauthenticated", "unauthorized"),
        402 to setOf("billing_error", "insufficient_quota", "insufficient_balance"),
        403 to setOf("permission_error", "permission_denied", "forbidden"),
        404 to setOf("not_found_error", "model_not_found"),
        413 to setOf("request_too_large"),
        429 to setOf("rate_limit_error", "rate_limit_exceeded", "rate_limited", "too_many_requests", "resource_exhausted"),
        500 to setOf("server_error", "api_error", "internal", "internal_error", "internal_server_error"),
        503 to setOf("server_is_overloaded", "slow_down", "unavailable", "service_unavailable"),
        504 to setOf("timeout_error", "deadline_exceeded", "gateway_timeout"),
        529 to setOf("overloaded_error", "overloaded"),
    )

    private fun any(vararg sentences: String) = Regex(sentences.joinToString("|"))
}
