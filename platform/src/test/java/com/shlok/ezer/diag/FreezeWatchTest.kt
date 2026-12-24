package com.shlok.ezer.diag

import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FreezeWatchTest {
    private val lines = LinkedBlockingQueue<String>()

    @Before fun setUp() {
        EzerLog.clearForTest()
        EzerLog.logcat = { _, _, msg, _ -> lines += msg }
    }

    @After fun tearDown() = EzerLog.clearForTest()

    private fun watch(limitMs: Long = 20, ignore: Boolean = false, post: (Runnable) -> Unit) =
        FreezeWatch(limitMs, post, { arrayOf(StackTraceElement("Slow", "work", "Slow.kt", 7)) }, { ignore })

    @Test fun aFreezeIsNotedOnceWithItsPlaceAndItsEnd() {
        val held = LinkedBlockingQueue<Runnable>()
        val watch = watch { held += it }
        watch.start()
        val first = lines.poll(5, TimeUnit.SECONDS).orEmpty()
        assertTrue(first, first.startsWith("the screen stands still") && "Slow.work(Slow.kt:7)" in first)
        Thread.sleep(100)
        assertTrue("noted once", lines.isEmpty())
        held.take().run()
        assertTrue(lines.poll(5, TimeUnit.SECONDS).orEmpty().startsWith("the screen moves again after"))
        watch.stop()
    }

    @Test fun aScreenThatAnswersIsNotNoted() {
        val asked = CountDownLatch(5)
        val watch = watch { asked.countDown(); it.run() }
        watch.start()
        assertTrue(asked.await(5, TimeUnit.SECONDS))
        watch.stop()
        assertTrue(lines.isEmpty())
    }

    @Test fun stoppingEndsTheThreadAlsoDuringAFreeze() {
        val before = watchers()
        val watch = watch(ignore = true) { }
        watch.start()
        watch.start()
        val threads = watchers() - before
        assertEquals("a second start does nothing", 1, threads.size)
        watch.stop()
        threads.forEach { it.join(5_000) }
        assertTrue(threads.none { it.isAlive })
        assertTrue(lines.isEmpty())
    }

    private fun watchers() = Thread.getAllStackTraces().keys.filter { it.name == "ezer-freeze-watch" }.toSet()
}
