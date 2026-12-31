package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.end.FailureTexts
import com.shlok.ezer.core.engine.agent.end.StopRules
import com.shlok.ezer.core.model.ModelError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelErrorReasonTest {
    @Test fun rateLimitHasStableFailureCode() {
        val failure = StopRules.modelFailed(ModelError.RateLimited(null))
        assertEquals(FailKind.Model, failure.kind)
        assertEquals(FailureCode.ModelRateLimited, failure.code)
        assertEquals(FailureCode.Network, StopRules.modelFailed(ModelError.Network()).code)
    }

    
    @Test fun modelNotFoundNamesTheModel() {
        assertEquals(
            "Model \"gemini\" does not exist at this provider. Go to Settings › Models and check the model name (use the full model ID, for example a Gemini model looks like gemini-flash-latest) or switch to the matching preset.",
            StopRules.modelFailed(ModelError.ModelNotFound("gemini")).reason,
        )
        assertEquals("Model not found. Check the model name and Base URL in Settings › Models.", StopRules.modelFailed(ModelError.ModelNotFound()).reason)
        assertEquals("Model \"gemini\" not found", ModelError.ModelNotFound("gemini").message)
    }

    
    @Test fun modelNotFoundCarriesWhatTheServerSaid() {
        assertEquals(
            "Calling model \"group/rpa\": the server replied: none of group/rpa's models is ready. The model name may be wrong, or the service may be temporarily unavailable. " +
                "Go to Settings › Models and check the model name (use the full model ID, for example a Gemini model looks like gemini-flash-latest) or switch to the matching preset.",
            StopRules.modelFailed(ModelError.ModelNotFound("group/rpa", "none of group/rpa's models is ready")).reason,
        )
        assertEquals(
            "the server replied: The model `x` does not exist. The model name may be wrong, or the service may be temporarily unavailable. Check the model name and Base URL in Settings › Models.",
            StopRules.modelFailed(ModelError.ModelNotFound("", "The model `x` does not exist.")).reason,
        )
        val said = StopRules.modelFailed(ModelError.ModelNotFound("m", "gone")).reason
        assertFalse(said.contains("does not exist"))
    }

    
    @Test fun quotedServerTextDropsOneTrailingPeriod() {
        fun reasons(detail: String) = listOf(
            StopRules.modelFailed(ModelError.ModelNotFound("m", detail)).reason,
            StopRules.modelFailed(ModelError.ChatGptNotEligible(detail)).reason,
            StopRules.modelFailed(ModelError.AccountPlanNotAllowed("ChatGPT", detail)).reason,
        )
        reasons("Not allowed.").forEach { assertTrue(it, it.contains("Not allowed.") && !it.contains("Not allowed..")) }
        reasons("Not allowed").forEach { assertTrue(it, it.contains("Not allowed.")) }
        reasons("Too long…").forEach { assertTrue(it, it.contains("Too long….")) }
        reasons("Wait...").forEach { assertTrue(it, it.contains("Wait....")) }
    }

    
    @Test fun modelNotAvailableNamesTheModel() {
        assertEquals(
            "Model \"qwen-max\" is not enabled for this account or you lack permission. Pick another model in Settings › Models, or enable it in the provider console.",
            StopRules.modelFailed(ModelError.ModelNotAvailable("qwen-max", "not activated")).reason,
        )
        assertEquals(
            "Model \"gemma\" does not support tool calls, and Ezer needs tools to work. Pick a model with tool calling in Settings › Models.",
            StopRules.modelFailed(ModelError.ToolsUnsupported("gemma")).reason,
        )
    }

    
    @Test fun rejectedReasoningEffortPointsToTheActualSetting() {
        val detail = "Invalid value: 'ultra'. Supported values are: 'none', 'minimal', 'low', 'medium', 'high', 'xhigh', and 'max'."
        val reason = StopRules.modelFailed(ModelError.ReasoningEffortRejected(detail)).reason
        assertTrue(reason.contains(detail.dropLast(1)))
        assertTrue(reason.contains("set reasoning effort to default"))
        assertFalse(reason.contains("Base URL"))
        assertFalse(reason.contains("API type"))
    }

    
    @Test fun chainFailedLeadsWithPrimaryAndListsTrail() {
        val primary = ModelError.RateLimited(null)
        val e = ModelError.ChainFailed(primary, listOf("inferx-main" to primary, "gemini-backup" to ModelError.Server(400)))
        val reason = StopRules.modelFailed(e).reason
        assertTrue(reason.startsWith(userReason(primary)))
        assertTrue(reason.contains("\"inferx-main\" HTTP 429"))
        assertTrue(reason.contains("\"gemini-backup\" HTTP 400"))
    }

    
    @Test fun serverErrorIncludesQuotedDetailWhenPresentAndOmitsWhenBlank() {
        val withDetail = userReason(ModelError.Server(400, "Invalid schema: Pointer '/\$defs/Filter' does not exist."))
        assertTrue(withDetail.contains("HTTP 400: Invalid schema: Pointer '/\$defs/Filter' does not exist"))
        assertFalse(withDetail.contains("does not exist.)"))

        assertEquals("The model service returned an error (HTTP 500). Try again later.", userReason(ModelError.Server(500, null)))
        assertEquals("The model service returned an error (HTTP 502). Try again later.", userReason(ModelError.Server(502, "   ")))
        assertEquals("The model service returned an error (HTTP 502). Try again later.", userReason(ModelError.Server(502, "<html><body>502 Bad Gateway</body></html>")))

        val redacted = userReason(ModelError.Server(400, "Invalid key sk-1234567890abcdef123456 or Bearer secretToken123456"))
        assertFalse(redacted.contains("sk-1234567890abcdef123456"))
        assertFalse(redacted.contains("secretToken123456"))
        assertTrue(redacted.contains("***"))
    }

    @Test fun streamCutIsNotBlamedOnConfiguration() {
        val cut = StopRules.modelFailed(ModelError.StreamCut()).reason
        assertTrue(cut.contains("The connection was closed upstream"))
        assertTrue(cut.contains("even after retrying"))
        assertFalse(cut.contains("Base URL"))
        assertFalse(cut.contains("API type"))
        assertTrue(StopRules.modelFailed(ModelError.BadResponse("The streamed response is not valid JSON")).reason.contains("Check that the Base URL and API type match"))
    }

    
    @Test fun installedTranslationRendersEveryStopRule() {
        try {
            FailureTexts.localized = { "L:$it" }
            assertEquals("L:${FailureCode.StepLimit(5)}", StopRules.stepLimit(5).reason)
            assertEquals(FailureCode.NoAnswer, StopRules.noAnswer().code)
            assertTrue(StopRules.modelFailed(ModelError.Server(502)).reason.startsWith("L:Server"))
            assertTrue(StopRules.modelFailed(IllegalStateException("x")).code is FailureCode.ModelException)
        } finally {
            FailureTexts.localized = null
        }
    }
}

private fun userReason(e: ModelError): String = FailureTexts.text(FailureCode.of(e))
