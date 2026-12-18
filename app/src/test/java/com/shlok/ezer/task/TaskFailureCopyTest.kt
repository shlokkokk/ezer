package com.shlok.ezer.task

import com.shlok.ezer.core.safety.guard.GuardCode
import com.shlok.ezer.core.agent.ChainLink
import com.shlok.ezer.core.agent.FailKind
import com.shlok.ezer.core.agent.FailureCode
import com.shlok.ezer.core.agent.FailureTexts
import com.shlok.ezer.core.agent.GuardWhy
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.i18n.ResFileTexts
import com.shlok.ezer.i18n.UiText
import com.shlok.ezer.i18n.UiTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskFailureCopyTest {
    private val folders = ResFileTexts.languages

    
    private val samples: List<Pair<FailureCode, List<String>>> = listOf(
        FailureCode.StepLimit(37) to listOf("37"),
        FailureCode.CloseoutNoResult to emptyList(),
        FailureCode.NoNewData(4) to listOf("4"),
        FailureCode.NoAnswer to emptyList(),
        FailureCode.ToolCallAsText to emptyList(),
        FailureCode.ModelException("BoomX") to listOf("BoomX"),
        FailureCode.ModelAuth to emptyList(),
        FailureCode.IllegalHeader to emptyList(),
        FailureCode.QuotaExceeded to emptyList(),
        FailureCode.ProactiveBudget to emptyList(),
        FailureCode.ModelNotFound("", "") to emptyList(),
        FailureCode.ModelNotFound("modelQ", "") to listOf("modelQ"),
        FailureCode.ModelNotFound("", "saidW") to listOf("saidW"),
        FailureCode.ModelNotFound("modelQ", "saidW") to listOf("modelQ", "saidW"),
        FailureCode.ModelNotAvailable("modelQ") to listOf("modelQ"),
        FailureCode.ModelNotAvailable("") to emptyList(),
        FailureCode.ToolsUnsupported("modelQ") to listOf("modelQ"),
        FailureCode.ContextTooLong to emptyList(),
        FailureCode.ContentRefused to emptyList(),
        FailureCode.ReasoningEffortRejected("saidW") to listOf("saidW"),
        FailureCode.ServiceTierRejected("") to emptyList(),
        FailureCode.ServiceTierRejected("saidW") to listOf("saidW"),
        FailureCode.ModelRateLimited to emptyList(),
        FailureCode.Network to emptyList(),
        FailureCode.ProxyUnreachable to emptyList(),
        FailureCode.ProxyAuthFailed to emptyList(),
        FailureCode.Server(503, null) to listOf("503"),
        FailureCode.Server(400, "saidW") to listOf("400", "saidW"),
        FailureCode.StreamCut to emptyList(),
        FailureCode.BadResponse("", inStream = true) to emptyList(),
        FailureCode.BadResponse("saidW", inStream = false) to listOf("saidW"),
        FailureCode.ChatGptLimitReached to emptyList(),
        FailureCode.ChatGptNotEligible("") to emptyList(),
        FailureCode.ChatGptNotEligible("saidW") to listOf("saidW"),
        FailureCode.SignInExpired("AcctX") to listOf("AcctX"),
        FailureCode.AccountPlanNotAllowed("AcctX", "") to listOf("AcctX"),
        FailureCode.AccountPlanNotAllowed("AcctX", "saidW") to listOf("AcctX", "saidW"),
        FailureCode.ChainFailed(FailureCode.StepLimit(37), listOf(ChainLink("mainM", " HTTP 429", "x"), ChainLink("backB", " network", "y")))
            to listOf("37", "mainM", "HTTP 429", "backB", "network"),
        FailureCode.GroupUnavailable("grpG", "") to listOf("grpG"),
        FailureCode.GroupUnavailable("grpG", "saidW") to listOf("grpG", "saidW"),
        FailureCode.GroupExhausted("grpG", "") to listOf("grpG"),
        FailureCode.GroupExhausted("grpG", "saidW") to listOf("grpG", "saidW"),
        FailureCode.Cancelled to emptyList(),
        FailureCode.Aborted to emptyList(),
    ) + GuardWhy.entries.map { FailureCode.GuardStop(GuardCode.SandboxLoop, it) to listOf("sandbox_loop") }

    @Test fun everyFailureCodeHasTextWithItsArgumentsInEveryLanguage() {
        val previous = UiText.source
        try {
            folders.forEach { (folder, locale) ->
                UiText.source = ResFileTexts(folder, locale)
                samples.forEach { (code, args) ->
                    val text = failureText(code)
                    assertTrue("$folder $code", text.isNotBlank())
                    assertFalse("$folder $code: $text", Regex("""%\d*\$?[sd]""").containsMatchIn(text))
                    args.map { a -> a.toLongOrNull()?.let { String.format(locale, "%d", it) } ?: a }
                        .forEach { assertTrue("$folder $code lacks $it: $text", text.contains(it)) }
                }
            }
        } finally {
            UiText.source = previous
        }
    }

    @Test fun codedFailuresFollowTheSelectedLanguage() {
        val previous = UiText.source
        try {
            val failure = FailureTexts.failed(FailureCode.ModelRateLimited, FailKind.Model)
            UiText.source = object : UiTexts by ResFileTexts.english {
                override fun string(id: Int, args: Array<out Any?>) = "[xx] " + ResFileTexts.english.string(id, args)
            }
            val other = localizeTaskFailure(failure) as TaskState.Failed
            assertTrue(other.reason, other.reason.startsWith("[xx] "))
            assertEquals(FailKind.Model, other.kind)
            assertEquals(FailureCode.ModelRateLimited, other.code)
            UiText.source = ResFileTexts.english
            val step = localizeTaskFailure(FailureTexts.failed(FailureCode.StepLimit(12), FailKind.StepLimit)) as TaskState.Failed
            assertEquals("Reached the 12-step limit; the task is not finished.", step.reason)
        } finally {
            UiText.source = previous
        }
    }

    @Test fun unstructuredFailuresAndSuccessfulAnswersRemainUntouched() {
        val failure = TaskState.Failed("the reason stored in the old record", FailKind.GaveUp)
        val success = TaskState.Succeeded("answer")
        assertSame(failure, localizeTaskFailure(failure))
        assertSame(success, localizeTaskFailure(success))
    }
}
