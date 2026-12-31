package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UserProfile
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.core.screen.uistate.WebInfo
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.core.screen.uistate.AppCopies as OldCopies
import com.shlok.ezer.core.screen.uistate.BackAffordance as OldBack
import com.shlok.ezer.core.screen.uistate.CdpKeys as OldKeys
import com.shlok.ezer.core.screen.uistate.LaunchChooser as OldChooser
import com.shlok.ezer.core.screen.uistate.LimitNotice as OldNotice
import com.shlok.ezer.core.screen.uistate.PressKeys as OldPress
import com.shlok.ezer.core.screen.uistate.UnseenField as OldUnseen

class ScreenWordsOldNewTest {
    private val r = Random(5)
    private fun el(name: String, clickable: Boolean = true, role: String = "Button", id: String? = null, x: Int = 0, y: Int = 0, editable: Boolean = false) =
        UiElement("@e1", role, name, x, y, listOf(0, 0, 9, 9), id, clickable, editable, false)

    @Test fun keysAreTheSame() {
        assertEquals(OldPress.BY_NAME, PressKeys.BY_NAME); assertEquals(OldPress.DEVICE, PressKeys.DEVICE)
        for (i in -5..400) assertEquals("$i", listOf(OldPress.isAllowed(i), OldPress.isDeviceKey(i), OldPress.resolve("$i"), OldKeys.forAndroid(i)).toString(), listOf(PressKeys.isAllowed(i), PressKeys.isDeviceKey(i), PressKeys.resolve("$i"), CdpKeys.forAndroid(i)).toString())
        val parts = listOf("ctrl", "Control", "SHIFT", "alt", "option", "cmd", "command", "meta", "a", "Z", "1", "0", "Enter", "return", "NumpadEnter", "esc", "Tab", "space", " ", "", "up", "Left", "del", "Backspace", "Home", "PageUp", "F1", "\u00e9", "-", "/", "KEYCODE_ENTER", " KEYCODE_TAB ", "enter", "\u0130", "\u212A")
        for (name in parts) assertEquals("[$name]", "${OldKeys.named(name)} ${OldPress.resolve(name)}", "${CdpKeys.named(name)} ${PressKeys.resolve(name)}")
        for (a in parts) for (b in parts) for (c in parts) for (spec in listOf(a, "$a+$b", "$a + $b", "$a+$b+$c")) {
            val (was, now) = OldKeys.parseCombo(spec) to CdpKeys.parseCombo(spec)
            assertEquals("[$spec]", "$was ${was?.key} ${was?.bits} ${was?.androidMeta} ${was?.text}", "$now ${now?.key} ${now?.bits} ${now?.androidMeta} ${now?.text}")
        }
    }

    @Test fun limitsAreFoundAsBefore() {
        assertEquals(OldNotice.WORDS, LimitNotice.WORDS)
        val bits = listOf("You have", "reached", "exceeded", "hit", "the", "your", "daily", "limit", "quota", "cap", "capital", "today's", ",", "!", "Too many", "attempts", "requests", "Try again", "tomorrow", "later", "come back", "out of", "used up", "no more", "-", "  ", "\n", "White", "x".repeat(60), "x".repeat(20), "Limit", "REACHED")
        repeat(20_000) {
            fun text() = List(r.nextInt(1, 8)) { bits.random(r) }.joinToString(if (r.nextInt(5) == 0) "" else " ")
            fun screen(kept: List<UiElement>) = ScreenSnapshot("s", "a", kept + List(r.nextInt(4)) { el(text(), editable = r.nextInt(6) == 0).let { e -> if (r.nextInt(8) == 0) e.copy(hint = true) else e } }, 100, 100, web = if (r.nextInt(3) == 0) WebInfo("u", "t", "1", 200, dialog = PageDialog("alert", text())) else null)
            val before = if (r.nextInt(5) == 0) null else screen(emptyList())
            val after = screen(before?.elements.orEmpty().filter { r.nextBoolean() }.map { if (r.nextInt(4) == 0) it.copy(name = it.name.uppercase()) else it })
            assertEquals("$before $after", OldNotice.find(before, after)?.take(120), LimitNotice.find(before, after))
        }
    }

