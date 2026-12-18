package com.shlok.ezer.core.screen.uistate

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class AccuracyTest {
    private fun loc(
        name: String, x: Int = 100, y: Int = 100, ctx: String? = "Previous item", role: String = "TextView", rid: String? = null,
        hint: Boolean = false, inList: Boolean = false,
    ) = ElementLocator(role, name, rid, x, y, ctx, hint, inList)

    @Test fun findsSameElementAfterSmallShift() {
        val prev = loc("Bluetooth")
        val after = listOf(loc("WLAN", ctx = null), loc("Bluetooth", y = 150))
        assertEquals(Relocation.Found(1), relocate(prev, listOf(prev), after, 720))
    }

    @Test fun goneWhenNotInNewList() {
        assertEquals(Relocation.Gone, relocate(loc("Bluetooth"), listOf(loc("Bluetooth")), listOf(loc("WLAN")), 720))
    }

    @Test fun ambiguousWhenDuplicatedOrNameless() {
        val prev = loc("Delete")
        assertEquals(Relocation.Ambiguous, relocate(prev, listOf(prev), listOf(prev, prev.copy(centerY = 300)), 720))
        assertEquals(Relocation.Ambiguous, relocate(prev, listOf(prev, prev.copy(centerY = 300)), listOf(prev), 720))
        assertEquals(Relocation.Ambiguous, relocate(loc(""), listOf(loc("")), listOf(loc("")), 720))
    }

    @Test fun namelessWithResourceIdCanBeFound() {
        val prev = loc("", rid = "com.x:id/cart")
        assertEquals(Relocation.Found(0), relocate(prev, listOf(prev), listOf(prev.copy(centerX = 120)), 720))
    }

    @Test fun movedWhenContextChangesOrShiftTooFar() {
        val prev = loc("Add to cart", ctx = "Product A")
        assertEquals(Relocation.Moved, relocate(prev, listOf(prev), listOf(prev.copy(context = "Product B")), 720))
        // 0.15 × 720 = 108px
        assertEquals(Relocation.Moved, relocate(prev, listOf(prev), listOf(prev.copy(centerY = 100 + 109)), 720))
        assertEquals(Relocation.Found(0), relocate(prev, listOf(prev), listOf(prev.copy(centerY = 100 + 108)), 720))
    }

    private val tabs = listOf(loc("Home", 100, 1500, null), loc("Messages", 360, 1500, "Home"), loc("Me", 620, 1500, "Messages"))

    @Test fun sameSpotFoundWhenOnlyItsTextChangedOnAStillPage() {
        val prev = loc("Skip 3", 600, 50, ctx = "Ad", role = "Button", rid = "com.x:id/skip")
        val after = tabs + prev.copy(name = "Skip 2")
        assertEquals(Relocation.Found(3), relocate(prev, tabs + prev, after, 720))
    }

    @Test fun countdownOnASparseSplashPageIsFound() {
        val prev = loc("Skip 3", 600, 50, ctx = null, role = "TextView", rid = "com.x:id/skip")
        val rest = listOf(loc("Ad", 600, 1500, "Skip 3"), loc("Browser", 360, 1550, "Ad"))
        assertEquals(Relocation.Found(0), relocate(prev, listOf(prev) + rest, listOf(prev.copy(name = "Skip 2")) + rest, 720))
    }

    @Test fun rotatingPlaceholderInSearchBarIsFound() {
        val prev = loc("Apartments for rent", 360, 200, ctx = "Location", role = "EditText", rid = "com.x:id/search_bar", hint = true)
        val after = tabs + prev.copy(name = "Tablet")
        assertEquals(Relocation.Found(3), relocate(prev, tabs + prev, after, 720))
    }

    @Test fun differentControlInTheSameSpotIsNeverTaken() {
        val follow = loc("Follow", 600, 300, role = "Button", rid = "com.x:id/follow")
        assertEquals(Relocation.Gone, relocate(follow, tabs + follow, tabs + follow.copy(name = "Following"), 720))
        val next = loc("Next", 360, 1300, role = "Button", rid = "com.x:id/primary")
        assertEquals(Relocation.Gone, relocate(next, tabs + next, tabs + next.copy(name = "Confirm payment"), 720))
        val skip = loc("Skip 3", 600, 50, role = "Button")
        assertEquals(Relocation.Gone, relocate(skip, tabs + skip, tabs + skip.copy(name = "Skip 2"), 720))
        val skipRid = skip.copy(resourceId = "com.x:id/skip")
        assertEquals(Relocation.Gone, relocate(skipRid, tabs + skipRid, tabs + skip.copy(name = "Skip 2"), 720))
        val plain = loc("Apartments for rent", 360, 200, role = "TextView", rid = "com.x:id/title")
        assertEquals(Relocation.Gone, relocate(plain, tabs + plain, tabs + plain.copy(name = "Tablet"), 720))
    }

    @Test fun contextChangeInsideAListIsNotRelaxed() {
        val prev = loc("Buy", 360, 200, ctx = "Product A", role = "Button", inList = true)
        assertEquals(Relocation.Moved, relocate(prev, tabs + prev, tabs + prev.copy(context = "Product B"), 720))
    }

    @Test fun contextChangedByCarouselOnAStillPageIsFound() {
        val prev = loc("Search", 360, 200, ctx = "Carousel A", role = "Button")
        val after = tabs + prev.copy(context = "Carousel B")
        assertEquals(Relocation.Found(3), relocate(prev, tabs + prev, after, 720))
    }

    @Test fun sameSpotNotTrustedWhenThePageScrolledOrChanged() {
        val prev = loc("Add to cart", 360, 400, ctx = "Product A", role = "Button")
        val rows = listOf(loc("Product A", 100, 300, null), loc("Product B", 100, 500, "Product A"), loc("Product C", 100, 700, "Product B"))
        val scrolled = rows.map { it.copy(centerY = it.centerY - 200) } + prev.copy(context = "Product B")
        assertEquals(Relocation.Moved, relocate(prev, rows + prev, scrolled, 720))
        val otherPage = listOf(loc("Settings", 100, 300, null), loc("About", 100, 500, "Settings"), prev.copy(name = "Sign out"))
        assertEquals(Relocation.Gone, relocate(prev, rows + prev, otherPage, 720))
    }

    
    private class FakeField(
        var text: String?,
        val accepts: Boolean = true,
        val clearable: Boolean = true,
        val writeResult: Boolean = true,
        val format: (String) -> String = { it },
    ) : TextField {
        var writes = 0
        override fun read() = text
        override fun write(text: String): Boolean {
            writes++
            if (text.isEmpty()) { if (clearable && this.text != null) this.text = "" }
            else if (accepts && this.text != null) this.text = format(text)
            return writeResult
        }
    }

    private fun type(f: FakeField, t: String) = runBlocking { typeAndVerify(f, t) }

    @Test fun matchWhenTextLands() {
        assertEquals(Verification.MATCH, type(FakeField(""), "WLAN"))
        assertEquals(Verification.MATCH, type(FakeField("Old content"), "WLAN"))
        assertEquals(Verification.MATCH, type(FakeField("", format = { "138 0013 8000" }), "13800138000"))
    }

    @Test fun retriesOnlyOnceAndOnlyWhenTheTextDidNotLand() {
        val landed = FakeField("")
        assertEquals(Verification.MATCH, type(landed, "WLAN"))
        assertEquals(1, landed.writes)
        val first = object : TextField {
            var writes = 0; var text = ""
            override fun read() = text
            override fun write(text: String): Boolean { writes++; if (writes == 2) this.text = text; return true }
        }
        assertEquals(Verification.MATCH, runBlocking { typeAndVerify(first, "WLAN") })
        assertEquals(2, first.writes)
    }

    @Test fun passwordFieldIsWrittenOnceAndNeverRetried() {
        val f = FakeField("", accepts = false)
        assertEquals(Verification.UNKNOWN, runBlocking { typeAndVerify(f, "pw123456", secret = true) })
        assertEquals(1, f.writes)
    }

    @Test fun ignoredWriteIsNotMatch() {
        val f = FakeField("", accepts = false)
        assertEquals(Verification.MISMATCH, type(f, "WLAN"))
        assertEquals(2, f.writes)
    }

    @Test fun writeReportedFailedIsAFailedAttempt() {
        assertEquals(Verification.MISMATCH, type(FakeField("", accepts = false, writeResult = false), "WLAN"))
    }

    @Test fun containsIsNotEqual() {
        assertEquals(Verification.MISMATCH, type(FakeField("", format = { "${it}Settings" }), "WLAN"))
    }

    @Test fun baselineAlreadyTargetAndWriteIgnoredIsNotMatch() {
        assertEquals(Verification.UNKNOWN, type(FakeField("WLAN", accepts = false, clearable = false), "WLAN"))
        assertEquals(Verification.MISMATCH, type(FakeField("WLAN", accepts = false), "WLAN"))
        assertEquals(Verification.MATCH, type(FakeField("WLAN"), "WLAN"))
    }

    @Test fun fieldStuckOnSameTextButAppReactedIsUnknown() {
        fun run(f: FakeField, reacted: Boolean) = runBlocking { typeAndVerify(f, "Weather", reacted = { reacted }) }
        assertEquals(Verification.UNKNOWN, run(FakeField("Enter keywords", accepts = false), reacted = true))
        assertEquals(Verification.MISMATCH, run(FakeField("Enter keywords", accepts = false), reacted = false))
        assertEquals(Verification.MISMATCH, run(FakeField("Enter keywords", accepts = false, writeResult = false), reacted = true))
        assertEquals(Verification.MISMATCH, run(FakeField("", format = { "${it}Settings" }), reacted = true))
    }

    @Test fun retryUsesTheOtherWriteChannel() {
        val f = object : TextField {
            var text = ""
            var directWrites = 0
            var pasteWrites = 0
            override fun read() = text
            override fun write(text: String): Boolean {
                directWrites++
                return true
            }
            override fun retry(text: String): Boolean {
                pasteWrites++
                this.text = text
                return true
            }
        }
        assertEquals(Verification.MATCH, runBlocking { typeAndVerify(f, "WLAN") })
        assertEquals(1, f.directWrites)
        assertEquals(1, f.pasteWrites)
    }

    @Test fun unreadableFieldCannotHideARejectedWrite() {
        val f = FakeField(null, writeResult = false)
        assertEquals(Verification.MISMATCH, type(f, "secret"))
        assertEquals(1, f.writes)
        assertEquals(Verification.MISMATCH, runBlocking { typeAndVerify(f, "secret", secret = true) })
    }

    @Test fun unreadableFieldIsUnknown() {
        val f = FakeField(null)
        assertEquals(Verification.UNKNOWN, type(f, "secret"))
        assertEquals(1, f.writes)
    }

    @Test fun emptyTextMeansClear() {
        assertEquals(Verification.MATCH, type(FakeField("Old content"), ""))
        assertEquals(Verification.MISMATCH, type(FakeField("Old content", clearable = false), ""))
    }

    @Test fun labelReadbackIsAmbiguousWithoutChangingTheUsersText() {
        assertEquals(true, ambiguousFieldReadback("Search results", "Search", "results"))
        assertEquals(true, ambiguousFieldReadback("Search\n\tresults", "Search", "results"))
        assertEquals(true, ambiguousFieldReadback("  Search  results  ", "Search", "results"))
        assertEquals(false, ambiguousFieldReadback("Searchresults", "Search", "results"))
        assertEquals(false, ambiguousFieldReadback("Search results", "Search", "Search results"))
        assertEquals(false, ambiguousFieldReadback("Search results", "Search", "result"))
        assertEquals(false, ambiguousFieldReadback("Search results", null, "results"))
        assertEquals(false, ambiguousFieldReadback("Search results", "Search", ""))
        assertEquals(false, ambiguousFieldReadback("results", "Search", "results"))
    }

    @Test fun ambiguousReadbackStopsBeforeTheSecondWrite() {
        val f = object : TextField {
            var writes = 0
            override fun read(): String? = if (writes == 0) "" else null
            override fun write(text: String): Boolean { writes++; return true }
        }
        assertEquals(Verification.UNKNOWN, runBlocking { typeAndVerify(f, "results") })
        assertEquals(1, f.writes)
    }
}
