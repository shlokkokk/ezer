package com.shlok.ezer.core.engine.agent.end

import com.shlok.ezer.core.agent.ChainLink
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.FailureCode
import com.shlok.ezer.core.agent.GuardWhy
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.model.RetryPolicy
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.net.ProxyFailure

/** Says why a task ended without a result. The app sets [localized] so that people read it in their language; the English text is for everything else. */
object FailureTexts {
    @Volatile var localized: ((FailureCode) -> String)? = null

    fun text(code: FailureCode): String = localized?.invoke(code) ?: fallback(code)
    fun failed(code: FailureCode, kind: FailKind): TaskState.Failed = TaskState.Failed(text(code), kind, code)

    private const val MODELS = "Settings › Models"
    private const val PROXY = "Settings › App › Network proxy"
    private const val LATER = "Try again later"

    fun fallback(code: FailureCode): String = when (code) {
        FailureCode.Cancelled -> "Cancelled"
        FailureCode.Aborted -> "The task was interrupted unexpectedly"
        is FailureCode.StepLimit -> "Reached the step limit of ${code.maxSteps} steps; the task was not finished."
        is FailureCode.TaskLimit -> "Stopped: this task used the ${code.limit} tokens allowed for one task."
        FailureCode.ProactiveBudget -> "Proactive features reached today's budget limit. They resume automatically when the local date changes."
        is FailureCode.NoNewData -> "No new data was read ${code.limit} times in a row, so the task stopped."
        is FailureCode.GuardStop -> "Safely stopped (${code.code.wire}): ${why(code.why)}."

        FailureCode.CloseoutNoResult -> "The task steps were completed, but the model did not return a result."
        FailureCode.NoAnswer -> "The model stopped acting without giving an answer."
        FailureCode.ToolCallAsText -> "The server did not recognize the model's tool call and returned it as plain text, so it could not run."
        is FailureCode.NothingDone -> "Nothing was done: the model only wrote an answer. It said: “${code.said}”"
        FailureCode.ContentRefused -> "The model refused to process this content. Rephrase the task or try another model."
        FailureCode.ContextTooLong -> "The conversation exceeds the model's context length. Use a model with a longer context, or split the task into smaller parts."
        is FailureCode.ModelException -> "Model call error: ${code.detail}"
        is FailureCode.BadResponse -> unreadable(code)

        FailureCode.ModelAuth -> "The model service rejected the request: the API key is invalid or lacks permission. Check in Settings that the API key is correct and allowed to use this model."
        FailureCode.IllegalHeader -> "The API key contains unusable characters. In $MODELS, paste only the key itself, without notes, line breaks or emoji."
        FailureCode.QuotaExceeded -> "The model account quota is used up. Check the balance or plan with your provider."
        FailureCode.ModelRateLimited -> "The model service is rate limiting and requests were still too frequent after retrying. $LATER, or check the account's rate limits."
        is FailureCode.SignInExpired -> "The ${code.account} sign-in has expired. Sign in again with ${code.account} in $MODELS."
        is FailureCode.AccountPlanNotAllowed ->
            "Your ${code.account} subscription plan cannot use this API (HTTP 403). ${note(code.detail)}Use a ${code.account} API key instead, or pick another model in $MODELS."
        FailureCode.ChatGptLimitReached ->
            "The ChatGPT quota is used up. $LATER. You can check usage in ChatGPT Settings › Usage (chatgpt.com/settings/usage); the Plus 5-hour quota is shared with other apps signed in with ChatGPT. You can also switch models for now."
        is FailureCode.ChatGptNotEligible ->
            "This account cannot use its ChatGPT quota in other apps (it needs Plus or Pro, and the region and account settings must allow it). ${note(code.detail)}You can switch to another model."

        is FailureCode.ModelNotFound -> notFound(code)
        is FailureCode.ModelNotAvailable ->
            "Model ${named(code.model)} is not enabled for this account or you lack permission. Pick another model in $MODELS, or enable it in the provider console."
        is FailureCode.ToolsUnsupported ->
            "Model ${named(code.model)} does not support tool calls, and Ezer needs tools to work. Pick a model with tool calling in $MODELS."
        is FailureCode.ReasoningEffortRejected ->
            "The model does not accept the selected reasoning effort. The server replied: ${code.detail}. In $MODELS, set reasoning effort to default or a level the server supports."
        is FailureCode.ServiceTierRejected ->
            "OpenAI does not accept the selected response speed. ${if (code.detail.isEmpty()) "" else "The server replied: ${code.detail}. "}" +
                "In $MODELS › Providers, open this model and set response speed to default or another available tier."

        FailureCode.Network -> "Could not connect to the model service, even after retrying. Check the network and the Base URL."
        FailureCode.StreamCut ->
            "The connection was closed upstream before the model finished replying, even after retrying. This usually means an unstable network, or a relay or gateway with a short idle timeout (common when the model thinks for a long time). $LATER."
        is FailureCode.Server -> "The model service returned an error (HTTP ${code.status}${code.detail?.let { ": $it" }.orEmpty()}). $LATER."
        FailureCode.ProxyUnreachable ->
            "Could not reach the network proxy, or the proxy did not forward this request, even after retrying. Check that the proxy is running and that the address and port in $PROXY are correct; clear it if you do not need a proxy."
        FailureCode.ProxyAuthFailed -> "The network proxy rejected the username or password (HTTP 407). Check the username and password in the proxy address in $PROXY."

        is FailureCode.GroupUnavailable ->
            "Model group \"${code.group}\" has no available model${inBrackets(code.detail)}. Check in $MODELS that group members are enabled and have the needed capabilities, or try again later."
        is FailureCode.GroupExhausted -> "Every model in group \"${code.group}\" has hit its limit${inBrackets(code.detail)}. $LATER or adjust the group settings."
        is FailureCode.ChainFailed ->
            fallback(code.primary) + code.trail.joinToString("; ", " This task tried the whole fallback chain and every model failed: ", ".") { "\"${it.name}\"${it.tag}: ${it.summary}" }
    }