    @Test fun theWayBackIsFoundAsBefore() {
        val names = listOf("", " ", "Back", "back ", "Go back", "Back to home", "Go back home", "Feedback", "Navigate up", "Previous", "Previous page", "Back button", "Playback", "Come back", "Backup", "Back.", "Next", "Not back", "back?")
        val ids = listOf(null, "", "a:id/back", "a:id/btn_back", "a:id/action_bar_up", "a:id/refresh", "a:id/backup", "back", "a:id/BACK", "a:id/navigate_up", "a:id/iv_back", "a:id/back_button", "x/arrow_back")
        repeat(40_000) {
            val all = List(r.nextInt(1, 5)) { i -> el(names.random(r), r.nextInt(4) > 0, listOf("Button", "ImageButton", "ImageView", "Image", "TextView", "AppCompatImageButton").random(r), ids.random(r), r.nextInt(300), r.nextInt(400)).copy(ref = "@e$i") }
            assertEquals("$all", OldBack.find(all, 1000, 2000), BackAffordance.find(all, 1000, 2000))
        }
    }

    @Test fun copiesOfAppsAreFoundAsBefore() {
        val names = listOf("ADMIN", "FULL", "CLONED_PROFILE", "HW_HIDDENSPACE", "PRIVATE_SPACE", "GUEST", "guest", "QUIET_MODE", "DEMO", "MANAGED_PROFILE", "DISABLED", "EPHEMERAL", "PROFILE", "MULTI_CLONE")
        val types = listOf(null, "", "android.os.usertype.full.SYSTEM", "android.os.usertype.full.SECONDARY", "android.os.usertype.profile.MANAGED", "android.os.usertype.profile.CLONE", "android.os.usertype.profile.PRIVATE", "x.Clone.y")
        repeat(40_000) {
            val users = List(r.nextInt(1, 5)) { i ->
                AppCopies.User(i * 10, if (r.nextInt(3) == 0) 1 shl r.nextInt(14) else 0x10, types.random(r), listOf(0, 10, -10_000, -10_000).random(r), r.nextInt(5) > 0, r.nextInt(5) > 0, r.nextInt(8) == 0, listOf(null, true, false).random(r),
                    listOf(null, null, null, true, false).random(r), List(r.nextInt(3)) { names.random(r) }.takeIf { r.nextInt(3) > 0 }, listOf(null, 0, 10).random(r))
            }
            val old = users.map { OldCopies.User(it.id, it.flags, it.type, it.profileGroupId, it.running, it.unlocked, it.quiet, it.mediaShared, it.hidden, it.flagNames, it.parentId) }
            for (me in listOf(0, 10, 99)) {
                assertEquals("$users", OldCopies.summary(me, old), AppCopies.summary(me, users))
                assertEquals(OldCopies.usable(me, old), AppCopies.usable(me, users)); assertEquals(OldCopies.groupOf(me, old), AppCopies.groupOf(me, users))
                for (i in users.indices) for (group in listOf(0, 10, -10_000)) assertEquals("${users[i]} $me $group", OldCopies.verdict(old[i], me, group).name, AppCopies.verdict(users[i], me, group).name)
            }
        }
        val lines = listOf("  UserInfo{0:Owner:4c13} isPrimary=true", "  UserInfo{128:Clones:4000410} parentId=0", "UserInfo{11:x:1} parentId=-5 y", "    Flags: 19475 (ADMIN|FULL)", "    Flags: -1 ()", "Flags: 5 ( A | B |)", "  State: x", "", "  UserInfo{0:Again:1}", " x Flags: 5 (A)", "Flags: (A)")
        repeat(20_000) {
            val dump = List(r.nextInt(8)) { lines.random(r) }.joinToString(if (r.nextBoolean()) "\n" else "\r\n")
            assertEquals(dump, OldCopies.parseDumpsys(dump).toString(), AppCopies.parseDumpsys(dump).toString())
        }
        assertEquals("the old one fell over a number that is none", setOf(1), AppCopies.parseDumpsys("UserInfo{1:x}\nUserInfo{99999999999:x}\n Flags: 1 (A)").keys)
        val apps = listOf("a.b" to "A", "c.d" to "C", "a.b" to "Again"); val profiles = listOf(UserProfile(1, "Work", true), UserProfile(2, "", false), UserProfile(3, "None", true)); val has = mapOf(1 to setOf("a.b", "z"), 2 to setOf("c.d", "a.b"))
        assertEquals(OldCopies.copies(apps, profiles, has), AppCopies.copies(apps, profiles, has))
    }

