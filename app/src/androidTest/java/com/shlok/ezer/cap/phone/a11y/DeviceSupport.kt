package com.shlok.ezer.cap.phone.a11y

import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.cap.phone.display.AgentDisplay
import com.shlok.ezer.cap.phone.display.LazyAgentDisplay
import com.shlok.ezer.shell.IEzerShell
import com.shlok.ezer.cap.phone.shell.ShellBinding
import com.shlok.ezer.cap.phone.PhoneServices
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import com.shlok.ezer.a11y.EzerAccessibilityService

object DeviceSupport {
    const val SETTINGS = "com.android.settings"
    
    val TEST_PACKAGE: String get() = InstrumentationRegistry.getInstrumentation().context.packageName
    private var connection: ShellBinding? = null
    private val phone get() = PhoneServices.of(InstrumentationRegistry.getInstrumentation().targetContext)

    
    @Synchronized
    fun shell(): IEzerShell {
        val c = connection ?: phone.sharedShell.acquire().also {
            connection = it
            rebindAccessibility()
        }
        return awaitShell(c)
    }

    
    fun awaitShell(c: ShellBinding, timeoutMs: Long = 30_000): IEzerShell = runBlocking {
        withTimeoutOrNull(timeoutMs) { c.shell.filterNotNull().first { it.asBinder().pingBinder() } }
    } ?: error(
        "Ezer's phone helper is not running (status=${phone.shellControl.status.value}): " +
            "pair it once in Ezer (Set up phone control) with Wireless debugging on, keep Wireless debugging on, then rerun",
    )

    
    fun service(): ScreenAccessibility {
        if (ScreenAccessibility.instance.value == null) rebindAccessibility()
        return runBlocking {
            withTimeoutOrNull(10_000) { ScreenAccessibility.instance.filterNotNull().first() }
        } ?: error("Ezer accessibility service is not enabled")
    }

    class Agent(val display: AgentDisplay, val screen: AndroidScreen) {
        fun release() = display.release()
    }