    private fun named(model: String) = "\"${model.ifEmpty { "current model" }}\""
    private fun note(detail: String) = if (detail.isEmpty()) "" else "Server note: $detail. "
    private fun inBrackets(detail: String) = if (detail.isEmpty()) "" else " ($detail)"

    private fun notFound(code: FailureCode.ModelNotFound): String {
        val unnamed = code.model.isEmpty()
        val check = if (unnamed) "Check the model name and Base URL in $MODELS."
        else "Go to $MODELS and check the model name (use the full model ID, for example a Gemini model looks like gemini-flash-latest) or switch to the matching preset."
        if (code.detail.isEmpty()) return (if (unnamed) "Model not found. " else "Model \"${code.model}\" does not exist at this provider. ") + check
        val which = if (unnamed) "" else "Calling model \"${code.model}\": "
        return "${which}the server replied: ${code.detail}. The model name may be wrong, or the service may be temporarily unavailable. $check"
    }

    private fun unreadable(code: FailureCode.BadResponse): String {
        val what = "The model returned content that could not be parsed" + if (code.detail.isEmpty()) "" else ": ${code.detail}"
        return if (code.inStream) "$what. The error happened mid-stream and persisted after retrying, most likely a temporary relay or provider problem. $LATER, or switch models."
        else "$what. Check that the Base URL and API type match."
    }

    private fun why(why: GuardWhy): String = when (why) {
        GuardWhy.NoProgress -> "the screen stayed the same after several actions"
        GuardWhy.NoProgressUnresponsive -> "could not read this screen's controls and taps and swipes had no effect; the app may not respond to Ezer's automation"
        GuardWhy.Circling -> "kept returning to the same few screens without making progress"
        GuardWhy.ReadLoop -> "the page did not change and repeated reads did not find the needed content"
        GuardWhy.TooManyFailures -> "actions failed repeatedly"
        GuardWhy.SandboxLoop -> "the same command kept failing when repeated unchanged"
    }
}