    @Test fun theChoiceBetweenCopiesIsReadAsBefore() {
        val names = listOf("Chat", "Chat ", "chat", "Chat (Clone app)", "Clone app Chat", "Chat Work", "cancel", "", "Open Chat with", "Chatter", "C hat", "Clone app", "Work")
        repeat(40_000) {
            val all = List(r.nextInt(6)) { el(names.random(r), r.nextInt(5) > 0) }
            for (label in listOf("Chat", "", " ", "cl")) for (profiles in listOf(emptyList(), listOf("Clone app"), listOf("Clone app", "Work", ""), listOf("Chat"))) {
                assertEquals("$label $profiles ${all.map { it.name to it.clickable }}", OldChooser.options(label, all, profiles), LaunchChooser.options(label, all, profiles))
                assertEquals(OldChooser.optionIndices(label, all), LaunchChooser.optionIndices(label, all))
            }
        }
    }

    @Test fun textInUnseenFieldsIsCheckedAsBefore() {
        val texts = listOf("Hello", "OK", "ok", "a", "", "!!", "See you tomorrow", "aaaa", "aa", "Can we meet at three this afternoon at the coffee shop below the office", "noon at the coffee shop below the office", "Can we meet at three this", "123456789012345678901234567890", "1234567890", "12345", "exactly twenty four chars", "exactly sixteen!", "x".repeat(400)) + (13..24).flatMap { n -> (4..9).map { "abcdefghijk".take(it).padEnd(n, 'z') } + "yz".repeat(12).take(n).dropLast(1) + "abcd" }
        repeat(200_000) {
            fun lines() = if (r.nextInt(12) == 0) null else List(r.nextInt(5)) { VisibleTextLine(texts.random(r), listOf(r.nextInt(900), r.nextInt(900), r.nextInt(900, 999), r.nextInt(900, 999))) }
            val before = lines(); val after = if (r.nextInt(4) == 0) before else lines()?.plus(if (r.nextBoolean()) before.orEmpty() else emptyList())
            val typed = texts.random(r); val (changed, keyboard, point) = Triple(r.nextBoolean(), r.nextBoolean(), r.nextBoolean())
            assertEquals("[$typed] $before $after $changed", OldUnseen.typed(typed, before, after, changed, keyboard, point), UnseenField.typed(typed, before, after, changed, keyboard, point))
            val box = listOf(null, listOf(0, 600, 999, 999), listOf(1), listOf(500, 500, 700, 960)).random(r)
            assertEquals(OldUnseen.outside(before.orEmpty(), box), UnseenField.outside(before.orEmpty(), box))
        }
        for (was in listOf(ActionResult.Ok(), ActionResult.Ok(changed = false), ActionResult.Ok(changed = true, hint = "h"), ActionResult.Failed("x"))) for (up in listOf(true, false)) for (point in listOf(true, false))
            assertEquals(OldUnseen.cleared(was, up, point), UnseenField.cleared(was, up, point))
        assertEquals(OldUnseen.tapSwitched("a.b"), UnseenField.tapSwitched("a.b"))
    }
}
