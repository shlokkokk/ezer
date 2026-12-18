package com.shlok.ezer.cap.phone.a11y

import android.accessibilityservice.AccessibilityServiceInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.core.screen.uistate.ScreenJson
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiTreeJson
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LongClickableRowDeviceTest {
    @Test fun longClickableRowsStayInTheElementTable() = runBlocking<Unit> {
        val instr = InstrumentationRegistry.getInstrumentation()
        val automation = instr.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val pkg = instr.context.packageName
        val out = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("am start -W -n $pkg/${LongClickableRowActivity::class.java.name}"),
        ).use { it.readBytes().toString(Charsets.UTF_8) }
        check("Status: ok" in out) { out }
        val metrics = instr.targetContext.resources.displayMetrics
        val read = withTimeout(15_000) {
            var result: ScreenRead? = null
            while (result == null) {
                val windows = automation.windows.filter { it.root?.packageName?.toString() == pkg }
                val candidate = ScreenReader.read(windows, metrics.widthPixels, metrics.heightPixels)
                if (candidate.entries.count { it.element.name == "First row" || it.element.name == "Second row" } == 2) result = candidate else delay(200)
            }
            result
        }
        val snap = ScreenSnapshot("t", pkg, read.entries.map { it.element }, metrics.widthPixels, metrics.heightPixels, windows = read.windows)

        val tableRefs = ScreenJson.elements(snap, 1000).first.map { it.jsonObject["ref"]!!.jsonPrimitive.content }.toSet()
        val treeRefs = mutableListOf<String>()
        fun walk(n: UiTreeNode) {
            n.ref?.let(treeRefs::add)
            n.children.forEach(::walk)
        }
        read.windows.forEach { w -> w.nodes.forEach(::walk) }
        assertTrue("tree refs: $treeRefs", treeRefs.size >= 4)
        assertEquals("Every node with a ref in the tree needs a row in the element table", emptySet<String>(), treeRefs.toSet() - tableRefs)
        assertTrue(UiTreeJson.windows(snap).toString().contains("\"longClickable\":true"))
    }
}
