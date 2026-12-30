package com.shlok.ezer.browser.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import com.shlok.ezer.browser.BrowserTab
import com.shlok.ezer.browser.CustomSearchEngine
import com.shlok.ezer.browser.FavoriteSite
import com.shlok.ezer.browser.PageBookmark
import com.shlok.ezer.browser.RecentItem
import com.shlok.ezer.browser.SearchEngine
import com.shlok.ezer.browser.SearchEngineSpec
import com.shlok.ezer.browser.SiteLooks
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import com.shlok.ezer.ui.gallery.assertForEveryone
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class BrowserLookTest {
    @get:Rule val compose = createComposeRule()
    private val done = mutableListOf<String>()
    private val hosts = listOf("shop.example.com", "news.example.org", "maps.example.net", "mail.example.com", "video.example.org")
    private val sites = hosts.mapIndexed { i, h -> FavoriteSite(h, loggedIn = i == 0 || i == 3) }
    private val recent = listOf(
        RecentItem("https://www.bing.com/search?q=weekend", "Search: Weekend plans", "Bing", null, true, 60_000),
        RecentItem("https://news.example.org/a", "What the new trains will cost", "news.example.org", "news.example.org", false, 50_000),
        RecentItem("https://maps.example.net/", "Way to the station", "maps.example.net", "maps.example.net", false, 40_000),
    )
    private val marks = listOf(PageBookmark("https://shop.example.com/item/1", "A lamp for the desk", 1_000))
    private val tabs = listOf(BrowserTab("a", "Way to the station", "https://maps.example.net/", "maps.example.net", true), BrowserTab("b", "Mail", "https://mail.example.com/", "mail.example.com", false))

    private fun show(look: GalleryLook = GalleryLook(), open: List<BrowserTab> = emptyList(), empty: Boolean = false) {
        var engine by mutableStateOf<SearchEngineSpec>(SearchEngine.Bing)
        val own = listOfNotNull(CustomSearchEngine.create("My search", "https://search.example.com/?q=%s"))
        compose.setContent {
            GalleryFrame(look) { PageBackground {
                BrowserStart(
                    if (empty) emptyList() else sites, if (empty) emptyList() else recent, { SiteLooks.faceOf(it, emptyMap()) { File("none") } },
                    onBack = {}, onSubmit = {}, onOpenUrl = {}, onOpenSite = {}, onRemoveSite = { done += "remove ${it.host}" }, onAddHint = {},
                    bookmarks = if (empty) emptyList() else marks, onShowBookmarks = { done += "bookmarks" }, onHistory = { done += "history" },
                    tabsCount = open.size, tabs = open, onTabs = { done += "tabs" },
                    engine = engine, custom = own, onPickEngine = { engine = it; done += it.id }, now = 90_000,
                )
            } }
        }
    }

    private fun look(name: String) { compose.waitForIdle(); compose.onRoot().captureRoboImage(File("build/looks/$name.png")) }

    @Test fun startPage() {
        show(open = tabs)
        look("start")
        compose.assertForEveryone()
        compose.onNodeWithTag("browser-open-tabs").assertTextContains("2 open tabs").performClick()
        compose.onNodeWithText("All").performScrollTo().performClick()
        compose.onNodeWithText("Bookmarks").performClick()
        compose.onNodeWithText("A lamp for the desk").assertExists()
        compose.onNodeWithText("All").performScrollTo().performClick()
        assertEquals(listOf("tabs", "history", "bookmarks"), done)
    }

    @Test fun theSearchEngineOpensInPlaceAndClosesWithAChoice() {
        show()
        compose.onNodeWithTag("browser-engine").performClick()
        look("start-engines")
        compose.assertForEveryone()
        compose.onNodeWithText("DuckDuckGo").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithTag("browser-engine-picker").assertCountEquals(0)
        compose.onNodeWithTag("browser-engine").assertTextContains("Search with DuckDuckGo")
        assertEquals(listOf("duckduckgo"), done)
    }

    @Test fun darkAndLarge() {
        show(GalleryLook(dark = true, largeText = true))
        compose.onNodeWithTag("browser-engine").performClick()
        look("start-dark-large")
        compose.assertForEveryone()
    }

    @Test fun rightToLeftInTheDark() {
        show(GalleryLook(dark = true, rightToLeft = true), tabs)
        look("start-dark-rtl")
        compose.assertForEveryone()
    }

    @Test fun nothingVisitedYet() {
        show(empty = true)
        look("start-empty")
        compose.assertForEveryone()
    }

    @Test fun editing() {
        show()
        compose.onNodeWithText("Edit").performClick()
        look("start-edit")
        compose.assertForEveryone()
        compose.onAllNodesWithTag("browser-site-remove", useUnmergedTree = true)[0].performClick()
        assertEquals(listOf("remove shop.example.com"), done)
    }

    @Test @Config(qualifiers = "w840dp-h700dp") fun onATablet() {
        show(open = tabs)
        look("start-tablet")
        compose.assertForEveryone()
    }

    private val face = { h: String -> SiteLooks.faceOf(h, emptyMap()) { File("none") } }

    private fun sheet(name: String, dark: Boolean, large: Boolean, content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers(if (dark) "+night" else "+notnight")
        RuntimeEnvironment.setFontScale(if (large) 2f else 1f)
        compose.setContent { GalleryFrame(GalleryLook(dark = dark, largeText = large)) { content() } }
        compose.waitForIdle()
        compose.onNodeWithTag(name).captureRoboImage(File("build/looks/$name${if (large) "-large" else ""}.png"))
        compose.assertForEveryone()
    }

    private val pageMenu: @Composable () -> Unit = {
        BrowserMoreSheet(face("shop.example.com"), "shop.example.com", favorite = true, desktop = false, onDismiss = {}, onReload = {}, onCopy = {}, onOpenOutside = {}, onToggleFavorite = {}, onToggleDesktop = {}, tabsCount = 2)
    }

    @Test fun pageMenu() = sheet("browser-more", dark = false, large = false, pageMenu)
    @Test fun pageMenuLargeInTheDark() = sheet("browser-more", dark = true, large = true, pageMenu)
    @Test fun openTabs() = sheet("browser-tabs", dark = true, large = false) { TabsSheet(tabs, {}, {}, {}, {}, face) }
    @Test fun history() = sheet("browser-history", dark = false, large = false) { HistorySheet(recent, 90_000, {}, {}, {}, {}, face) }
    @Test fun clearData() = sheet("browser-clear-data", dark = false, large = false) { ClearDataSheet({}) { _, _, _ -> } }
    @Test fun clearDataLarge() = sheet("browser-clear-data", dark = true, large = true) { ClearDataSheet({}) { _, _, _ -> } }
    @Test fun startMenuNamesTheDownloads() {
        compose.setContent { GalleryFrame(GalleryLook()) { BrowserMenuSheet(0, {}, {}, {}, {}, { done += "downloads" }) } }
        compose.onNodeWithText("Downloads").performClick()
        assertEquals(listOf("downloads"), done)
    }
}
