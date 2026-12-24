package com.shlok.ezer.mcp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.mcp

class McpReplaceCredentialTest {
    @Test
    fun singleFieldDialogsUseReplaceHintInsteadOfLeaveBlankHint() {
        assertEquals(S.mcp.manageReplaceSingleHint, mcpReplaceCredentialHint(0))
        assertEquals(S.mcp.manageReplaceSingleHint, mcpReplaceCredentialHint(1))
    }

    @Test
    fun multiFieldPresetDialogKeepsLeaveBlankHint() {
        assertEquals(S.mcp.manageReplaceHint, mcpReplaceCredentialHint(2))
        assertEquals(S.mcp.manageReplaceHint, mcpReplaceCredentialHint(3))
    }

    @Test
    fun customTokenRequiresNonBlankInputToSave() {
        assertFalse(mcpReplaceCredentialCanSave(0, emptyMap(), ""))
        assertFalse(mcpReplaceCredentialCanSave(0, emptyMap(), "   "))
        assertTrue(mcpReplaceCredentialCanSave(0, emptyMap(), "new-tok"))
    }

    @Test
    fun presetSecretsAllowPartialUpdateWhenAnyFieldIsNonBlank() {
        assertFalse(mcpReplaceCredentialCanSave(1, mapOf("api_key" to ""), ""))
        assertTrue(mcpReplaceCredentialCanSave(1, mapOf("api_key" to "new-key"), ""))
        assertFalse(mcpReplaceCredentialCanSave(2, mapOf("api_key" to "", "api_secret" to "  "), ""))
        assertTrue(mcpReplaceCredentialCanSave(2, mapOf("api_key" to "new-key", "api_secret" to ""), ""))
        assertTrue(mcpReplaceCredentialCanSave(2, mapOf("api_key" to "new-key", "api_secret" to "new-sec"), ""))
    }
}
