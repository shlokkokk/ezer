package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.cap.mcp.McpAnnotations as OldAnnotations
import com.shlok.ezer.core.cap.mcp.McpTrust as OldTrust
import com.shlok.ezer.core.cap.mcp.mcpApprovalRisk as oldApprovalRisk
import com.shlok.ezer.core.cap.mcp.parseStdioCommand as oldParseStdioCommand
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

/** Fixed-seed side-by-side comparison between old (core.cap.mcp) and new (core.engine.mcpclient). */
class McpClientOldNewTest {

    @Test
    fun fixedSeedPureHelpersMatchOldAndNew() {
        val rng = Random(70709)
        val bools = listOf(null, true, false)
        repeat(100) {
            val ro = bools[rng.nextInt(3)]
            val dest = bools[rng.nextInt(3)]
            val open = bools[rng.nextInt(3)]
            val trustNew = if (rng.nextBoolean()) McpTrust.Restricted else McpTrust.TrustAnnotations
            val trustOld = if (trustNew == McpTrust.Restricted) OldTrust.Restricted else OldTrust.TrustAnnotations
            assertEquals(
                oldApprovalRisk(OldAnnotations(ro, dest, open), trustOld),
                mcpApprovalRisk(McpAnnotations(ro, dest, open), trustNew),
            )
        }
        val commands = listOf(
            "npx -y server",
            "python -c \"print('hi')\"",
            "cmd \"a b\" 'c d' \"\" e",
            "echo foo\\ bar",
        )
        for (c in commands) {
            assertEquals(oldParseStdioCommand(c), parseStdioCommand(c))
        }
    }
}
