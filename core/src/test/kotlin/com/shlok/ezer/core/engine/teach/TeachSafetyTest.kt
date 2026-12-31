package com.shlok.ezer.core.engine.teach

import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TeachSafetyTest {
    private val validHexId = "0123456789abcdef0123456789abcdef"

    private class FakePersonalSkills : PersonalSkills {
        val pendingMap = LinkedHashMap<String, PersonalSkill>()
        val activeMap = LinkedHashMap<String, PersonalSkill>()

        override fun list(): List<PersonalSkill> = activeMap.values.toList()
        override fun get(name: String): PersonalSkill? = activeMap[name]
        override fun put(s: PersonalSkill) { activeMap[s.name] = s }
        override fun remove(name: String) { activeMap.remove(name) }
        override fun update(name: String, transform: (PersonalSkill) -> PersonalSkill?): PersonalSkill? {
            val next = activeMap[name]?.let(transform) ?: return null
            activeMap[name] = next
            return next
        }
        override fun pending(): List<PersonalSkill> = pendingMap.values.toList()
        override fun drafts(): Map<String, PersonalSkill> = pendingMap.toMap()
        override fun putPending(id: String, s: PersonalSkill) { pendingMap[id] = s }
        override fun approve(id: String, editedMarkdown: String?): PersonalSkill? = null
        override fun reject(id: String) { pendingMap.remove(id) }
        override fun putImported(s: PersonalSkill, files: Map<String, ByteArray>, pendingId: String?) {}
    }

    @Test
    fun passwordObservationClearsAllFieldsAndNeverEmitsText() {
        val session = TeachSession(validHexId, "Sign in", TeachPhase.Recording)
        val secretObs = TeachObservation(
            atMs = 1_000L,
            kind = TeachEventKind.Text,
            packageName = "com.example.app",
            className = "com.example.SecretInput",
            title = "Password Window",
            text = "SuperSecret99!",
            description = "Password field",
            viewId = "com.example.app:id/pwd_box",
            password = true,
            displayId = TEACH_MAIN_DISPLAY,
        )
        val next = TeachTrace.reduce(session, secretObs, "com.shlok.ezer")
        assertEquals(1, next.steps.size)
        val step = next.steps.single()
        assertNull(step.window)
        assertNull(step.nodeName)
        assertNull(step.viewId)
        assertTrue(step.sensitiveOmitted)
        assertTrue(step.insufficient)
        assertTrue(step.needsClarification)

        val line = teachLine(step)
        assertFalse(line.contains("SuperSecret99!"))
        assertFalse(line.contains("Password field"))
        assertFalse(line.contains("Password Window"))
        assertFalse(line.contains("pwd_box"))
    }

    @Test
    fun nonPasswordTypedTextIsNeverStored() {
        val session = TeachSession(validHexId, "Search notes", TeachPhase.Recording)
        val obs = TeachObservation(
            atMs = 1_000L,
            kind = TeachEventKind.Text,
            packageName = "com.example.notes",
            className = "android.widget.EditText",
            title = "Notes",
            text = "private draft body",
            description = "Search box",
            viewId = "com.example.notes:id/search",
            password = false,
            displayId = TEACH_MAIN_DISPLAY,
        )
        val next = TeachTrace.reduce(session, obs, "com.shlok.ezer")
        val step = next.steps.single()
        assertEquals("Search box", step.nodeName)
        assertFalse(teachLine(step).contains("private draft body"))
    }

    @Test
    fun reduceIgnoresNonCollectingNonMainDisplayBlankAndOwnPackage() {
        val obs = TeachObservation(
            atMs = 1_000L,
            kind = TeachEventKind.Click,
            packageName = "com.example.app",
            className = "android.widget.Button",
            title = "Main",
            text = "Save",
            description = null,
            viewId = "id/save",
            password = false,
            displayId = TEACH_MAIN_DISPLAY,
        )
        val paused = TeachSession(validHexId, "Goal", TeachPhase.Paused)
        assertTrue(TeachTrace.reduce(paused, obs, "com.shlok.ezer").steps.isEmpty())

        val recording = paused.copy(phase = TeachPhase.Recording)
        assertTrue(TeachTrace.reduce(recording, obs.copy(displayId = 2), "com.shlok.ezer").steps.isEmpty())
        assertTrue(TeachTrace.reduce(recording, obs.copy(packageName = "   "), "com.shlok.ezer").steps.isEmpty())
        assertTrue(TeachTrace.reduce(recording, obs.copy(packageName = "com.shlok.ezer"), "com.shlok.ezer").steps.isEmpty())
    }

    @Test
    fun redactStoredClearsSensitiveOmittedStepFields() {
        val dirty = TeachStep(
            id = 1,
            atMs = 100L,
            packageName = "com.example.app",
            window = "Secret Screen",
            kind = TeachKind.Click,
            nodeName = "PIN digit",
            viewId = "id/pin",
            insufficient = false,
            sensitiveOmitted = true,
            needsClarification = false,
        )
        val scroll = dirty.copy(id = 2, kind = TeachKind.Scroll)
        val cleaned = TeachTrace.redactStored(TeachSession(validHexId, "Pay", TeachPhase.Reviewing, listOf(dirty, scroll)))
        assertNull(cleaned.steps[0].window)
        assertNull(cleaned.steps[0].nodeName)
        assertNull(cleaned.steps[0].viewId)
        assertTrue(cleaned.steps[0].insufficient)
        assertTrue(cleaned.steps[0].needsClarification)
        assertFalse(cleaned.steps[1].insufficient)
        assertFalse(cleaned.steps[1].needsClarification)
    }

    @Test
    fun annotateRejectsSecretsInCorrectionAndExplanation() {
        val step = TeachStep(1, 100L, "com.example.app", "Home", TeachKind.Click, "Next", null, false, false, false)
        val session = TeachSession(validHexId, "Goal", TeachPhase.Reviewing, listOf(step))
        assertEquals(TeachEdit.Missing, TeachTrace.annotate(session, 99, "ok", null))
        assertEquals(TeachEdit.Secret, TeachTrace.annotate(session, 1, "my password is Abc1234", null))
        assertEquals(TeachEdit.Secret, TeachTrace.annotate(session, 1, null, "pin 4829"))
        val ok = TeachTrace.annotate(session, 1, "Tap Continue", "Needed to open settings")
        assertTrue(ok is TeachEdit.Ok)
    }

    @Test
    fun publishRejectsActiveNonDemonstratedAndBadSessionId() {
        val store = FakePersonalSkills()
        val good = PersonalSkill(
            name = "demo-01234567",
            markdown = "# ok",
            status = SkillStatus.pending,
            learnedFrom = "teach:$validHexId",
            replacesDraftOf = null,
            createdAt = 10L,
            outcomes = emptyList(),
            source = TeachSkill.SOURCE,
        )
        TeachPublish.toPending(store, "d1", good)
        assertEquals(1, store.pendingMap.size)

        listOf(
            good.copy(status = SkillStatus.active),
            good.copy(status = SkillStatus.trial),
            good.copy(source = null),
            good.copy(source = "user"),
            good.copy(source = "user", learnedFrom = null),
            good.copy(learnedFrom = "teach:not-hex"),
            good.copy(learnedFrom = "teach:0123456789abcdef"),
            good.copy(learnedFrom = "run:$validHexId"),
        ).forEach { bad ->
            try {
                TeachPublish.toPending(store, "bad", bad)
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
    }

    @Test
    fun routeFoldReturnsToSameAppViaLauncher() {
        val steps = listOf(
            TeachStep(1, 100L, "com.example.a", "Main", TeachKind.Click, "Open", null, false, false, false),
            TeachStep(2, 200L, "com.android.launcher", "Home", TeachKind.Window, null, null, false, false, false),
            TeachStep(3, 300L, "com.example.a", "Main", TeachKind.Click, "Save", null, false, false, false),
        )
        val route = TeachRoute.fold(
            steps = steps,
            launcherPackages = setOf("com.android.launcher"),
            browserPackages = emptySet(),
            label = { pkg -> pkg.substringAfterLast('.').uppercase() },
        )
        assertEquals(listOf("Switched to \"Home\""), route.folded)
        assertTrue(route.steps.any { it.text == "Return to A" })
        // Second click in A after returning must not repeat "Return to A".
        assertEquals(1, route.steps.count { it.text == "Return to A" })
    }

    @Test
    fun draftRejectsFalseTrialClaimsAndSecretsAndAlwaysSetsPending() = runBlocking {
        assertFalse(TeachDraft.acceptsModel("The trial run succeeded on device."))
        assertFalse(TeachDraft.acceptsModel("The trial run passed."))
        assertFalse(TeachDraft.acceptsModel("password is Abc1234"))
        assertTrue(TeachDraft.acceptsModel("## Entry point\nObserved: start in App."))

        val session = TeachSession(validHexId, "Check orders", TeachPhase.Drafting)
        val route = TeachRoute(listOf(RouteStep("com.example.app", "Tapped \"Orders\"", TeachKind.Click)), emptyList(), emptyList())
        val result = TeachDraft.draft(
            session = session,
            route = route,
            model = null,
            toolNames = emptySet(),
            scriptTool = null,
            runnableScripts = emptySet(),
            taken = { false },
            now = 500L,
        )!!
        assertEquals(SkillStatus.pending, result.skill.status)
        assertEquals(TeachSkill.SOURCE, result.skill.source)
        assertEquals("teach:$validHexId", result.skill.learnedFrom)
        assertFalse(result.byModel)
        assertNotNull(TeachSkill.sessionId(result.skill.learnedFrom))
        assertTrue(result.skill.markdown.contains(TeachSkill.NOT_TRIAL_RUN))
        assertTrue(result.skill.markdown.contains(TeachSkill.NOT_ABSENT))
        assertTrue(result.skill.markdown.contains(TeachSkill.STOP_IF_UNMATCHED))
    }

    @Test
    fun recoveryAndWatchHandleLostControlsAndRestart() {
        assertEquals(TeachPhase.Interrupted, TeachWatch.afterControlLost(TeachPhase.Recording))
        assertEquals(TeachPhase.Interrupted, TeachWatch.afterControlLost(TeachPhase.Paused))
        assertEquals(TeachPhase.Reviewing, TeachWatch.afterControlLost(TeachPhase.Reviewing))
        assertFalse(TeachWatch.allowsCollecting(false))
        assertTrue(TeachWatch.allowsCollecting(true))

        val rec = TeachSession(validHexId, "Goal", TeachPhase.Recording, updatedAt = 42L)
        assertEquals(TeachPhase.Interrupted, TeachRecovery.afterLoad(rec).phase)
        assertEquals(42L, TeachRecovery.afterLoad(rec).updatedAt)

        val revNoDraft = TeachSession(validHexId, "Goal", TeachPhase.Reviewing, draftId = null)
        assertEquals(TeachPhase.Drafting, TeachRecovery.afterLoad(revNoDraft).phase)
        val revWithDraft = revNoDraft.copy(draftId = "draft-1")
        assertEquals(TeachPhase.Reviewing, TeachRecovery.afterLoad(revWithDraft).phase)
    }

    @Test
    fun teachGoalAcceptedRejectsSecretsBlankAndOversized() {
        assertTrue(teachGoalAccepted("Check order status"))
        assertFalse(teachGoalAccepted(""))
        assertFalse(teachGoalAccepted("   "))
        assertFalse(teachGoalAccepted("a".repeat(201)))
        assertFalse(teachGoalAccepted("my password is Abc1234"))
        assertFalse(teachGoalAccepted("pin 4829"))
        assertFalse(teachGoalAccepted("sk-1234567890abcdefghijklmnop"))
    }

    @Test
    fun reduceRedactsSecretsInNonPasswordFields() {
        val base = TeachSession(validHexId, "Check account", TeachPhase.Recording)
        val baseObs = TeachObservation(
            atMs = 1_000L,
            kind = TeachEventKind.Click,
            packageName = "com.example.app",
            className = "android.widget.Button",
            title = "Home",
            text = "Continue",
            description = null,
            viewId = "id/continue",
            password = false,
            displayId = TEACH_MAIN_DISPLAY,
        )

        val secretText = TeachTrace.reduce(base, baseObs.copy(text = "password is Abc1234"), "com.shlok.ezer").steps.single()
        assertTrue(secretText.sensitiveOmitted)
        assertNull(secretText.nodeName)
        assertFalse(teachLine(secretText).contains("Abc1234"))

        val secretDesc = TeachTrace.reduce(
            base,
            baseObs.copy(kind = TeachEventKind.Text, text = "typed", description = "pin 4829"),
            "com.shlok.ezer",
        ).steps.single()
        assertNull(secretDesc.nodeName)
        assertFalse(teachLine(secretDesc).contains("4829"))

        val secretViewId = TeachTrace.reduce(base, baseObs.copy(viewId = "password is Abc1234"), "com.shlok.ezer").steps.single()
        assertNull(secretViewId.viewId)
        assertFalse(teachLine(secretViewId).contains("1234"))

        val secretTitle = TeachTrace.reduce(base, baseObs.copy(title = "pin 4829"), "com.shlok.ezer").steps.single()
        assertEquals("Button", secretTitle.window)
        assertFalse(teachLine(secretTitle).contains("4829"))
    }

    @Test
    fun draftWithMockedChatModelRejectsSecretFalseTrialInvalidToolAndPropagatesCancel() = runBlocking {
        val caps = Capabilities(toolCalls = false, vision = false, contextTokens = 4096, reasoning = false)
        fun fakeModel(action: () -> String): ChatModel = object : ChatModel {
            override val capabilities: Capabilities = caps
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                return ModelReply(listOf(Part.Text(action())), StopReason.EndTurn, null)
            }
        }

        val session = TeachSession(validHexId, "Check: balance", TeachPhase.Drafting)
        val route = TeachRoute(listOf(RouteStep("com.example.app", "Tapped \"Orders\"", TeachKind.Click)), emptyList(), emptyList())

        val validFront = """
            ---
            name: demo-x
            display: Demo
            description: Demo desc
            ---
            ## Entry point
            Start here.
            ## Steps
            1. Open app.
            ## Common pitfalls
            None.
            ## What counts as done (evidence)
            Done.
            ## When to stop and hand over to the user
            Stop if unsure.
        """.trimIndent()

        // 1. Secret in model reply -> fallback
        val secretRes = TeachDraft.draft(
            session, route, fakeModel { "$validFront\npassword is Abc1234" },
            toolNames = emptySet(), scriptTool = null, runnableScripts = emptySet(), taken = { false }, now = 1L,
        )!!
        assertFalse(secretRes.byModel)
        assertFalse(secretRes.skill.markdown.contains("Abc1234"))
        assertTrue(secretRes.skill.markdown.contains("display: \"Check: balance\""))

        // 2. False trial claim in model reply -> fallback
        val trialRes = TeachDraft.draft(
            session, route, fakeModel { "$validFront\nThe trial run succeeded." },
            toolNames = emptySet(), scriptTool = null, runnableScripts = emptySet(), taken = { false }, now = 1L,
        )!!
        assertFalse(trialRes.byModel)
        assertTrue(trialRes.skill.markdown.contains(TeachSkill.NOT_TRIAL_RUN))

        // 3. Invalid tool mention in model reply -> fallback
        val toolRes = TeachDraft.draft(
            session, route, fakeModel { "$validFront\nUse `unknown_tool` to finish." },
            toolNames = setOf("phone_tap"), scriptTool = null, runnableScripts = emptySet(), taken = { false }, now = 1L,
        )!!
        assertFalse(toolRes.byModel)

        // 4. CancellationException -> propagated
        var cancelled = false
        try {
            TeachDraft.draft(
                session, route, fakeModel { throw CancellationException("cancelled") },
                toolNames = emptySet(), scriptTool = null, runnableScripts = emptySet(), taken = { false }, now = 1L,
            )
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun assembleQuotesYamlScalarsAndPreservesSurrogatePairs() {
        val emojiGoal = "A".repeat(23) + "\uD83D\uDE00" + " tail"
        val session = TeachSession(validHexId, emojiGoal, TeachPhase.Drafting)
        val md = TeachDraft.assemble(session, TeachRoute(emptyList(), emptyList(), emptyList()), "demo-01234567")
        val displayLine = md.lines().first { it.startsWith("display:") }
        // Must not end with an unpaired high surrogate.
        val lastChar = displayLine.last()
        assertFalse(Character.isHighSurrogate(lastChar))
    }
}
