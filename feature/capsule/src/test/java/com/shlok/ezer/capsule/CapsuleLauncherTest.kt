package com.shlok.ezer.capsule

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.settings.RecommendedTask
import com.shlok.ezer.settings.TaskTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CapsuleLauncherTest {
    @get:Rule val texts = EnglishStrings()

    private val idle = CapsuleView.Shown(CapsuleKind.Idle, "")
    private val lastChat = CardView.Chat("c-old", title = "book tickets")

    private fun slots(items: List<ArcItem>) = items.filterIsInstance<ArcItem.Slot>().map { it.slot }

    @Test fun defaultsAreTheFixedFour() {
        val four = listOf(LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Type, LaunchEntry.Favorites).map { LaunchSlot(it) }
        assertEquals(four, CapsuleLauncher.DEFAULT)
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse(null))
    }

    @Test fun formatRoundTrips() {
        val mine = listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.OpenEzer))
        assertEquals("NewChat,Talk,Saved:t1,OpenEzer", CapsuleLauncher.format(mine))
        assertEquals(mine, CapsuleLauncher.parse(CapsuleLauncher.format(mine)))
    }

    @Test fun miniAppSlotRoundTrips() {
        val mine = listOf(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Type))
        assertEquals("MiniApp:ledger-3f9a,Talk,Saved:t1,Type", CapsuleLauncher.format(mine))
        assertEquals(mine, CapsuleLauncher.parse(CapsuleLauncher.format(mine)))
        assertEquals("MiniApp:ledger-3f9a", CapsuleLauncher.key(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a")))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,MiniApp:"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,MiniApp"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,Ledger:x"))
        val old = listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.OpenEzer))
        assertEquals(old, CapsuleLauncher.parse("NewChat,Talk,Saved:t1,OpenEzer"))
    }

    @Test fun miniAppSlotShowsItsName() {
        val mine = listOf(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites))
        val named = CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = true, miniApps = mapOf("ledger-3f9a" to "track spending"))
        assertEquals(ArcItem.Slot(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), "track spending"), named[0])
        val unknown = CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = true)
        assertEquals(ArcItem.Slot(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), "Mini apps"), unknown[0])
        val gone = CapsuleLauncher.resolve(mine, emptyList(), canTalk = true, miniApps = emptyMap())
        assertEquals(LaunchSlot(LaunchEntry.AskScreen), gone[0])
    }

    @Test fun brokenStringFallsBackToDefault() {
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse(""))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,Favorites,OpenEzer"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("Talk,Talk,Type,Favorites"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("x,y,z,w"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,Saved:"))
    }

    @Test fun variableSlotCountsRoundTripAndEnforceBounds() {
        val one = listOf(LaunchSlot(LaunchEntry.AskScreen))
        assertEquals(one, CapsuleLauncher.parse("AskScreen"))
        assertEquals(one, CapsuleLauncher.removeSlot(one, 0))

        val two = CapsuleLauncher.addSlot(one, LaunchSlot(LaunchEntry.Talk))
        assertEquals(listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Talk)), two)
        assertEquals(two, CapsuleLauncher.parse(CapsuleLauncher.format(two)))
        // duplicate ignored
        assertEquals(two, CapsuleLauncher.addSlot(two, LaunchSlot(LaunchEntry.Talk)))
        // remove restores 1
        assertEquals(one, CapsuleLauncher.removeSlot(two, 1))
        // cannot exceed MAX_SLOTS (4)
        assertEquals(
            CapsuleLauncher.DEFAULT,
            CapsuleLauncher.addSlot(CapsuleLauncher.DEFAULT, LaunchSlot(LaunchEntry.OpenEzer)),
        )
    }

    @Test fun urgentDoesNotOpenTheArc() {
        listOf(CapsuleKind.NeedConfirm, CapsuleKind.NeedTakeover, CapsuleKind.NeedAnswer, CapsuleKind.NeedStep, CapsuleKind.HandedOver)
            .forEach { assertFalse(it.name, CapsuleLauncher.opensArc(it)) }
        listOf(CapsuleKind.Running, CapsuleKind.Done, CapsuleKind.Notice, CapsuleKind.KeptPage, CapsuleKind.Idle)
            .forEach { assertTrue(it.name, CapsuleLauncher.opensArc(it)) }
    }

    @Test fun urgentClosesTheArc() {
        assertTrue(CapsuleLauncher.closesOnChange(true, CapsuleKind.NeedConfirm))
        assertFalse(CapsuleLauncher.closesOnChange(true, CapsuleKind.Running))
        assertFalse(CapsuleLauncher.closesOnChange(false, CapsuleKind.NeedConfirm))
    }

    @Test fun idleHasNoStatusItem() {
        val items = CapsuleLauncher.items(idle, null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = true)
        assertEquals(6, items.size)
        assertEquals(CapsuleLauncher.DEFAULT, slots(items))
        assertEquals(ArcItem.Settings, items[items.size - 2])
        assertEquals(ArcItem.Hide, items.last())
        assertEquals(listOf("Ask about this screen", "Talk", "Type", "Saved tasks"), items.filterIsInstance<ArcItem.Slot>().map { it.label })
    }

    @Test fun runningAddsStatusOnTop() {
        val view = CapsuleView.Shown(CapsuleKind.Running, "doing", count = 1)
        val items = CapsuleLauncher.items(view, "book tickets for Saturday", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true)
        assertEquals(ArcItem.Status(CapsuleKind.Running, "book tickets for Saturday"), items[0])
        assertEquals(7, items.size)
        assertEquals(ArcItem.Settings, items[items.size - 2])
        assertEquals(ArcItem.Hide, items.last())
    }

    @Test fun unseenResultStaysInTheArcAfterIdle() {
        val done = CardRun(CapsuleRun("a", "c-a", TaskState.Succeeded("ready"), goal = "book tickets for Saturday\ntwo tickets"), CapsuleKind.Done, "")
        val items = CapsuleLauncher.items(idle, null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = true, unseen = listOf(done))
        assertEquals(ArcItem.Result(CapsuleKind.Done, "book tickets for Saturday two tickets", "c-a"), items[0])
        assertEquals("See result · book tickets for Saturday two tickets · Done", CapsuleLauncher.statusLabel((items[0] as ArcItem.Result).status))
        assertEquals(CapsuleLauncher.DEFAULT, slots(items))
        val running = CapsuleView.Shown(CapsuleKind.Running, "doing", count = 1, runKey = "b")
        val busy = CapsuleLauncher.items(running, "buy toothpaste", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true, unseen = listOf(done))
        assertEquals(listOf(ArcItem.Status(CapsuleKind.Running, "buy toothpaste"), ArcItem.Result(CapsuleKind.Done, "book tickets for Saturday two tickets", "c-a")), busy.take(2))
        val lingering = CapsuleView.Shown(CapsuleKind.Done, "all set", runKey = "a")
        val once = CapsuleLauncher.items(lingering, "book tickets for Saturday", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true, unseen = listOf(done))
        assertTrue(once.none { it is ArcItem.Result })
    }

    @Test fun noticeStatusCarriesCount() {
        val view = CapsuleView.Shown(CapsuleKind.Notice, "", count = 3)
        val items = CapsuleLauncher.items(view, null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = true)
        assertEquals(ArcItem.Status(CapsuleKind.Notice, null, 3), items[0])
    }

    @Test fun deletedSavedTaskFallsBackToDefault() {
        val mine = listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.OpenEzer))
        val saved = listOf(RecommendedTask("t1", "track the parcel", "track my parcel"))
        val items = CapsuleLauncher.items(idle, null, mine, saved, canTalk = true)
        val got = items.filterIsInstance<ArcItem.Slot>()
        assertEquals(LaunchSlot(LaunchEntry.AskScreen), got[2].slot)
        assertEquals(ArcItem.Slot(LaunchSlot(LaunchEntry.Saved, "t1"), "track the parcel"), got[1])
        assertEquals(4, got.size)
    }

    @Test fun deletedSavedTaskNeverDropsAnEntry() {
        val mine = listOf(LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.Favorites))
        assertEquals(
            listOf(LaunchEntry.Type, LaunchEntry.Talk, LaunchEntry.AskScreen, LaunchEntry.Favorites),
            slots(CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = true)).map { it.entry },
        )
        val two = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Saved, "a"), LaunchSlot(LaunchEntry.Saved, "b"), LaunchSlot(LaunchEntry.Type))
        assertEquals(
            listOf(LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Favorites, LaunchEntry.Type),
            slots(CapsuleLauncher.items(idle, null, two, emptyList(), canTalk = true)).map { it.entry },
        )
    }

    @Test fun deletedSavedTaskUsesAnExtraOnceEveryDefaultIsTaken() {
        val mine = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites), LaunchSlot(LaunchEntry.Saved, "gone"))
        assertEquals(listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites), LaunchSlot(LaunchEntry.NewChat)),
            CapsuleLauncher.resolve(mine, emptyList(), canTalk = false))
        assertEquals(4, slots(CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = false)).size)
        val more = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Saved, "gone"))
        val noTalk = listOf(LaunchSlot(LaunchEntry.Favorites)) + more.drop(1)
        assertEquals(LaunchSlot(LaunchEntry.Talk), CapsuleLauncher.resolve(more, emptyList(), canTalk = true)[3])
        assertEquals(LaunchSlot(LaunchEntry.Favorites), CapsuleLauncher.resolve(more, emptyList(), canTalk = false)[3])
        assertEquals(LaunchSlot(LaunchEntry.AskScreen), CapsuleLauncher.resolve(noTalk, emptyList(), canTalk = false)[3])
        val full = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Favorites), LaunchSlot(LaunchEntry.Saved, "gone"))
        assertEquals(LaunchSlot(LaunchEntry.Type), CapsuleLauncher.resolve(full, emptyList(), canTalk = false)[3])
        val extras = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites), LaunchSlot(LaunchEntry.Saved, "gone"))
        val withNewChat = listOf(LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites))
        assertEquals(LaunchSlot(LaunchEntry.NewChat), CapsuleLauncher.resolve(extras, emptyList(), canTalk = false)[3])
        assertEquals(LaunchSlot(LaunchEntry.NewChat), CapsuleLauncher.resolve(withNewChat, emptyList(), canTalk = false)[0])
    }

    @Test fun talkIsDroppedWhenVoiceIsOff() {
        val items = CapsuleLauncher.items(idle, null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = false)
        assertTrue(slots(items).none { it.entry == LaunchEntry.Talk })
        assertEquals(5, items.size)
        val mine = listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.OpenEzer))
        val swapped = CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = false)
        assertEquals(listOf(LaunchEntry.NewChat, LaunchEntry.AskScreen, LaunchEntry.Type, LaunchEntry.OpenEzer), slots(swapped).map { it.entry })
        val noAsk = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.OpenEzer))
        assertEquals(listOf(LaunchEntry.AskScreen, LaunchEntry.Favorites, LaunchEntry.Type, LaunchEntry.OpenEzer),
            slots(CapsuleLauncher.items(idle, null, noAsk, emptyList(), canTalk = false)).map { it.entry })
    }

    @Test fun unpinningADeletedMiniAppFillsTheSlotWithAFreeEntry() {
        val mine = listOf(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites))
        assertEquals(CapsuleLauncher.resolve(mine, emptyList(), canTalk = true, miniApps = emptyMap()), CapsuleLauncher.unpin(mine, "ledger-3f9a", canTalk = true))
        assertEquals(LaunchSlot(LaunchEntry.AskScreen), CapsuleLauncher.unpin(mine, "ledger-3f9a", canTalk = true)[0])
        val two = listOf(LaunchSlot(LaunchEntry.MiniApp, "a-0001"), LaunchSlot(LaunchEntry.MiniApp, "b-0002"), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Type))
        assertEquals(listOf(LaunchSlot(LaunchEntry.MiniApp, "a-0001"), LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Type)),
            CapsuleLauncher.unpin(two, "b-0002", canTalk = true))
        assertEquals(two, CapsuleLauncher.unpin(two, "c-0003", canTalk = true))
        val noAsk = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.MiniApp, "a-0001"), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.OpenEzer))
        assertEquals(LaunchSlot(LaunchEntry.Favorites), CapsuleLauncher.unpin(noAsk, "a-0001", canTalk = false)[1])
    }

    @Test fun tapLabelSaysTheCapsuleOpensShortcuts() {
        for (kind in listOf(CapsuleKind.Idle, CapsuleKind.Running, CapsuleKind.Held, CapsuleKind.Done, CapsuleKind.Failed, CapsuleKind.KeptPage, CapsuleKind.Notice)) {
            assertEquals(kind.name, "Open shortcuts", CapsuleLauncher.tapLabel(kind, noteOpensEzer = false))
        }
        for (kind in listOf(CapsuleKind.NeedConfirm, CapsuleKind.NeedAnswer, CapsuleKind.NeedTakeover, CapsuleKind.NeedStep, CapsuleKind.HandedOver)) {
            assertEquals(kind.name, "Expand this task", CapsuleLauncher.tapLabel(kind, noteOpensEzer = false))
        }
        assertEquals("Open Ezer", CapsuleLauncher.tapLabel(CapsuleKind.Idle, noteOpensEzer = true))
    }

    @Test fun statusLabelReadsTheState() {
        assertEquals("See progress · book tickets for Saturday", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Running, "book tickets for Saturday")))
        assertEquals("See result · book tickets for Saturday · Done", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Done, "book tickets for Saturday")))
        assertEquals("See background page", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.KeptPage, null)))
        assertEquals("See reminders · 3", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Notice, null, 3)))
        assertEquals("See result · book tickets for Saturday · Didn’t work out", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Failed, "book tickets for Saturday")))
        assertEquals("See result · book tickets for Saturday · Stopped", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Cancelled, "book tickets for Saturday")))
        assertEquals("See progress · book tickets for Saturday", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Held, "book tickets for Saturday")))
    }

    @Test fun statusLabelWithoutTitleDropsTheTitle() {
        assertEquals("See progress", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Running, null)))
        assertEquals("See progress", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Held, "  ")))
        assertEquals("See result · Done", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Done, null)))
        assertEquals("See result · Didn’t work out", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Failed, "")))
    }

    @Test fun targetIsFreshWhileATaskIsActive() {
        val run = CapsuleRun(key = "r1", conversationId = "c1", state = TaskState.Idle)
        val running = CardRun(run, CapsuleKind.Running, "doing")
        val done = CardRun(run, CapsuleKind.Done, "all set")
        assertEquals(CardView.Chat(null, fresh = true), CapsuleLauncher.target(listOf(done, running), lastChat))
        assertEquals(lastChat, CapsuleLauncher.target(listOf(done), lastChat))
        assertEquals(lastChat, CapsuleLauncher.target(emptyList(), lastChat))
    }

    @Test fun savedTaskWithoutBlanksIsSentStraightAway() {
        assertEquals(SavedAction.Send, CapsuleLauncher.savedAction(RecommendedTask("t", "track the parcel", "track the parcel", fillIn = false)))
        assertEquals(SavedAction.Send, CapsuleLauncher.savedAction(RecommendedTask("t", "track the parcel", "track the parcel", fillIn = true)))
    }

    @Test fun savedTaskWithBlanksOpensTheCardToFill() {
        assertEquals(SavedAction.Fill, CapsuleLauncher.savedAction(RecommendedTask("t", "track the parcel", "track the parcel {{tracking number}}", fillIn = true)))
    }

    @Test fun aRunningTaskSkipsTheIdleLoad() {
        val running = CardRun(CapsuleRun(key = "r1", conversationId = "c1", state = TaskState.Idle), CapsuleKind.Running, "doing")
        val done = CardRun(CapsuleRun(key = "r2", conversationId = "c2", state = TaskState.Idle), CapsuleKind.Done, "all set")
        assertEquals(CardView.Chat(null, fresh = true), CapsuleLauncher.busyTarget(listOf(done, running)))
        assertEquals(null, CapsuleLauncher.busyTarget(listOf(done)))
        assertEquals(null, CapsuleLauncher.busyTarget(emptyList()))
    }

    @Test fun launchIsDroppedWhenTheCapsuleTurnsUrgentOrGoes() {
        listOf(CapsuleKind.NeedConfirm, CapsuleKind.NeedAnswer, CapsuleKind.NeedStep, CapsuleKind.NeedTakeover, CapsuleKind.HandedOver)
            .forEach { assertFalse(it.name, CapsuleLauncher.keepsLaunch(it)) }
        assertFalse(CapsuleLauncher.keepsLaunch(null))
        listOf(CapsuleKind.Idle, CapsuleKind.Running, CapsuleKind.Done, CapsuleKind.Notice, CapsuleKind.KeptPage)
            .forEach { assertTrue(it.name, CapsuleLauncher.keepsLaunch(it)) }
    }

    @Test fun savedFillCannotSendUntilEveryBlankIsFilled() {
        val fill = SavedFill(RecommendedTask("t", "ship something", "put {{goods}} ship to {{address}}", fillIn = true))
        assertEquals(listOf("goods", "address"), fill.fields)
        assertEquals(null, fill.text)
        assertEquals(null, fill.with(0, "book").text)
        assertEquals(null, fill.with(0, "book").with(1, "  ").text)
        val text = fill.with(0, "book").with(1, "Beijing").text
        assertEquals("put book ship to Beijing", text)
        assertFalse(text!!.contains("{{"))
    }

    @Test fun savedFillWithTooManyBlanksNeverSends() {
        val prompt = (1..TaskTemplate.MAX_FIELDS + 1).joinToString(" ") { "{{items $it}}" }
        var fill = SavedFill(RecommendedTask("t", "too many", prompt, fillIn = true))
        assertTrue(fill.tooMany)
        assertEquals(TaskTemplate.MAX_FIELDS, fill.fields.size)
        fill.fields.indices.forEach { fill = fill.with(it, "x") }
        assertEquals(null, fill.text)
    }

    @Test fun candidatesSkipWhatIsAlreadyInTheFour() {
        val saved = listOf(RecommendedTask("t1", "track the parcel", "track the parcel"), RecommendedTask("t2", "order delivery", "order delivery"))
        val mine = listOf(LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Saved, "t2"), LaunchSlot(LaunchEntry.Favorites))
        assertEquals(
            listOf(
                LaunchSlot(LaunchEntry.VoiceCall), LaunchSlot(LaunchEntry.Teach), LaunchSlot(LaunchEntry.OpenEzer),
                LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Talk),
            ),
            CapsuleLauncher.candidates(mine, saved),
        )
    }

    @Test fun replacingASlotNeverMakesADuplicate() {
        val four = CapsuleLauncher.DEFAULT
        assertEquals(
            listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites)),
            CapsuleLauncher.replace(four, 0, LaunchSlot(LaunchEntry.NewChat)),
        )
        assertEquals(four, CapsuleLauncher.replace(four, 0, LaunchSlot(LaunchEntry.Talk)))
        assertEquals(four, CapsuleLauncher.replace(four, 4, LaunchSlot(LaunchEntry.NewChat)))
        assertEquals(four, CapsuleLauncher.replace(four, -1, LaunchSlot(LaunchEntry.NewChat)))
    }

    @Test fun reorderFollowsTheDraggedKeys() {
        val four = listOf(LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Favorites))
        val keys = four.map(CapsuleLauncher::key)
        assertEquals(listOf("Type", "Saved:t1", "Talk", "Favorites"), keys)
        assertEquals(listOf(four[1], four[0], four[2], four[3]), CapsuleLauncher.reorder(four, listOf(keys[1], keys[0], keys[2], keys[3])))
        assertEquals(four, CapsuleLauncher.reorder(four, keys.take(3)))
        assertEquals(four, CapsuleLauncher.reorder(four, listOf(keys[0], keys[0], keys[2], keys[3])))
        assertEquals(four, CapsuleLauncher.reorder(four, listOf("NewChat", keys[1], keys[2], keys[3])))
    }

    @Test fun holdToTalkOffMakesLongPressDoNothing() {
        assertEquals(CapsuleLongPress.Talk, CapsuleLauncher.longPress(canTalk = true, holdToTalk = true))
        assertEquals(CapsuleLongPress.Ignore, CapsuleLauncher.longPress(canTalk = true, holdToTalk = false))
        assertEquals(CapsuleLongPress.Tap, CapsuleLauncher.longPress(canTalk = false, holdToTalk = true))
        assertEquals(CapsuleLongPress.Tap, CapsuleLauncher.longPress(canTalk = false, holdToTalk = false))
    }
}
