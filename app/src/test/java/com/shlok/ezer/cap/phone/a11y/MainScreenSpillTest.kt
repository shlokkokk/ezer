package com.shlok.ezer.cap.phone.a11y

import android.view.accessibility.AccessibilityEvent
import com.shlok.ezer.cap.phone.a11y.MainScreenSpill.InUse
import com.shlok.ezer.cap.phone.a11y.MainScreenSpill.PullBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainScreenSpillTest {
    private val since = 10_000L
    private val window = 6_000L
    private val launchers = setOf("com.home")
    private val home = launchers + "com.shlok.ezer"

    private fun arrival(
        task: Int = 7, pkg: String? = "com.chat", at: Long = since + 500, from: Int = MainScreenSpill.NEW,
        sameTask: Boolean = false, standard: Boolean = true, now: Int = MainScreenSpill.MAIN, user: Int = 0,
    ) = MainScreenSpill.Arrival(task, pkg, user, at, from, sameTask, standard, now)

    private fun decide(
        vararg a: MainScreenSpill.Arrival,
        topBefore: Int = 3,
        taps: List<MainScreenSpill.Tap> = emptyList(),
        userActiveBefore: Boolean = false,
    ) = MainScreenSpill.decide(a.toList(), since, window, topBefore, home, taps, launchers, userActiveBefore)

    @Test fun newTaskOnTheMainScreenRightAfterTheActionIsPulledBack() {
        assertEquals(listOf(PullBack(arrival())), decide(arrival()))
    }

    @Test fun backgroundTaskOnTheMainScreenBroughtToFrontIsPulledBackToo() {
        val a = arrival(from = MainScreenSpill.MAIN)
        assertEquals(listOf(PullBack(a)), decide(a))
    }

    @Test fun outsideTheWindowIsNotThisAction() {
        assertTrue(decide(arrival(at = since - 1)).isEmpty())
        assertTrue(decide(arrival(at = since + window + 1)).isEmpty())
    }

    @Test fun launcherEzerAndNonStandardPagesAreNotSpills() {
        assertTrue(decide(arrival(pkg = "com.home")).isEmpty())
        assertTrue(decide(arrival(pkg = "com.shlok.ezer")).isEmpty())
        assertTrue(decide(arrival(standard = false)).isEmpty())
        assertTrue(decide(arrival(pkg = null)).isEmpty())
    }

    @Test fun taskMovedFromAnotherDisplayIsATakeoverNotASpill() {
        assertTrue(decide(arrival(from = 5)).isEmpty())
    }

    @Test fun taskNoLongerOnTheMainScreenIsLeftAlone() {
        assertTrue(decide(arrival(now = 5)).isEmpty())
        assertTrue(decide(arrival(now = -1)).isEmpty())
    }

    @Test fun userTappingTheMainScreenMeansTheUserOpenedIt() {
        val other = MainScreenSpill.Tap(since + 400, "com.other")
        assertTrue(decide(arrival(at = since + 900), taps = listOf(other)).isEmpty())
    }

    @Test fun userActivityJustBeforeTheActionIsConservative() {
        val a = arrival(at = since + 900)
        assertEquals(listOf(InUse(a)), decide(a, userActiveBefore = true))
        assertEquals(listOf(PullBack(a)), decide(a, userActiveBefore = false))
    }

    @Test fun systemTouchWithoutASemanticClickKeepsTheUsersAppOnTheMainScreen() {
        assertTrue(MainScreenSpill.isUserTap(AccessibilityEvent.TYPE_TOUCH_INTERACTION_START))
        assertFalse(MainScreenSpill.isUserTap(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED))
        val touch = MainScreenSpill.Tap(since + 400, null)
        assertTrue(decide(arrival(at = since + 900), taps = listOf(touch)).isEmpty())
    }

    @Test fun returningHomeBeforeOpeningAnAppKeepsTheUsersAppOnTheMainScreen() {
        val desktop = arrival(task = 2, pkg = "com.home", at = since + 200, from = MainScreenSpill.MAIN)
        val opened = arrival(at = since + 900)
        assertTrue(decide(desktop, opened).isEmpty())
        val ezer = arrival(task = 2, pkg = "com.shlok.ezer", at = since + 200, from = MainScreenSpill.MAIN)
        assertEquals(listOf(PullBack(opened)), decide(ezer, opened))
    }

    @Test fun switchingViaRecentsOrNonStandardNavKeepsTheUsersAppOnTheMainScreen() {
        val recents = arrival(task = 2, pkg = "com.android.systemui", at = since + 200, from = MainScreenSpill.MAIN, standard = false)
        val opened = arrival(at = since + 900)
        assertTrue(decide(recents, opened).isEmpty())
        val fromVirtual = arrival(task = 2, pkg = "com.android.systemui", at = since + 200, from = 5, standard = false)
        assertEquals(listOf(PullBack(opened)), decide(fromVirtual, opened))
    }

    @Test fun typingInTheArrivedAppKeepsItOnTheMainScreen() {
        assertTrue(MainScreenSpill.isUserTap(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED))
        val a = arrival(pkg = "com.tencent.mm", at = since + 900)
        val typing = MainScreenSpill.Tap(since + 1_200, "com.tencent.mm")
        assertEquals(listOf(InUse(a)), decide(a, taps = listOf(typing)))
    }

    @Test fun userActiveDetectsMainScreenInteractionsAfterArming() {
        assertFalse(MainScreenSpill.userActive(userActiveBefore = false, baselineInteractions = -1L, currentInteractions = 5L))
        assertFalse(MainScreenSpill.userActive(userActiveBefore = false, baselineInteractions = 5L, currentInteractions = 5L))
        assertTrue(MainScreenSpill.userActive(userActiveBefore = false, baselineInteractions = 5L, currentInteractions = 6L))
        assertTrue(MainScreenSpill.userActive(userActiveBefore = true, baselineInteractions = 5L, currentInteractions = 5L))
    }

    @Test fun userTappingThePopupItselfLeavesItThere() {
        val a = arrival(at = since + 900)
        assertEquals(listOf(InUse(a)), decide(a, taps = listOf(MainScreenSpill.Tap(since + 1_500, "com.chat"))))
        assertEquals(1, decide(a, taps = listOf(MainScreenSpill.Tap(since + 1_500, "com.other"))).size)
    }

    @Test fun previousTopComingBackIsNotASpill() {
        assertTrue(decide(arrival(task = 3, from = MainScreenSpill.MAIN), topBefore = 3).isEmpty())
    }

    @Test fun newPageInTheAppTheUserIsUsingIsReportedNotMoved() {
        val a = arrival(task = 3, sameTask = true, from = MainScreenSpill.MAIN)
        assertEquals(listOf(InUse(a)), decide(a, topBefore = 3))
    }

    @Test fun systemQuestionIsLeftForTheUserAndNothingElseIs() {
        val leave = MainScreenSpill.Handling.LeaveForUser
        val move = MainScreenSpill.Handling.Move
        assertEquals(leave, MainScreenSpill.handling(systemPackage = true, systemPicker = true, optionsMatch = false))
        assertEquals(leave, MainScreenSpill.handling(systemPackage = true, systemPicker = false, optionsMatch = true))
        assertEquals(move, MainScreenSpill.handling(systemPackage = true, systemPicker = false, optionsMatch = false))
        assertEquals(move, MainScreenSpill.handling(systemPackage = false, systemPicker = false, optionsMatch = true))
    }

    @Test fun appPickedByTheUserIsWhatCameUpAfterTheQuestionClosed() {
        val gone = since + 20_000
        val chooser = arrival(task = 8, pkg = "android", at = since + 300)
        val picked = arrival(task = 9, at = gone - 200)
        val pick = { list: List<MainScreenSpill.Arrival> -> MainScreenSpill.picked(list, 8, gone, 1_000, 3_000, 3, home) }
        assertEquals(picked, pick(listOf(chooser, picked)))
        assertEquals(picked, MainScreenSpill.picked(listOf(picked), 8, gone, 1_000, 3_000, 3, home))
        assertEquals(null, pick(listOf(chooser, arrival(task = 3, at = gone, from = MainScreenSpill.MAIN))))
        assertEquals(null, pick(listOf(arrival(task = 9, at = gone - 5_000))))
        val existing = arrival(task = 12, at = gone + 400, from = MainScreenSpill.MAIN, user = 128)
        assertEquals(existing, pick(listOf(chooser, existing)))
    }

    @Test fun pickedAppNeedsTheUserForAPasswordOrASecureUnreadablePage() {
        assertTrue(MainScreenSpill.needsUser(passwordField = true, readable = true, secureWindow = false))
        assertTrue(MainScreenSpill.needsUser(passwordField = false, readable = false, secureWindow = true))
        assertEquals(false, MainScreenSpill.needsUser(passwordField = false, readable = false, secureWindow = false))
        assertEquals(false, MainScreenSpill.needsUser(passwordField = false, readable = true, secureWindow = false))
    }

    @Test fun accountServiceWithoutLauncherIsAUserStep() {
        val auth = setOf("com.example.accounts", "com.example.chat")
        assertTrue(MainScreenSpill.authenticatorUi("com.example.accounts", auth, hasLauncher = false))
    }

    @Test fun authenticatorAppWithLauncherIsMovedBackAsBefore() {
        val auth = setOf("com.example.accounts", "com.example.chat")
        assertFalse(MainScreenSpill.authenticatorUi("com.example.chat", auth, hasLauncher = true))
        assertFalse(MainScreenSpill.authenticatorUi("com.example.helper", auth, hasLauncher = false))
    }

    @Test fun oneVerdictPerTaskInOrder() {
        val chooser = arrival(task = 8, pkg = "android", at = since + 300)
        val first = arrival(task = 7, at = since + 200)
        val again = arrival(task = 7, at = since + 600, sameTask = true, from = MainScreenSpill.MAIN)
        assertEquals(listOf(PullBack(chooser), PullBack(again)), decide(again, first, chooser))
    }

    private fun starter(pkg: String, from: String) = """
ACTIVITY MANAGER STARTER (dumpsys activity starter)
mLastHomeActivityStartRecord:
  packageName=com.home processName=com.home
  launchedFromUid=0 launchedFromPackage=null launchedFromFeature=null userId=0
mLastStarter:
  mCurrentUser=0
  mStartActivity:
    packageName=$pkg processName=$pkg
    launchedFromUid=10100 launchedFromPackage=$from launchedFromFeature=null userId=0
    Intent { act=android.intent.action.MAIN cat=[android.intent.category.LAUNCHER] cmp=$pkg/.Main bnds=[10,20][30,40] }
"""

    @Test
    fun appTheUserOpenedFromALaunchSurfaceIsNotPulledBack() {
        val surfaces = launchers + "com.android.systemui"
        assertTrue(MainScreenSpill.userLaunched("com.chat", MainScreenSpill.lastStart(starter("com.chat", "com.home")), surfaces))
        assertTrue(MainScreenSpill.userLaunched("com.chat", MainScreenSpill.lastStart(starter("com.chat", "com.android.systemui")), surfaces))
        assertFalse(MainScreenSpill.userLaunched("com.chat", MainScreenSpill.lastStart(starter("com.chat", "com.android.shell")), surfaces))
        assertFalse(MainScreenSpill.userLaunched("com.chat", MainScreenSpill.lastStart(starter("com.mail", "com.home")), surfaces))
        assertFalse(MainScreenSpill.userLaunched("com.chat", MainScreenSpill.lastStart("no starter"), surfaces))
    }
}