/** The reason that the user is told for an error of a model. What a server says goes in without keys and without the full stop that the sentence around it has. */
fun failureOf(e: ModelError): FailureCode = when (e) {
    is ModelError.Auth -> FailureCode.ModelAuth
    is ModelError.IllegalHeader -> FailureCode.IllegalHeader
    is ModelError.QuotaExceeded -> FailureCode.QuotaExceeded
    is ModelError.RateLimited -> FailureCode.ModelRateLimited
    is ModelError.ProactiveBudgetExceeded -> FailureCode.ProactiveBudget
    is ModelError.TaskLimitReached -> FailureCode.TaskLimit(e.limit)
    is ModelError.ModelNotFound -> FailureCode.ModelNotFound(e.model, unended(e.detail))
    is ModelError.ModelNotAvailable -> FailureCode.ModelNotAvailable(e.model)
    is ModelError.ToolsUnsupported -> FailureCode.ToolsUnsupported(e.model)
    is ModelError.ContextTooLong -> FailureCode.ContextTooLong
    is ModelError.ContentRefused -> FailureCode.ContentRefused
    is ModelError.ReasoningEffortRejected -> FailureCode.ReasoningEffortRejected(unended(e.detail))
    is ModelError.ServiceTierRejected -> FailureCode.ServiceTierRejected(if (e.detail.isBlank()) "" else unended(e.detail))
    is ModelError.Network -> FailureCode.Network
    is ModelError.StreamCut -> FailureCode.StreamCut
    is ModelError.Proxy -> if (e.failure == ProxyFailure.AuthFailed) FailureCode.ProxyAuthFailed else FailureCode.ProxyUnreachable
    is ModelError.Server -> FailureCode.Server(e.status, serverWords(e.detail))
    is ModelError.BadResponse -> FailureCode.BadResponse(e.detail, e.inStream)
    is ModelError.SignInExpired -> FailureCode.SignInExpired(e.account)
    is ModelError.AccountPlanNotAllowed -> FailureCode.AccountPlanNotAllowed(e.account, unended(e.detail))
    is ModelError.ChatGptLimitReached -> FailureCode.ChatGptLimitReached
    is ModelError.ChatGptNotEligible -> FailureCode.ChatGptNotEligible(unended(e.detail))
    is ModelError.GroupUnavailable -> FailureCode.GroupUnavailable(e.group, e.detail)
    is ModelError.GroupExhausted -> FailureCode.GroupExhausted(e.group, e.detail)
    is ModelError.ChainFailed -> FailureCode.ChainFailed(failureOf(e.primary), e.entries.map { (name, error) ->
        ChainLink(name, tagOf(error), error.message.orEmpty().lineSequence().first().takeWhole(LINK_CHARS))
    })
}

private const val LINK_CHARS = 80
private val PAGE_STARTS = listOf("<!", "<html", "<head", "<body")
private val SPACES = Regex("\\s+")

private fun tagOf(e: ModelError): String = " " + when (e) {
    is ModelError.Server -> "HTTP ${e.status}"
    is ModelError.RateLimited -> "HTTP 429"
    else -> RetryPolicy.label(e)
}

/** Null when a server sent a whole page instead of a reason. */
private fun serverWords(raw: String?): String? {
    val said = raw?.trim().orEmpty()
    if (PAGE_STARTS.any { said.startsWith(it, ignoreCase = true) }) return null
    return Redactor.text(said.replace(SPACES, " ")).trim().ifEmpty { null }?.let(::unended)
}

private fun unended(s: String) = if (s.endsWith("..")) s else s.removeSuffix(".")
