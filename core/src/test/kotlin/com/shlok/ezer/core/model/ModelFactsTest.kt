package com.shlok.ezer.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ModelFactsTest {
    @Test fun fillsOnlyWhatTheListLeftOut() {
        val filled = ModelFacts.fill("https://api.deepseek.com/", ListedModel("deepseek-flash", vision = false))
        assertEquals(1_048_576, filled.contextTokens)
        assertEquals(true, filled.toolCalls)
        assertEquals(false, filled.vision)
    }

    @Test fun vendorPrefixAndUnknownModels() {
        assertEquals(1_000_000, ModelFacts.fill("https://api.anthropic.com", ListedModel("anthropic/claude-fable-5")).contextTokens)
        val unknown = ListedModel("not-a-real-model")
        assertSame(unknown, ModelFacts.fill("https://api.deepseek.com", unknown))
        val elsewhere = ListedModel("deepseek-flash")
        assertSame(elsewhere, ModelFacts.fill("https://example.com/v1", elsewhere))
    }

    
    @Test fun listedGivesTheBuiltInModelsOfAnAddress() {
        val openAi = ModelFacts.listed("https://api.openai.com/v1/")
        org.junit.Assert.assertTrue(!openAi.isNullOrEmpty())
        org.junit.Assert.assertNull(ModelFacts.listed("https://relay.example.com/v1"))
    }
}
