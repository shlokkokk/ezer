package com.shlok.ezer.core.engine.self

import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.engine.general.OldNew
import com.shlok.ezer.core.self.SelfBrowserState
import com.shlok.ezer.core.self.SelfConfig
import com.shlok.ezer.core.self.SelfFavorite
import com.shlok.ezer.core.self.SelfPort
import com.shlok.ezer.core.self.SelfResult
import com.shlok.ezer.core.self.SelfScreen
import com.shlok.ezer.core.self.SelfSite
import com.shlok.ezer.core.self.SelfStatus
import com.shlok.ezer.core.self.toJson
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The tools for Ezer's own app: what they answer and what they do, side by side. */
class SelfOldNewTest {
    private class Desk(val browser: SelfBrowserState, val works: Boolean) : SelfPort {
        val log = ArrayList<String>()
        private fun did(what: String): SelfResult { log += what; return if (works) SelfResult(ok = true, requested = true, foreground = true) else SelfResult(ok = false, reason = "locked") }
        override suspend fun status() = SelfStatus("1", mainModel = "M")
        override suspend fun openScreen(screen: SelfScreen, note: String?) = did("screen $screen $note")
        override suspend fun openFile(path: String, name: String?) = did("file $path $name")
        override suspend fun notify(title: String, body: String, screen: SelfScreen?) = did("notify $title $body $screen")
        override suspend fun copy(text: String): Boolean { log += "copy $text"; return works }
        override suspend fun browserState() = browser
        override suspend fun openInBrowser(url: String, show: Boolean, reason: String?) = did("open $url $show")
        override suspend fun searchInBrowser(query: String, show: Boolean) = did("search $query $show")
        override suspend fun sites() = listOf(SelfSite("a.com", loggedIn = true), SelfSite("b.com", loggedIn = false, challenged = true))
        override suspend fun loginSite(host: String) = did("login $host")
        override suspend fun confirmLogin() = did("confirm")
        override suspend fun favorites(op: String, host: String?): List<SelfFavorite> { log += "favorites $op $host"; return listOf(SelfFavorite("a.com", true)) }
    }

    private class Config : SelfConfig {
        val log = ArrayList<String>()
        override fun options() = listOf(SelfConfig.Option("look", "Look", "dark", listOf("dark", "light")), SelfConfig.Option("name", "Name", "Ezer"))
        override fun set(key: String, value: String): String? { log += "$key=$value"; return if (key == "look") null else "no" }
    }

    private val calls = listOf(
        "ezer_status {}", "ezer_sites {}", "ezer_user_page {}", "ezer_confirm_login {}", "ezer_open_screen {}", "ezer_open_screen {\"screen\":\"plans\"}", "ezer_open_screen {\"screen\":\"about\",\"note\":\" n \"}", "ezer_open_screen {\"screen\":\"zz\"}", "ezer_open_screen {\"screen\":\"plans\",\"note\":\" \"}",
        "ezer_open_file {\"path\":\"/workspace/a.txt\"}", "ezer_open_file {\"path\":\"/workspace/a/../b\",\"name\":\"x\"}", "ezer_open_file {\"path\":\"/workspace/..\"}", "ezer_open_file {\"path\":\"/etc/passwd\"}", "ezer_open_file {\"path\":\"/workspace/a b..c\",\"name\":\" n \"}", "ezer_open_file {}",
        "ezer_notify {\"title\":\"T\",\"body\":\"B\"}", "ezer_notify {\"title\":\"T\"}", "ezer_notify {\"title\":\"T\",\"body\":\"B\",\"screen\":\"zz\"}", "ezer_notify {\"title\":\"T\",\"body\":\"B\",\"screen\":\"usage\"}", "ezer_copy {\"text\":\" hi \"}", "ezer_copy {\"text\":\" \"}",
        "ezer_open_in_browser {\"url\":\"https://a.com/x\"}", "ezer_open_in_browser {\"url\":\" https://a.com/x \",\"show\":false}", "ezer_open_in_browser {\"url\":\"javascript:x\"}", "ezer_open_in_browser {}", "ezer_search_in_browser {\"query\":\" tea \"}", "ezer_search_in_browser {\"query\":\"tea\",\"show\":false}", "ezer_search_in_browser {\"query\":\" \"}",
        "ezer_search_in_browser {\"query\":\"${"q".repeat(201)}\"}", "ezer_search_in_browser {\"query\":\"${"q".repeat(200)}\"}", "ezer_login_site {\"host\":\"https://www.A.com/x\"}", "ezer_login_site {\"host\":\"u@a.com\"}", "ezer_login_site {\"host\":\"a\"}", "ezer_favorites {}", "ezer_favorites {\"op\":\"list\",\"host\":\"a.com\"}", "ezer_favorites {\"op\":\"add\"}",
        "ezer_favorites {\"op\":\"add\",\"host\":\"www.a.com\"}", "ezer_favorites {\"op\":\"remove\",\"host\":\"u@a\"}", "ezer_favorites {\"op\":\"remove\",\"host\":\"a.com\"}", "ezer_favorites {\"op\":\"zz\"}", "ezer_favorites {\"op\":\"list\",\"host\":\"u@a\"}",
    )

