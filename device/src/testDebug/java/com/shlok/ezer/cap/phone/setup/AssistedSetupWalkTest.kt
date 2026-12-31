package com.shlok.ezer.cap.phone.setup

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The automatic setup walks the settings of phones by several makers, in more than one language, and says where it got stuck. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssistedSetupWalkTest {
    private val waits = mutableListOf<Boolean>()

    private fun others(from: Int, count: Int) = List(count) { Entry("Other setting ${from + it}", onTap = { error("tapped a setting nobody asked for") }) }

    // Developer options

    private fun FakeSettings.versionRow(label: String, id: String?, taps: Int = 7, pin: Boolean = false): Entry {
        var left = taps
        return Entry(word(label), id, onTap = {
            if (--left == 0) if (pin) ask("password_entry", looks = 30) { developer = true } else developer = true
        })
    }

    private fun profile(maker: String, vararg properties: Pair<String, String>, display: String = "test") =
        requireNotNull(DeveloperOptionsProfiles.resolve(maker, "test", display, "test", mapOf(*properties)::get))

    private fun turnsOn(phone: FakeSettings, profile: DeveloperOptionsProfile) = runTest {
        assertTrue(DeveloperOptionsNavigator.enable(phone, profile) { waits += it })
        assertTrue(phone.developer)
    }

    @Test fun aPixelHasItAtTheEndOfAboutPhone() {
        val phone = FakeSettings()
        val build = phone.versionRow("Build number", "build_number")
        phone.open(Page("About phone", { others(1, 18) + build }))
        turnsOn(phone, profile("Google"))
    }

    @Test fun thePinScreenIsLeftToThePerson() {
        val phone = FakeSettings()
        val build = phone.versionRow("Build number", "build_number", pin = true)
        phone.open(Page("About phone", { others(1, 3) + build }))
        turnsOn(phone, profile("Google"))
        assertTrue("the notification says a confirmation is wanted", true in waits)
    }

    @Test fun aSamsungHasItOnePageDeeper() = samsung(emptyMap())

    @Test fun aSamsungInAnotherLanguage() = samsung(
        mapOf("About phone" to "फ़ोन के बारे में", "Software information" to "सॉफ़्टवेयर जानकारी", "Build number" to "बिल्ड नंबर"),
    )

    private fun samsung(language: Map<String, String>) {
        val phone = FakeSettings(language)
        val build = phone.versionRow("Build number", null)
        val software = Page(phone.word("Software information"), { others(1, 5) + build + others(6, 4) })
        phone.open(Page(phone.word("About phone"), { others(1, 6) + Entry(phone.word("Software information"), onTap = { phone.open(software) }) + others(7, 4) }))
        turnsOn(phone, profile("Samsung", display = "One UI 7"))
    }

    @Test fun aXiaomiTapsItsOwnVersion() {
        val phone = FakeSettings()
        val version = phone.versionRow("OS version", null)
        phone.open(Page("About phone", { others(1, 4) + version }))
        turnsOn(phone, profile("Xiaomi", "ro.mi.os.version.name" to "OS2.0"))
    }

    @Test fun anOppoHasItUnderVersion() {
        val phone = FakeSettings()
        val build = phone.versionRow("Build number", "build_number")
        val version = Page("Version information", { listOf(build) })
        phone.open(Page("About device", { others(1, 3) + Entry("Version information", onTap = { phone.open(version) }) }))
        turnsOn(phone, profile("OnePlus", "ro.build.version.oplusrom" to "V15.0"))
    }

    @Test fun aVivoHasASwitch() {
        val phone = FakeSettings()
        phone.open(Page("Developer options", { listOf(Entry("Developer options", switch = { phone.developer }, onSwitch = { phone.developer = true })) }))
        turnsOn(phone, profile("vivo", "ro.vivo.os.build.display.id" to "OriginOS 5.0"))
    }

    @Test fun aPageWithoutItIsGivenUpInSeconds() = runTest {
        val phone = FakeSettings()
        phone.open(Page("About phone", { others(1, 12) }))
        assertFalse(DeveloperOptionsNavigator.enable(phone, profile("Google")) {})
        assertTrue("took $currentTime ms", currentTime < 15_000)
    }

    @Test fun aPageNobodyKnowsIsGivenUpInSeconds() = runTest {
        val phone = FakeSettings()
        phone.open(Page("Something else", { others(1, 12) }))
        assertFalse(DeveloperOptionsNavigator.enable(phone, profile("Google")) {})
        assertTrue("took $currentTime ms", currentTime < 15_000)
    }

    // USB debugging

    private fun FakeSettings.usbRow(allow: Boolean = true) = Entry(word("USB debugging"), switch = { usb }, onSwitch = {
        ask("button1") { usb = allow }
    })

    @Test fun usbDebuggingIsFoundWhereverTheListWasLeft() = runTest {
        for (start in listOf(0, 9, 30)) {
            val phone = FakeSettings(mapOf("USB debugging" to "USB-Debugging", "Developer options" to "Entwickleroptionen"))
            val usb = phone.usbRow()
            phone.open(Page("Entwickleroptionen", { others(1, 10) + usb + others(11, 24) }, top = start))
            assertTrue("from $start", DeveloperOptionsNavigator.enableUsbDebugging(phone) { waits += it })
            assertTrue(phone.usb)
        }
    }

    @Test fun aRefusedUsbQuestionDoesNotHang() = runTest {
        val phone = FakeSettings()
        val usb = phone.usbRow(allow = false)
        phone.open(Page("Developer options", { others(1, 3) + usb }))
        assertFalse(DeveloperOptionsNavigator.enableUsbDebugging(phone) {})
        assertTrue("took $currentTime ms", currentTime < 15_000)
    }

    @Test fun aMissingUsbRowDoesNotHang() = runTest {
        val phone = FakeSettings()
        phone.open(Page("Developer options", { others(1, 30) }))
        assertFalse(DeveloperOptionsNavigator.enableUsbDebugging(phone) {})
        assertTrue("took $currentTime ms", currentTime < 25_000)
    }

    // Wireless debugging and the pairing code

    private fun FakeSettings.wirelessPage(mainSwitch: String? = "Use wireless debugging", allow: Boolean = true) = Page(word("Wireless debugging"), {
        listOfNotNull(
            Entry(mainSwitch?.let(::word) ?: "", switch = { wireless }, switchLabelled = mainSwitch != null, clickable = false, onSwitch = { switchWireless(allow) }),
            Entry("Device name", onTap = { error("tapped the name") }),
            Entry(word("Pair device with pairing code"), onTap = { pairingOpen = true }).takeIf { wireless },
        )
    })

    private fun FakeSettings.switchWireless(allow: Boolean = true) {
        if (wifi) ask("button1") { wireless = allow }
    }

    private suspend fun pair(phone: FakeSettings, layout: WirelessSetupLayout) = WirelessPairingNavigator.walk(phone, layout) { waits += it }

    @Test fun aPixelOpensTheRowThenTurnsItOn() = standard(emptyMap())

    @Test fun theSameInJapanese() = standard(
        mapOf(
            "Developer options" to "開発者向けオプション", "Wireless debugging" to "ワイヤレス デバッグ",
            "Use wireless debugging" to "ワイヤレス デバッグを使用", "Pair device with pairing code" to "ペア設定コードによるデバイスのペア設定",
        ),
    )

    private fun standard(language: Map<String, String>) = runTest {
        for (start in listOf(0, 20)) {
            val phone = FakeSettings(language)
            val page = phone.wirelessPage()
            val row = Entry(phone.word("Wireless debugging"), switch = { phone.wireless }, onSwitch = { phone.switchWireless() }, onTap = { phone.open(page) })
            phone.open(Page(phone.word("Developer options"), { others(1, 12) + row + others(13, 14) }, top = start))
            assertEquals(AssistOutcome.Done, pair(phone, WirelessSetupLayout.Standard))
            assertTrue(phone.pairingOpen)
        }
    }

    @Test fun aRowWithoutASwitchOfItsOwnIsOpenedToo() = runTest {
        val phone = FakeSettings()
        val page = phone.wirelessPage()
        phone.open(Page("Developer options", { others(1, 4) + Entry("Wireless debugging", onTap = { phone.open(page) }) }))
        assertEquals(AssistOutcome.Done, pair(phone, WirelessSetupLayout.Standard))
    }

    @Test fun aRowIsOpenedAlsoWhileWirelessDebuggingIsOn() = runTest {
        val phone = FakeSettings().apply { wireless = true }
        val page = phone.wirelessPage()
        // Seen as one row with a switch that cannot be tapped by itself.
        phone.open(Page("Developer options", { others(1, 4) + Entry("Wireless debugging", switch = { phone.wireless }, onTap = { phone.open(page) }) }))
        assertEquals(AssistOutcome.Done, pair(phone, WirelessSetupLayout.Standard))
        assertTrue(phone.wireless)
    }

    @Test fun aTapThatOpensNothingIsMadeAgain() = runTest {
        val phone = FakeSettings()
        val page = phone.wirelessPage()
        var taps = 0
        val row = Entry("Wireless debugging", switch = { phone.wireless }, onSwitch = { phone.switchWireless() }, onTap = { if (++taps == 2) phone.open(page) })
        phone.open(Page("Developer options", { others(1, 4) + row }))
        assertEquals(AssistOutcome.Done, pair(phone, WirelessSetupLayout.Standard))
        assertEquals(2, taps)
    }

    @Test fun aRowThatNeverOpensIsGivenUp() = runTest {
        val phone = FakeSettings()
        var taps = 0
        phone.open(Page("Developer options", { others(1, 4) + Entry("Wireless debugging", onTap = { taps++ }) }))
        pair(phone, WirelessSetupLayout.Standard)
        assertEquals(3, taps)
        assertTrue("took $currentTime ms", currentTime < 25_000)
    }

    @Test fun aXiaomiHasASwitchWithoutAName() = runTest {
        val phone = FakeSettings()
        val page = phone.wirelessPage(mainSwitch = null)
        phone.open(Page("Developer options", { others(1, 9) + Entry("Wireless debugging", onTap = { phone.open(page) }) }))
        assertEquals(AssistOutcome.Done, pair(phone, WirelessSetupLayout.DetailsSwitch))
    }

    @Test fun aNewOppoHasTheSwitchInTheList() = runTest {
        val phone = FakeSettings()
        val page = phone.wirelessPage()
        val row = Entry("Wireless debugging", switch = { phone.wireless }, onSwitch = { phone.switchWireless() }, onTap = { phone.open(page) })
        phone.open(Page("Developer options", { others(1, 9) + row }))
        assertEquals(AssistOutcome.Done, pair(phone, WirelessSetupLayout.DeveloperOptionsSwitch))
    }

    @Test fun alreadyOnGoesStraightToTheCode() = runTest {
        val phone = FakeSettings().apply { wireless = true }
        phone.open(phone.wirelessPage())
        assertEquals(AssistOutcome.Done, pair(phone, WirelessSetupLayout.Standard))
        assertTrue(phone.wireless)
    }

    @Test fun everyWayToFailIsNamed() = runTest {
        fun phone(change: FakeSettings.() -> Unit = {}, allow: Boolean = true) = FakeSettings().apply(change).also { it.open(it.wirelessPage(allow = allow)) }
        assertEquals(AssistOutcome.NoWifi, pair(phone({ wifi = false }), WirelessSetupLayout.Standard))
        assertEquals(AssistOutcome.WirelessSwitch, pair(phone(allow = false), WirelessSetupLayout.Standard))
        val bare = FakeSettings().apply { open(Page("Developer options", { others(1, 20) })) }
        assertEquals(AssistOutcome.WirelessRow, pair(bare, WirelessSetupLayout.Standard))
        val noCode = FakeSettings().apply { wireless = true; open(Page("Wireless debugging", { others(1, 2) })) }
        assertEquals(AssistOutcome.PairingRow, pair(noCode, WirelessSetupLayout.Standard))
        assertTrue("took $currentTime ms for four", currentTime < 100_000)
    }

    @Test fun leavingSettingsEndsItWithoutATap() = runTest {
        val phone = FakeSettings()
        phone.open(Page("Developer options", { others(1, 30) }))
        val run = async { pair(phone, WirelessSetupLayout.Standard) }
        advanceTimeBy(1_500)
        phone.other = "com.example.game"
        assertEquals(AssistOutcome.LeftSettings, run.await())
    }

    @Test fun losingAccessibilityEndsItQuietly() = runTest {
        val phone = FakeSettings()
        phone.open(Page("Developer options", { others(1, 30) }))
        val run = async { pair(phone, WirelessSetupLayout.Standard) }
        advanceTimeBy(1_500)
        phone.connected = false
        assertEquals(AssistOutcome.Stopped, run.await())
    }
}