    fun newAgent(): Agent {
        val shell = shell()
        val d = AgentDisplay(shell, 720, 1600, 320, InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.hardware.display.DisplayManager::class.java))
        return Agent(d, AndroidScreen(service(), shell, ready(d)))
    }

    
    fun ready(d: AgentDisplay): LazyAgentDisplay = LazyAgentDisplay(d.width, d.height) { d }.also { runBlocking { it.get() } }

    
    private fun rebindAccessibility() {
        if (ScreenAccessibility.instance.value != null) return
        val key = "enabled_accessibility_services"
        val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        val full = "$pkg/${EzerAccessibilityService::class.java.name}"
        val short = "$pkg/" + EzerAccessibilityService::class.java.name.removePrefix("$pkg.")
        val enabled = sh("settings get secure $key").trim().split(':')
        if (enabled.none { it == full || it == short }) return
        try {
            sh("settings put secure $key ${enabled.filter { it != full && it != short }.joinToString(":").ifEmpty { "\"\"" }}")
            Thread.sleep(500)
        } finally {
            sh("settings put secure $key ${enabled.joinToString(":")}")
        }
    }

    fun sh(cmd: String): String {
        // Do not suppress other accessibility services, or Ezer's service gets paused during the test
        val ua = InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val pfd = ua.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    /** Opens a test-package activity on the virtual display (by class, matching the manifest entry). */
    fun startTestActivity(displayId: Int, activity: Class<out android.app.Activity>) {
        sh("am start --display $displayId -n $TEST_PACKAGE/${activity.name}")
    }

    /**
     * Main display state: the top focused display, display 0's focused window and activity, and the top task.
     * None of these may change while the agent works on the virtual display.
     */
    fun mainScreenState(shell: IEzerShell): String {
        val topDisplay = sh("dumpsys window").lines().map { it.trim() }
            .firstOrNull { it.startsWith("mTopFocusedDisplayId=") }
        checkNotNull(topDisplay) { "mTopFocusedDisplayId not found in dumpsys window" }
        val section = sh("dumpsys window displays").substringAfter("Display: mDisplayId=0", "")
            .substringBefore("Display: mDisplayId=").lines().map { it.trim() }
        val focus = section.firstOrNull { it.startsWith("mCurrentFocus=") }
        checkNotNull(focus) { "mCurrentFocus not found for display 0" }
        val focusedApp = section.firstOrNull { it.startsWith("mFocusedApp=") }
            ?.let { Regex("u0 (\\S+)").find(it)?.groupValues?.get(1) }
        return "$topDisplay $focus focusedApp=$focusedApp topTask=${shell.topTaskId(android.view.Display.DEFAULT_DISPLAY)}"
    }

    /**
     * Call once before each device test that uses the main display or Settings: go home and close apps the test opens.
     * State left by an earlier test (an app on a subpage, still on the user display) makes later tests land elsewhere or get rejected as "user is using it".
     */
    fun resetScreens(vararg packages: String = arrayOf(SETTINGS)) {
        sh("input keyevent KEYCODE_HOME")
        for (p in packages) sh("am force-stop $p")
        Thread.sleep(500)
    }

    /**
     * Taps [x],[y] on [displayId] for the user. Skips and returns false when Ezer's own window (capsule, banner) covers the spot:
     * the tap would hit Ezer's button (the capsule's Stop cancels the task), and a real person sees the capsule and would not tap there.
     */
    fun tapAsUser(displayId: Int, x: Int, y: Int): Boolean {
        if (coveredByEzer(displayId, x, y)) return false
        sh("input -d $displayId tap $x $y")
        return true
    }

    /** Whether [x],[y] falls inside Ezer's own window. */
    fun coveredByEzer(displayId: Int, x: Int, y: Int): Boolean {
        val ezer = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        return service().windowsOn(displayId).any { w ->
            w.root?.packageName?.toString() == ezer && android.graphics.Rect().also(w::getBoundsInScreen).contains(x, y)
        }
    }

    /**
     * In [packageName]'s window on [displayId], the first row a user would tap: clickable, not a switch or input, with visible text
     * (text often sits on a child while the outer row is clickable), and not covered by Ezer's window. Returns its bounds, or null.
     * Only accepting nodes with their own text misses most list rows and leaves inputs like the search box; the row wrapping an input
     * (the Settings search bar) does not count either, since tapping it opens search and the keyboard, and back only hides the keyboard.
     */
    fun userTappable(displayId: Int, packageName: String): android.graphics.Rect? {
        val root = service().windowsOn(displayId).mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == packageName } ?: return null
        fun label(n: android.view.accessibility.AccessibilityNodeInfo, depth: Int = 0): String? =
            n.text?.toString()?.takeIf { it.isNotBlank() }
                ?: n.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                ?: if (depth < 4) (0 until n.childCount).firstNotNullOfOrNull { i -> n.getChild(i)?.let { label(it, depth + 1) } } else null
        fun hasField(n: android.view.accessibility.AccessibilityNodeInfo, depth: Int = 0): Boolean =
            n.isEditable || depth < 4 && (0 until n.childCount).any { i -> n.getChild(i)?.let { hasField(it, depth + 1) } == true }
        fun find(n: android.view.accessibility.AccessibilityNodeInfo): android.graphics.Rect? {
            if (n.isClickable && !n.isCheckable && n.isVisibleToUser && !hasField(n) && label(n) != null) {
                val r = android.graphics.Rect().also(n::getBoundsInScreen)
                if (!r.isEmpty && !coveredByEzer(displayId, r.centerX(), r.centerY())) return r
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c)?.let { return it } }
            return null
        }
        return find(root)
    }

    /** Explanation when [userTappable] finds nothing: text, flags and Ezer coverage of each clickable node in [packageName]'s window. */
    fun describeClickables(displayId: Int, packageName: String): String {
        val root = service().windowsOn(displayId).mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == packageName }
            ?: return "no $packageName window"
        val out = mutableListOf<String>()
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo) {
            if (n.isClickable) {
                val r = android.graphics.Rect().also(n::getBoundsInScreen)
                out += "${n.className?.toString()?.substringAfterLast('.')}'${n.text ?: n.contentDescription ?: ""}'${r.toShortString()}" +
                    (if (n.isCheckable) " checkable" else "") + (if (n.isEditable) " editable" else "") +
                    (if (!n.isVisibleToUser) " hidden" else "") + (if (coveredByEzer(displayId, r.centerX(), r.centerY())) " underEzer" else "")
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let(::walk)
        }
        walk(root)
        return out.joinToString("; ").ifEmpty { "none" }
    }

    /**
     * Turns the screen off (to test lock behavior). With a lock PIN set, screen off locks the phone and only a person can unlock it, so this test
     * is skipped when unattended; otherwise every later test waits for unlock. Run with `-e allowLock true` when someone can unlock.
     */
    fun sleepScreen() {
        val secure = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure
        org.junit.Assume.assumeTrue(
            "locking a phone with a screen lock needs a person to unlock it; rerun with -e allowLock true",
            !secure || InstrumentationRegistry.getArguments().getString("allowLock") == "true",
        )
        sh("input keyevent KEYCODE_SLEEP")
    }

    fun <T : Any> pollUntil(timeoutMs: Long, block: () -> T?): T? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            block()?.let { return it }
            Thread.sleep(100)
        }
        return block()
    }
}