    @Test fun `every tool answers and does the same`() = runTest {
        val states = listOf(SelfBrowserState(), SelfBrowserState(pageOpen = true, host = "h", title = "t", url = "https://h/", multiTab = true), SelfBrowserState(pageOpen = true, loaned = true), SelfBrowserState(loaned = true, multiTab = true))
        for (works in listOf(true, false)) for (state in states) {
            val before = Desk(state, works); val now = Desk(state, works)
            val both = OldNew(toolDispatcher(FakeScreen(), self = before, selfOperate = before), SelfTools.app(now, now))
            both.sheets()
            for (c in calls) both.call(c.substringBefore(' '), c.substringAfter(' '))
            both.expect()
            assertEquals(before.log, now.log)
        }
    }

    @Test fun `settings are read and changed the same`() = runTest {
        val before = Config(); val now = Config()
        val both = OldNew(toolDispatcher(FakeScreen(), selfConfig = before), SelfTools.settings(now))
        both.sheets()
        for (c in listOf("settings_list {}", "settings_set {}", "settings_set {\"key\":\"look\"}", "settings_set {\"key\":\"look\",\"value\":\"light\"}", "settings_set {\"key\":\"name\",\"value\":\"x\"}")) both.call(c.substringBefore(' '), c.substringAfter(' '))
        assertEquals(before.log, now.log)
        both.expect()
    }

    @Test fun `blanks around a value do no harm and a folder is no file`() = runTest {
        val desk = Desk(SelfBrowserState(), true); val config = Config()
        val both = OldNew(toolDispatcher(FakeScreen()), SelfTools.app(desk, desk) + SelfTools.settings(config))
        both.new("ezer_open_screen", "{\"screen\":\" about \"}"); both.new("ezer_open_file", "{\"path\":\" /workspace/a \"}"); both.new("ezer_open_file", "{\"path\":\"/workspace/\"}"); both.new("settings_set", "{\"key\":\" look \",\"value\":\" light \"}")
        assertEquals(listOf("screen About null", "file /workspace/a null"), desk.log)
        assertEquals(listOf("look=light"), config.log)
    }

    @Test fun `only three notifications of one task are shown`() = runTest {
        val shown = Desk(SelfBrowserState(), true); val refused = Desk(SelfBrowserState(), false)
        for ((desk, count) in listOf(shown to 3, refused to 5)) {
            val both = OldNew(toolDispatcher(FakeScreen()), SelfTools.app(desk, desk))
            val last = List(5) { both.new("ezer_notify", "{\"title\":\"T\",\"body\":\"B\"}") }.last()
            assertEquals(count, desk.log.size)
            assertEquals(desk === shown, "rate_limited" in last.content.toString())
        }
    }

    @Test fun `the state reads the same`() {
        for (s in listOf(SelfStatus(), SelfStatus("1", "b", true, 30, true, "M", "on", "off", true, true, true, true, "h.com", "T", 3, "running", 4, 2, 5, "9", "ready", true, listOf("a", "b"), true),
            SelfStatus(userPageHost = "h"), SelfStatus(userPageTitle = "h"), SelfStatus(taskState = "x"), SelfStatus(taskStep = 3), SelfStatus(batteryUnrestricted = false, mainModel = "", updateVersion = ""))) assertEquals(s.toJson().toString(), s.words().toString())
        for (r in listOf(SelfResult(true), SelfResult(false, reason = "x"), SelfResult(true, true, true, true, true, "y"))) assertEquals(r.toJson().toString(), r.words().toString())
    }
}
