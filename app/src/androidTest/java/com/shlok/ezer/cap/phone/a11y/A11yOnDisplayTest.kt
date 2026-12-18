package com.shlok.ezer.cap.phone.a11y

import android.app.UiAutomation
import android.graphics.Path
import android.os.Build
import android.os.ParcelFileDescriptor
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.cap.phone.display.AgentDisplay
import com.shlok.ezer.shell.IEzerShell
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.cap.phone.shell.BuiltinShellConnection
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import com.shlok.ezer.a11y.EzerAccessibilityService

@RunWith(AndroidJUnit4::class)
class A11yOnDisplayTest {
    companion object {
        private const val SETTINGS = "com.android.settings"
        private lateinit var connection: BuiltinShellConnection

        @BeforeClass
        @JvmStatic
        fun bindShell() {
            val phone = PhoneServices.of(InstrumentationRegistry.getInstrumentation().targetContext)
            connection = BuiltinShellConnection(phone.hub) { phone.shellManager.engine.need() }
            InstrumentationRegistry.getInstrumentation().runOnMainSync { connection.bind() }
            awaitShell()
            rebindAccessibility()
        }

        @AfterClass
        @JvmStatic
        fun unbindShell() {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { connection.unbind() }
        }

        
        private fun rebindAccessibility() {
            if (ScreenAccessibility.instance.value != null) return
            val key = "enabled_accessibility_services"
            val ezer = "com.shlok.ezer/${EzerAccessibilityService::class.java.name}"
            val enabled = shellCommand("settings get secure $key").trim().split(':')
            if (ezer !in enabled) return
            try {
                shellCommand("settings put secure $key ${enabled.filter { it != ezer }.joinToString(":").ifEmpty { "\"\"" }}")
                Thread.sleep(500)
            } finally {
                // Always restore the original full list (including other apps' services)
                shellCommand("settings put secure $key ${enabled.joinToString(":")}")
            }
        }

        private fun shellCommand(cmd: String): String {
            // Do not suppress other accessibility services, or Ezer's service gets paused during the test
            val ua = InstrumentationRegistry.getInstrumentation()
                .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            val pfd = ua.executeShellCommand(cmd)
            return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
        }

        private fun awaitShell(): IEzerShell =
            DeviceSupport.awaitShell(connection)
    }

    private val shell: IEzerShell get() = awaitShell()
    private var display: AgentDisplay? = null

    @After
    fun tearDown() {
        display?.release()
    }

    private fun service(): ScreenAccessibility = runBlocking {
        withTimeoutOrNull(10_000) { ScreenAccessibility.instance.filterNotNull().first() }
    } ?: error("Ezer accessibility service is not enabled")

    private fun settingsOnNewDisplay(): AgentDisplay {
        val d = AgentDisplay(shell, 720, 1600, 320, InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.hardware.display.DisplayManager::class.java)).also { display = it }
        shell.startApp(d.displayId, SETTINGS)
        assertNotNull(pollUntil(5_000) { shell.topTaskId(d.displayId).takeIf { it != -1 } })
        return d
    }

    @Test
    fun seesVirtualDisplayWindow() {
        val a11y = service()
        val d = settingsOnNewDisplay()
        val found = pollUntil(5_000) {
            a11y.windowsOn(d.displayId).firstNotNullOfOrNull { w ->
                w.root?.let { root ->
                    (root.findAccessibilityNodeInfosByText("WLAN") + root.findAccessibilityNodeInfosByText("Settings"))
                        .firstOrNull()
                }
            }
        }
        assertNotNull("no Wi-Fi/Settings node in windows on display ${d.displayId}", found)
        // Main display windows must not leak into the virtual display list
        assertTrue(a11y.windowsOn(d.displayId).none { it.displayId != d.displayId })
    }

    @Test
    fun windowsOnUnknownDisplayIsEmpty() {
        assertEquals(emptyList<Any>(), service().windowsOn(987_654))
    }

    @Test
    fun gestureTapsVirtualDisplayOnly() = runBlocking {
        val a11y = service()
        val mainTop = shell.topTaskId(Display.DEFAULT_DISPLAY)
        val d = settingsOnNewDisplay()
        // Wait for a clickable list item to appear
        val item = pollUntil(5_000) { clickableItem(a11y, d.displayId) }
        assertNotNull("no clickable item on display ${d.displayId}", item)
        val before = stableFrame(d)

        val eventDisplays = async(start = CoroutineStart.UNDISPATCHED) {
            // Collect all events for a while to check none come from the main display
            val got = mutableListOf<AccessibilityEvent>()
            withTimeoutOrNull(3_000) { a11y.eventsFor(d.displayId).collect { got += it } }
            got
        }
        val path = Path().apply { moveTo(item!!.first.toFloat(), item.second.toFloat()) }
        assertTrue("gesture was cancelled", a11y.gesture(d.displayId, path, 50))

        val changed = pollUntil(3_000) { d.latestFramePng()?.takeIf { !it.contentEquals(before) } }
        assertNotNull("tap had no visible effect on the virtual display", changed)
        val events: List<AccessibilityEvent> = eventDisplays.await()
        assertTrue("no accessibility event for display ${d.displayId}", events.isNotEmpty())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertTrue(
                "main-screen event leaked into display ${d.displayId}",
                events.none { it.displayId == Display.DEFAULT_DISPLAY },
            )
        }
        assertEquals("main screen top task changed", mainTop, shell.topTaskId(Display.DEFAULT_DISPLAY))
    }

    /** Center on screen of the first clickable item. */
    private fun clickableItem(a11y: ScreenAccessibility, displayId: Int): Pair<Int, Int>? {
        val rect = android.graphics.Rect()
        for (w in a11y.windowsOn(displayId)) {
            val root = w.root ?: continue
            val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
            while (queue.isNotEmpty()) {
                val n = queue.removeFirst()
                n.getBoundsInScreen(rect)
                // Skip the title bar area and tap a list item below the middle
                if (n.isClickable && n.isVisibleToUser && rect.top > 300 && rect.height() in 40..400) {
                    return rect.centerX() to rect.centerY()
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let(queue::add)
            }
        }
        return null
    }

    private fun stableFrame(d: AgentDisplay): ByteArray {
        var last = pollUntil(2_000) { d.latestFramePng() }!!
        repeat(10) {
            Thread.sleep(500)
            val now = d.latestFramePng()!!
            if (now.contentEquals(last)) return now
            last = now
        }
        return last
    }

    private fun <T : Any> pollUntil(timeoutMs: Long, block: () -> T?): T? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            block()?.let { return it }
            Thread.sleep(100)
        }
        return block()
    }
}
