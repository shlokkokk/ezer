package com.shlok.ezer.core.engine.teach.oldtests

import com.shlok.ezer.core.engine.teach.*

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeachDraftTest {
    private val id = "b".repeat(32)

    private class FixedModel(private val reply: String) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8_000, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
            ModelReply(listOf(Part.Text(reply)), StopReason.EndTurn, null)
    }

    private suspend fun drafted(reply: String) = TeachDraft.draft(
        session(), route(), FixedModel(reply), emptySet(), null, emptySet(), { false }, 1_000L,
    )

    private fun session() = TeachSession(
        id = id,
        goal = "Search renovation on Instagram and save the first post",
        phase = TeachPhase.Reviewing,
        steps = listOf(
            TeachStep(
                id = 1, atMs = 1_000L, packageName = "com.instagram.android", window = "Home",
                kind = TeachKind.Click, nodeName = "Search", viewId = null,
                insufficient = false, sensitiveOmitted = false, needsClarification = false,
            ),
        ),
    )

    private fun route() = TeachRoute(
        steps = listOf(
            RouteStep("com.instagram.android", "Launch com.instagram.android", null),
            RouteStep("com.instagram.android", "[Observed] Tapped \"Search\" (com.instagram.android · Home)", TeachKind.Click),
        ),
        apps = listOf(RouteApp("com.instagram.android", "com.instagram.android", false)),
        folded = listOf("Switched to \"Home screen\"", "Tapped \"Instagram\""),
    )

    @Test fun requestTellsTheModelToUseDirectLaunchesAndLinks() {
        val req = TeachDraft.request(session(), route())
        assertTrue(req.contains("Launch com.instagram.android"))
        assertTrue(req.contains("directly"))
        assertTrue(req.contains("do not write") && req.contains("Home screen"))
    }

    @Test fun requestCarriesTheFoldedHumanSteps() {
        val req = TeachDraft.request(session(), route())
        assertTrue(req.contains("Skipped thanks to Ezer's direct-open abilities"))
        assertTrue(req.contains("Tapped \"Instagram\""))
        assertTrue(req.contains("Typed text was not saved"))
    }

    @Test fun localAssemblyNeverMentionsTheDesktop() {
        val md = TeachDraft.assemble(session(), route(), "insta-search")
        assertFalse(md.contains("Home screen"))
        assertTrue(md.contains("Launch com.instagram.android"))
    }

    @Test fun localAssemblyKeepsTheEvidenceCaveats() {
        val md = TeachDraft.assemble(session(), route(), "insta-search")
        assertTrue(md.contains(TeachSkill.NOT_ABSENT))
        assertTrue(md.contains(TeachSkill.NOT_TRIAL_RUN))
        assertTrue(md.contains(TeachSkill.STOP_IF_UNMATCHED))
    }

    
    @Test fun modelDraftInTheGoalLanguageIsKeptWithoutChineseEvidenceLabels() = runBlocking {
        val reply = """
            ---
            name: insta-search-save
            display: Search Instagram and save the first note
            description: When the user wants to search Instagram and save a note.
            apps: [com.instagram.android]
            aliases: [save an instagram note]
            source: demonstrated
            ---
            ## Entry point
            Open Instagram directly. The search icon is at the top of the home feed.
            ## Steps
            1. Open Instagram.
            2. Search for the requested keyword and open the first note.
            3. Tap the star at the bottom right to save it.
            ## Common pitfalls
            The star is the third icon in the bottom bar, not the heart.
            ## What counts as done (evidence)
            The star turns yellow and a "Saved" toast appears.
            ## When to stop and hand over to the user
            Stop if a login wall appears.
        """.trimIndent()
        val skill = drafted(reply)
        assertNotNull(skill)
        assertTrue(skill!!.skill.markdown.contains("The star is the third icon in the bottom bar"))
        assertFalse(skill.skill.markdown.contains("This was assembled on device from the demonstrated route"))
        assertTrue("A kept model draft must be marked as written by the model", skill.byModel)
    }

    
    @Test fun brokenModelDraftFallsBackToLocalAssembly() = runBlocking {
        val skill = drafted("Just a sentence, no sections at all.")
        assertNotNull(skill)
        assertTrue(skill!!.skill.markdown.contains("This was assembled on device from the demonstrated route"))
        assertFalse("A draft organized on this device must not be marked as written by the model", skill.byModel)
    }

        @Test fun modelClaimingATrialRunFallsBackToTheLocalAssembly() = runBlocking {
        val reply = """
            ---
            name: insta-search-save
            display: Search Pinterest for renovation ideas and save one
            description: Use when I say "find renovation ideas and save the first one"
            apps: [com.instagram.android]
            aliases: []
            source: demonstrated
            ---
            ## Entry point
            Open Pinterest directly.
            ## Steps
            1. Tap Search and type the keywords.
            ## Common pitfalls
            Save is at the bottom right, not the heart.
            ## What counts as done (evidence)
            The trial run succeeded, the bottom shows Saved.
            ## When to stop and hand over to the user
            Stop at a sign-in page.
        """.trimIndent()
        val skill = drafted(reply)
        assertNotNull(skill)
        assertFalse("A model draft claiming a successful trial run must not be accepted", skill!!.skill.markdown.contains("trial run succeeded"))
        assertTrue(skill.skill.markdown.contains("This was assembled on device from the demonstrated route"))
    }

    
    @Test fun aRouteWithoutAnyRealActionProducesNoSkill() = runBlocking {
        val onlyLaunch = TeachRoute(
            steps = listOf(RouteStep("com.instagram.android", "Launch com.instagram.android", null)),
            apps = listOf(RouteApp("com.instagram.android", "com.instagram.android", false)),
            folded = emptyList(),
        )
        assertNull(TeachDraft.draft(session(), onlyLaunch, null, emptySet(), null, emptySet(), { false }, 1_000L))
    }
}
