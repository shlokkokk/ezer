package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.proactive.CatchUp as OldCatchUp
import com.shlok.ezer.core.proactive.ContactIdStrategy as OldStrategy
import com.shlok.ezer.core.proactive.ContactIdentity as OldContactIdentity
import com.shlok.ezer.core.proactive.DigestPool as OldDigestPool
import com.shlok.ezer.core.proactive.ListenerGrant as OldListenerGrant
import com.shlok.ezer.core.proactive.LiveUpdates as OldLiveUpdates
import com.shlok.ezer.core.proactive.NoticeDecision as OldDecision
import com.shlok.ezer.core.proactive.NoticeDedup as OldDedup
import com.shlok.ezer.core.proactive.NoticeFilter as OldFilter
import com.shlok.ezer.core.proactive.NoticeMessage as OldMessage
import com.shlok.ezer.core.proactive.NoticeRecord as OldRecord
import com.shlok.ezer.core.proactive.NoticeShapes as OldShapes
import com.shlok.ezer.core.proactive.PendingApp as OldPendingApp
import com.shlok.ezer.core.proactive.TriageConsent as OldConsent
import com.shlok.ezer.core.proactive.TriageDecision as OldTriageDecision
import com.shlok.ezer.core.proactive.TriageGate as OldGate
import com.shlok.ezer.core.proactive.TriagePlan as OldPlan
import com.shlok.ezer.core.proactive.TriagePlanner as OldPlanner
import com.shlok.ezer.core.proactive.TriageTarget as OldTarget
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveOldNewTest {
    private val rng = Random(0xE2E2_0007L)

    private val pkgs = listOf(
        "com.example.chat",
        "com.example.mail",
        "com.shlok.ezer",
        "com.shlok.ezer.debug",
        "com.other.app",
        "org.demo.news",
    )
    private val categories = listOf(null, "msg", "email", "social", "progress", "transport", "call", "alarm", "promo")
    private val texts = listOf(
        "",
        "Hello world",
        "Meeting at 14:30",
        "Order #12345 shipped",
        "Your OTP is 482910",
        "Verification code 918273",
        "password: Secret99",
        "Zip code 94107",
        "Error code 4040",
        "Hi\u200Bthere\u202E!",
    )
    private val titles = listOf("", "Alex", "Group (3)", "Team (5 new messages)", "Bank: Alert", "Work\uFF1A Bob")

    private fun randomRecord(i: Int): Pair<NoticeRecord, OldRecord> {
        val pkg = pkgs[rng.nextInt(pkgs.size)]
        val at = 1_000_000L + rng.nextInt(100_000)
        val title = titles[rng.nextInt(titles.size)]
        val text = texts[rng.nextInt(texts.size)]
        val conv = rng.nextBoolean()
        val ongoing = rng.nextInt(10) == 0
        val groupSummary = rng.nextInt(10) == 0
        val fg = rng.nextInt(10) == 0
        val clearable = rng.nextInt(10) != 0
        val cat = categories[rng.nextInt(categories.size)]
        val group = when (rng.nextInt(3)) {
            0 -> null
            1 -> false
            else -> true
        }
        val convTitle = if (rng.nextInt(3) == 0) titles[rng.nextInt(titles.size)] else null
        val silent = rng.nextBoolean()
        val msgCount = rng.nextInt(3)
        val msgs = (0 until msgCount).map { NoticeMessage("User$it", texts[rng.nextInt(texts.size)], at - (msgCount - it) * 100L) }
        val newRec = NoticeRecord(
            key = "k${i % 25}",
            packageName = pkg,
            postedAtMs = at,
            title = title,
            text = text,
            messages = msgs,
            conversation = conv,
            ongoing = ongoing,
            groupSummary = groupSummary,
            foregroundService = fg,
            clearable = clearable,
            category = cat,
            group = group,
            conversationTitle = convTitle,
            silent = silent,
        )
        val oldRec = OldRecord(
            key = newRec.key,
            packageName = newRec.packageName,
            postedAtMs = newRec.postedAtMs,
            title = newRec.title,
            text = newRec.text,
            messages = msgs.map { OldMessage(it.sender, it.text, it.atMs) },
            conversation = newRec.conversation,
            ongoing = newRec.ongoing,
            groupSummary = newRec.groupSummary,
            foregroundService = newRec.foregroundService,
            clearable = newRec.clearable,
            category = newRec.category,
            group = newRec.group,
            conversationTitle = newRec.conversationTitle,
            silent = newRec.silent,
        )
        return newRec to oldRec
    }

    @Test
    fun differential2400RandomCallsAcrossOldAndNew() {
        var calls = 0
        val wl = setOf("com.example.chat", "com.example.mail", "com.shlok.ezer", "org.demo.news")
        val blocked = setOf("org.demo.news")

        val newDedup = NoticeDedup(capacity = 50)
        val oldDedup = OldDedup(capacity = 50)
        val newLive = LiveUpdates(capacity = 50)
        val oldLive = OldLiveUpdates(capacity = 50)
        var monoAt = 1_000_000L

        for (i in 0 until 400) {
            val (nr, or) = randomRecord(i)

            // 1. NoticeFilter.decidePackage (400 calls)
            assertEquals(OldFilter.decidePackage(or.packageName, wl, blocked).name, NoticeFilter.decidePackage(nr.packageName, wl, blocked).name)
            calls++

            // 2. NoticeFilter.sanitize + decide (400 calls)
            val ns = NoticeFilter.sanitize(nr)
            val os = OldFilter.sanitize(or)
            assertEquals(os.title, ns.title)
            assertEquals(os.text, ns.text)
            val od = OldFilter.decide(os, wl, blocked)
            val nd = NoticeFilter.decide(ns, wl, blocked)
            if (od == OldDecision.AuthenticationSecret) {
                assertEquals("New filter must stop every secret old stopped", NoticeDecision.AuthenticationSecret, nd)
            } else if (nd != NoticeDecision.AuthenticationSecret) {
                assertEquals(od.name, nd.name)
            }
            calls++

            // 3. NoticeShapes.apply (400 calls)
            val nsh = NoticeShapes.apply(ns)
            val osh = OldShapes.apply(os)
            assertEquals(osh.title, nsh.title)
            assertEquals(osh.sender, nsh.sender)
            assertEquals(osh.group, nsh.group)
            assertEquals(osh.titleIsSpeaker, nsh.titleIsSpeaker)
            calls++

            // 4. NoticeDedup.admit (400 calls)
            val na = newDedup.admit(ns)
            val oa = oldDedup.admit(os)
            assertEquals(oa != null, na != null)
            calls++

            // 5. LiveUpdates.observe with monotonic timestamps (400 calls)
            monoAt += rng.nextInt(5_000)
            val nLiveRec = ns.copy(postedAtMs = monoAt)
            val oLiveRec = os.copy(postedAtMs = monoAt)
            assertEquals(oldLive.observe(oLiveRec).name, newLive.observe(nLiveRec).name)
            calls++

            // 6. ContactIdentity, TriageGate, DigestPool calendar math, ListenerGrant (400 calls)
            val stratNew = if (i % 2 == 0) ContactIdStrategy.Title else ContactIdStrategy.KeyAndTitle
            val stratOld = if (i % 2 == 0) OldStrategy.Title else OldStrategy.KeyAndTitle
            val oldId = OldContactIdentity.of(or.packageName, or.key, or.title, stratOld)
            val newId = ContactIdentity.of(nr.packageName, nr.key, nr.title, stratNew)
            assertEquals(oldId == null, newId == null)
            if (oldId != null && newId != null) {
                assertEquals(oldId.id.first(), newId.id.first())
                assertEquals(oldId.id.length, newId.id.length)
                assertTrue(newId.id.matches(Regex("^[tb][0-9a-f]{16}$")))
                assertEquals(oldId.name, newId.name)
            }
            val day = 18_000L + rng.nextInt(2_000)
            val wNew = DigestPool.weekOf(day)
            val wOld = OldDigestPool.weekOf(day)
            assertEquals(wOld, wNew)
            assertEquals(OldDigestPool.monthOf(day), DigestPool.monthOf(day))
            assertEquals(OldDigestPool.monthOfWeek(wOld), DigestPool.monthOfWeek(wNew))
            assertEquals(OldDigestPool.monthCover(DigestPool.monthOf(day)), DigestPool.monthCover(DigestPool.monthOf(day)))

            val nt = if (i % 3 == 0) null else TriageTarget("p${i % 2}", "P", "m${i % 3}")
            val ot = nt?.let { OldTarget(it.providerId, it.providerName, it.model) }
            val nc = if (i % 4 == 0) null else TriageConsent("p0", "m0")
            val oc = nc?.let { OldConsent(it.providerId, it.model) }
            val oldGate = OldGate.of(i % 2 == 0, oc, ot).name
            val newGate = TriageGate.of(i % 2 == 0, nc, nt).name
            if (i % 2 == 0 && nt != null && nc != null && !nc.isFor(nt)) {
                // Intentional security fix: new TriageConsent.covers requires matching providerId and model.
                assertEquals(TriageGate.NeedsConsent.name, newGate)
            } else {
                assertEquals(oldGate, newGate)
            }

            val locked = rng.nextBoolean()
            val busy = rng.nextBoolean()
            val budget = rng.nextBoolean()
            val now = 100_000L + rng.nextInt(50_000)
            val appsNew = if (rng.nextBoolean()) mapOf("com.example.chat" to PendingApp(now - rng.nextInt(30_000), rng.nextInt(1, 10))) else emptyMap()
            val appsOld = appsNew.mapValues { OldPendingApp(it.value.firstAtMs, it.value.count) }
            val cool = if (rng.nextBoolean()) now + rng.nextInt(10_000) else null
            val pNew = TriagePlanner.decide(locked, busy, budget, appsNew, now, TriagePlanner.WINDOW_MS, NoticeTriage.MAX_BATCH, cool)
            val pOld = OldPlanner.decide(locked, busy, budget, appsOld, now, OldPlanner.WINDOW_MS, NoticeTriage.MAX_BATCH, cool)
            assertEquals(planSignature(pOld), planSignature(pNew))

            val decIdx = rng.nextInt(3)
            val decNew = TriageDecision.entries[decIdx]
            val decOld = OldTriageDecision.entries[decIdx]
            assertEquals(OldPlanner.cooldownMs(decOld, i % 6), TriagePlanner.cooldownMs(decNew, i % 6))
            assertEquals(OldPlanner.failureHoldMs(i % 6), TriagePlanner.failureHoldMs(i % 6))
            assertEquals(OldListenerGrant.validPackage(or.packageName), ListenerGrant.validPackage(nr.packageName))
            calls++
        }

        // CatchUp check
        val batch = (0 until 50).map { randomRecord(it) }
        val caughtNew = CatchUp.select(batch.map { it.first }, 1_010_000L, 1_020_000L).map { it.key to it.postedAtMs }
        val caughtOld = OldCatchUp.select(batch.map { it.second }, 1_010_000L, 1_020_000L).map { it.key to it.postedAtMs }
        assertEquals(caughtOld, caughtNew)
        calls++

        assertTrue("Expected 2000+ differential calls, ran $calls", calls >= 2_000)
    }

    private fun planSignature(p: Any): String = when (p) {
        is TriagePlan.Send -> "Send:${p.packageName}"
        is TriagePlan.WaitUntil -> "Wait:${p.atMs}"
        is TriagePlan.Idle -> "Idle:${p.why.name}"
        is OldPlan.Send -> "Send:${p.packageName}"
        is OldPlan.WaitUntil -> "Wait:${p.atMs}"
        is OldPlan.Idle -> "Idle:${p.why.name}"
        else -> p.toString()
    }
}
