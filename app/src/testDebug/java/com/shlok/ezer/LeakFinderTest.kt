package com.shlok.ezer

import com.shlok.ezer.diag.EzerLog
import java.lang.management.ManagementFactory
import leakcanary.ObjectWatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import shark.AndroidReferenceMatchers

class LeakFinderTest {
    @get:Rule val folder = TemporaryFolder()
    private val images by lazy { folder.root.resolve("leaks") }
    private val objects = ObjectWatcher({ now() }, { it.run() })
    private val known = AndroidReferenceMatchers.ignoredReferencesOnly // the others ask which phone it is
    private var saved = 0

    private fun now() = System.nanoTime() / 1_000_000

    private class ClosedPage(@Suppress("unused") val memory: ByteArray = ByteArray(1000))

    private object StillHolding { var page: ClosedPage? = null }

    private fun finder() = LeakFinder(images, objects, emptyList(), known, ::now) { path ->
        saved++
        // The image of this JVM stands in for the phone's: same format.
        val bean = ManagementFactory.newPlatformMXBeanProxy(
            ManagementFactory.getPlatformMBeanServer(), "com.sun.management:type=HotSpotDiagnostic", com.sun.management.HotSpotDiagnosticMXBean::class.java,
        )
        bean.dumpHeap(path, true)
    }

    @Test fun namesWhatHoldsAClosedPageAndDeletesTheImage() {
        StillHolding.page = ClosedPage()
        objects.expectWeaklyReachable(StillHolding.page!!, "page was closed")
        try {
            finder().look()
        } finally {
            StillHolding.page = null
        }
        val line = EzerLog.recent().last { "EzerLeak" in it }
        assertTrue(line, "ClosedPage" in line && "StillHolding.page" in line)
        assertFalse(images.exists())
        assertFalse("told once", objects.hasRetainedObjects)
    }

    @Test fun aPageThatIsGoneCostsNothing() {
        objects.expectWeaklyReachable(ClosedPage(), "page was closed")
        repeat(3) { System.gc(); Thread.sleep(50) }
        finder().look()
        assertEquals(0, saved)
    }

    @Test fun aFailedLookIsNotedAndLeavesNothing() {
        StillHolding.page = ClosedPage()
        objects.expectWeaklyReachable(StillHolding.page!!, "page was closed")
        LeakFinder(images, objects, emptyList(), known, ::now) { path -> java.io.File(path).writeText("half"); throw java.io.IOException("disk full") }.look()
        StillHolding.page = null
        assertTrue(EzerLog.recent().last { "EzerLeak" in it }.contains("could not look for leaks"))
        assertFalse(images.exists())
    }
}
