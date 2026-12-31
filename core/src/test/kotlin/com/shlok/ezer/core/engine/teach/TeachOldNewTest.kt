package com.shlok.ezer.core.engine.teach

import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.learn.teach.TeachCodec as OldTeachCodec
import com.shlok.ezer.core.learn.teach.TeachEdit as OldTeachEdit
import com.shlok.ezer.core.learn.teach.TeachEventKind as OldTeachEventKind
import com.shlok.ezer.core.learn.teach.TeachKind as OldTeachKind
import com.shlok.ezer.core.learn.teach.TeachObservation as OldTeachObservation
import com.shlok.ezer.core.learn.teach.TeachPending as OldTeachPending
import com.shlok.ezer.core.learn.teach.TeachPhase as OldTeachPhase
import com.shlok.ezer.core.learn.teach.TeachRecovery as OldTeachRecovery
import com.shlok.ezer.core.learn.teach.TeachRoute as OldTeachRoute
import com.shlok.ezer.core.learn.teach.TeachSession as OldTeachSession
import com.shlok.ezer.core.learn.teach.TeachSkill as OldTeachSkill
import com.shlok.ezer.core.learn.teach.TeachStep as OldTeachStep
import com.shlok.ezer.core.learn.teach.TeachTrace as OldTeachTrace
import com.shlok.ezer.core.learn.teach.TeachWatch as OldTeachWatch
import com.shlok.ezer.core.learn.teach.teachGoalAccepted as oldTeachGoalAccepted
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class TeachOldNewTest {
    private val pkgs = listOf("com.example.a", "com.example.b", "com.android.launcher", "com.example.browser", "com.shlok.ezer", "   ")
    private val classes = listOf("android.widget.Button", "android.widget.FrameLayout", "com.example.CustomActivity", null)
    private val titles = listOf("Home", "Settings", "Checkout", null, "")
    private val texts = listOf("Save", "Next", "Submit", "password is Abc1234", null, "")
    private val viewIds = listOf("id/save", "id/next", "id/input", null)
    private val goals = listOf("Open settings", "   ", "my password is Abc1234", "a".repeat(201), "Check calendar")

    @Test
    fun randomizedOldNewParity() {
        val rng = Random(42L)
        val hexChars = "0123456789abcdef"

        repeat(2_200) { iter ->
            // 1. teachGoalAccepted
            val goal = if (iter % 5 == 0) goals[rng.nextInt(goals.size)] else "Task ${rng.nextInt(10_000)}"
            assertEquals("goalAccepted@$iter", oldTeachGoalAccepted(goal), teachGoalAccepted(goal))

            // 2. TeachWatch
            val visible = rng.nextBoolean()
            assertEquals("watch.allows@$iter", OldTeachWatch.allowsCollecting(visible), TeachWatch.allowsCollecting(visible))
            val phaseIdx = rng.nextInt(TeachPhase.entries.size)
            val oldPhase = OldTeachPhase.entries[phaseIdx]
            val newPhase = TeachPhase.entries[phaseIdx]
            assertEquals("watch.blocks@$iter", oldPhase.blocksTasks(), newPhase.blocksTasks())
            assertEquals("watch.collects@$iter", oldPhase.collects(), newPhase.collects())
            assertEquals("watch.lost@$iter", OldTeachWatch.afterControlLost(oldPhase).name, TeachWatch.afterControlLost(newPhase).name)

            // 3. TeachSkill
            val id = buildString { repeat(32) { append(hexChars[rng.nextInt(hexChars.length)]) } }
            val learnedFrom = when (rng.nextInt(4)) {
                0 -> "teach:$id"
                1 -> "teach:${id.take(12)}"
                2 -> "run:$id"
                else -> null
            }
            assertEquals("sessionId@$iter", OldTeachSkill.sessionId(learnedFrom), TeachSkill.sessionId(learnedFrom))
            val skill = PersonalSkill(
                name = "demo-${id.take(8)}",
                markdown = "# test",
                status = SkillStatus.pending,
                learnedFrom = learnedFrom,
                replacesDraftOf = null,
                createdAt = iter.toLong(),
                outcomes = emptyList(),
                source = if (rng.nextBoolean()) "demonstrated" else "user",
            )
            val oldSkill = com.shlok.ezer.core.learn.skills.PersonalSkill(
                name = skill.name,
                markdown = skill.markdown,
                status = com.shlok.ezer.core.learn.skills.SkillStatus.valueOf(skill.status.name),
                learnedFrom = skill.learnedFrom,
                replacesDraftOf = skill.replacesDraftOf,
                createdAt = skill.createdAt,
                outcomes = emptyList(),
                source = skill.source,
            )
            assertEquals("isDemo@$iter", OldTeachSkill.isDemonstrated(oldSkill), TeachSkill.isDemonstrated(skill))
            assertEquals("retires@$iter", OldTeachSkill.retiresTrace(oldSkill, id), TeachSkill.retiresTrace(skill, id))

            // 4. TeachPending
            val drafts = mapOf("d$iter" to skill)
            val oldDrafts = mapOf("d$iter" to oldSkill)
            val oldFound = OldTeachPending.find(oldDrafts, id)
            val newFound = TeachPending.find(drafts, id)
            assertEquals("pending.key@$iter", oldFound?.first, newFound?.first)
            assertEquals("pending.name@$iter", oldFound?.second?.name, newFound?.second?.name)

            // 5. TeachRecovery
            val draftId = if (rng.nextBoolean()) "draft-$iter" else null
            val oldRec = OldTeachRecovery.afterLoad(OldTeachSession(id, "Goal", oldPhase, emptyList(), false, draftId, iter.toLong()))
            val newRec = TeachRecovery.afterLoad(TeachSession(id, "Goal", newPhase, emptyList(), false, draftId, iter.toLong()))
            assertEquals("recovery.phase@$iter", oldRec.phase.name, newRec.phase.name)
            assertEquals("recovery.updatedAt@$iter", oldRec.updatedAt, newRec.updatedAt)

            // 6. TeachTrace.reduce + redactStored + annotate + TeachCodec
            var oldS = OldTeachSession(id, "Goal", oldPhase)
            var newS = TeachSession(id, "Goal", newPhase)
            val eventCount = rng.nextInt(1, 5)
            var t = 1_000L
            repeat(eventCount) {
                t += rng.nextLong(0L, 1_500L)
                val kindIdx = rng.nextInt(TeachEventKind.entries.size)
                val pkg = pkgs[rng.nextInt(pkgs.size)]
                val cls = classes[rng.nextInt(classes.size)]
                val title = titles[rng.nextInt(titles.size)]
                val text = texts[rng.nextInt(texts.size)]
                val desc = titles[rng.nextInt(titles.size)]
                val viewId = viewIds[rng.nextInt(viewIds.size)]
                val pwd = rng.nextInt(5) == 0
                val display = if (rng.nextInt(8) == 0) 1 else 0
                oldS = OldTeachTrace.reduce(
                    oldS,
                    OldTeachObservation(t, OldTeachEventKind.entries[kindIdx], pkg, cls, title, text, desc, viewId, pwd, display),
                    "com.shlok.ezer",
                )
                newS = TeachTrace.reduce(
                    newS,
                    TeachObservation(t, TeachEventKind.entries[kindIdx], pkg, cls, title, text, desc, viewId, pwd, display),
                    "com.shlok.ezer",
                )
            }
            assertEquals("steps.size@$iter", oldS.steps.size, newS.steps.size)
            assertEquals("truncated@$iter", oldS.truncated, newS.truncated)

            // Redact + annotate consistency for missing/secret/ok class
            val oldRed = OldTeachTrace.redactStored(oldS)
            val newRed = TeachTrace.redactStored(newS)
            assertEquals("redact.size@$iter", oldRed.steps.size, newRed.steps.size)
            val targetId = newRed.steps.firstOrNull()?.id ?: 999
            val corr = if (rng.nextInt(4) == 0) "my password is Abc1234" else "Tap Next"
            val oldEdit = OldTeachTrace.annotate(oldRed, targetId, corr, null)
            val newEdit = TeachTrace.annotate(newRed, targetId, corr, null)
            assertEquals(
                "annotate.kind@$iter",
                editTag(oldEdit),
                editTag(newEdit),
            )

            // Route fold parity on counts
            val oldRoute = OldTeachRoute.fold(
                oldS.steps.map { toOldStep(it) },
                setOf("com.android.launcher"),
                setOf("com.example.browser"),
                { p -> p.substringAfterLast('.') },
            )
            val newRoute = TeachRoute.fold(
                newS.steps,
                setOf("com.android.launcher"),
                setOf("com.example.browser"),
                { p -> p.substringAfterLast('.') },
            )
            assertEquals("route.apps@$iter old=${oldRoute.apps.map { it.packageName }} new=${newRoute.apps.map { it.packageName }}", oldRoute.apps.size, newRoute.apps.size)
            assertEquals("route.folded@$iter", oldRoute.folded.size, newRoute.folded.size)

            // Codec round-trip
            assertEquals("codec.old@$iter", oldS.id, OldTeachCodec.decode(OldTeachCodec.encode(oldS)).id)
            assertEquals("codec.new@$iter", newS.id, TeachCodec.decode(TeachCodec.encode(newS)).id)
        }
    }

    private fun editTag(e: Any): String = when (e) {
        is OldTeachEdit.Ok, is TeachEdit.Ok -> "Ok"
        is OldTeachEdit.Secret, is TeachEdit.Secret -> "Secret"
        is OldTeachEdit.Missing, is TeachEdit.Missing -> "Missing"
        else -> e::class.simpleName.orEmpty()
    }

    private fun toOldStep(s: OldTeachStep): OldTeachStep = s
}
