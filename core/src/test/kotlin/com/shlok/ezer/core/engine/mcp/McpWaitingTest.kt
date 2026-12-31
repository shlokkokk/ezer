package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.ConnectionWatch
import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.RemoteOAuth
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class McpWaitingTest {
    private val waitingNow = CountDownLatch(1)
    private val undone = AtomicInteger()
    private val desk = NotingDesk().apply {
        answer = { try { waitingNow.countDown(); awaitCancellation() } finally { undone.incrementAndGet() } }
    }
    private val server = McpServer()
    private val client = Client(server, desk, agent = "a")

    private fun start(c: Client = client, id: String = "7", watch: ConnectionWatch? = null, args: String = """{"conversation":"c1"}""", tool: String = "ezer_read") =
        CompletableFuture.supplyAsync({ c.tool(tool, args, id, watch) }, { Thread(it).apply { isDaemon = true }.start() })
    private fun <T> CompletableFuture<T>.soon() = get(5, TimeUnit.SECONDS)
    private fun cancel(c: Client, id: String, reason: String = "stop") =
        assertEquals(202, c.post("""{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":$id,"reason":"$reason"}}""").status)
    private fun started() = assertTrue(waitingNow.await(5, TimeUnit.SECONDS))
    private fun until(what: () -> Boolean) { repeat(250) { if (what()) return; Thread.sleep(20) }; throw AssertionError("did not happen") }

    @Test fun aHangUpEndsEveryKindOfCallAndTheDeskIsToldOnce() {
        for ((tool, args) in listOf("ezer_send" to """{"text":"a"}""", "ezer_read" to """{"conversation":"c"}""", "ezer_take_over" to "{}", "ezer_take_over" to """{"conversation":"c","done":"d"}""")) {
            undone.set(0); desk.gaveUp.clear()
            val watch = ConnectionWatch { w -> thread { Thread.sleep(50); w.markGone() } }
            assertTrue(start(args = args, tool = tool, watch = watch).soon().isError)
            assertEquals(1, undone.get())
            assertEquals("mcp", desk.gaveUp.single().first)
            assertTrue(desk.gaveUp.single().second in 30..4_000)
        }
        assertEquals(0, desk.waited.size)
    }

    @Test fun workThatIgnoresItsCancellationDoesNotKeepTheThread() {
        val free = CountDownLatch(1)
        desk.answer = { free.await(); ExternalDesk.Reply("c1", "late", "k") }
        val watch = ConnectionWatch { it.markGone() }
        assertTrue(start(watch = watch).soon().isError)
        free.countDown()
    }

    @Test fun aFinishedCallTellsHowLongTheClientWaited() {
        desk.answer = { delay(80); ExternalDesk.Reply("c1", "x", "k") }
        val watch = ConnectionWatch {}
        assertFalse(start(watch = watch).soon().isError)
        assertTrue(desk.waited.single().second >= 60)
        assertEquals(0, desk.gaveUp.size)
        desk.answer = { throw ExternalDesk.Refused("no") }
        start().soon()
        assertEquals("A refusal is not a wait", 1, desk.waited.size)
    }

    @Test fun anAnswerThatIsReadyWinsOverAHangUp() {
        desk.answer = { ExternalDesk.Reply("c1", "ready", "k") }
        repeat(200) { assertTrue(client.tool("ezer_read", """{"conversation":"c1"}""", watch = ConnectionWatch {}).said.startsWith("ready")) }
    }

    @Test fun theRelayInterruptsAndTheDeskCallReallyEnds() {
        var marked = false
        var answer: Answered? = null
        val t = thread(isDaemon = true) { answer = client.tool("ezer_take_over"); marked = Thread.currentThread().isInterrupted }
        started(); Thread.sleep(30)
        t.interrupt(); t.join(5_000)
        assertFalse(t.isAlive)
        until { undone.get() == 1 }
        assertTrue(answer!!.isError)
        assertTrue("The relay needs to see that it was interrupted", marked)
        assertEquals(1, desk.gaveUp.size)
    }

    @Test fun aCancelMessageEndsExactlyItsCall() {
        val call = start(); started()
        cancel(client, "8"); cancel(client, "\"7\""); cancel(client, "null"); cancel(client, "{}")
        cancel(Client(server, desk, agent = "b"), "7"); cancel(Client(server, desk, agent = "a", address = "10.0.0.2"), "7")
        cancel(Client(server, desk, agent = "a", grant = "t1"), "7"); cancel(Client(server, desk, agent = "a", owner = "usb"), "7")
        client.post("""{"jsonrpc":"2.0","method":"notifications/cancelled"}"""); client.post("""{"jsonrpc":"2.0","method":"notifications/other","params":{"requestId":7}}""")
        Thread.sleep(100)
        assertFalse(call.isDone)
        cancel(client, "7")
        assertTrue("cancelled" in call.soon().said)
        assertEquals(1, undone.get())
        cancel(client, "7")
    }

    @Test fun twoWindowsWithTheSameIdAreBothLeftAlone() {
        val both = listOf(start(), start())
        until { desk.calls.size == 2 }
        cancel(client, "7"); Thread.sleep(150)
        assertTrue(both.none { it.isDone })
        val other = start(id = "\"7\""); until { desk.calls.size == 3 }
        cancel(client, "\"7\""); other.soon()
        assertTrue(both.none { it.isDone })
    }

    @Test fun signedInClientsCancelOnlyTheirOwnConnection() {
        fun web(address: String, id: String = "i") = Client(server, desk, address, "a", oauth = RemoteOAuth.ClientRef(id, "Web"))
        val call = start(web("relay|1.1.1.1")); started()
        cancel(web("relay|1.1.1.1", "j"), "7"); cancel(web("relay|2.2.2.2"), "7"); Thread.sleep(100)
        assertFalse(call.isDone)
        cancel(web("relay|1.1.1.1"), "7")
        call.soon()
    }

    @Test fun manyCallsAtOnceKeepTheirAnswersApart() {
        desk.answer = { call -> delay(100); ExternalDesk.Reply("c1", call, "k") }
        val calls = (1..32).map { n -> n to start(id = "$n", args = """{"text":"m$n"}""", tool = "ezer_send") }
        for ((n, c) in calls) { val r = c.soon(); assertTrue("send|m$n|" in r.said); assertTrue(r.text.contains("\"id\":$n,")) }
    }

    @Test fun aDeskThatCannotNoteTheWaitStillAnswers() {
        val broken = object : ExternalDesk by desk { override fun waited(caller: ExternalDesk.Caller, ms: Long) = error("disk full") }
        desk.answer = { ExternalDesk.Reply("c1", "ok", "k") }
        assertFalse(Client(server, broken).tool("ezer_read", """{"conversation":"c"}""").isError)
    }
}
