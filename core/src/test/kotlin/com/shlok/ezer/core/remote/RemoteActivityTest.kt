package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.mcp.McpEndpoint
import com.shlok.ezer.core.mcp.FakeRemoteTasks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.net.InetAddress

class RemoteActivityTest {
    private var now = 0L
    private val endpoints = RemoteEndpoints(FakeRemoteTasks(), "test", clock = { now }, protocol = McpEndpoint)

    private fun mcp(req: HttpRequest) = endpoints.handle(req).status

    private fun fromNetwork(address: String, body: String = PING) =
        HttpRequest("POST", "/mcp", HEADERS, body.toByteArray(), InetAddress.getByName(address)).ownedBy("owner-a")

    private fun fromUsb(body: String = PING) =
        HttpRequest("POST", "/mcp", HEADERS, body.toByteArray(), InetAddress.getLoopbackAddress()).ownedBy(RemoteOwnership.USB)

    
    private fun fromRelay(caller: String, body: String = PING) = HttpRequest("POST", "/mcp", HEADERS, body.toByteArray(),
        InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0)), source = "relay|$caller").ownedBy("owner-a")

    private fun fromRelayApi(caller: String, client: String? = null) = HttpRequest("GET", "/api/v1",
        client?.let { mapOf("x-ezer-client" to it) } ?: emptyMap(), ByteArray(0),
        InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0)), source = "relay|$caller").ownedBy("owner-a")

    @Test fun distinctRelayCallersAreCountedSeparately() {
        assertEquals(200, mcp(fromRelay("203.0.113.5")))
        assertEquals(200, mcp(fromRelay("198.51.100.7")))
        assertEquals(200, mcp(fromRelay("2001:db8:1:2::/64")))
        assertEquals(3, endpoints.activity.value.recentClients)
        assertNotNull(endpoints.activity.value.lastRequestAtMs)
    }

    @Test fun repeatedRequestsFromOneRelayCallerStayOneClient() {
        repeat(4) { assertEquals(200, mcp(fromRelay("203.0.113.5"))) }
        assertEquals(200, mcp(fromRelay("203.0.113.5", TOOLS_LIST)))
        assertEquals(1, endpoints.activity.value.recentClients)
        assertEquals(200, mcp(fromRelay("198.51.100.7")))
        assertEquals(2, endpoints.activity.value.recentClients)
    }

    @Test fun relayCallersWithoutAForwardedAddressStillCountAsOneClient() {
        assertEquals(200, mcp(fromRelay("")))
        assertEquals(200, mcp(fromRelay("")))
        assertEquals(1, endpoints.activity.value.recentClients)
    }

    @Test fun relayTaskApiRequestsUseTheSameCallerIdentity() {
        assertEquals(200, endpoints.handle(fromRelayApi("203.0.113.5")).status)
        assertEquals(200, endpoints.handle(fromRelayApi("198.51.100.7", client = "cli")).status)
        assertEquals(200, mcp(fromRelay("203.0.113.5")))
        assertEquals(2, endpoints.activity.value.recentClients)
    }

    @Test fun namedRelayClientAndUnnamedRequestShareOneEntry() {
        assertEquals(200, mcp(fromRelay("203.0.113.5", INITIALIZE)))
        assertEquals(200, mcp(fromRelay("203.0.113.5")))
        assertEquals(1, endpoints.activity.value.recentClients)
    }

    @Test fun networkAndUsbClientsAreCountedAsBefore() {
        assertEquals(200, mcp(fromNetwork("192.168.1.20")))
        assertEquals(200, mcp(fromNetwork("192.168.1.21")))
        assertEquals(2, endpoints.activity.value.recentClients)
        assertEquals(200, mcp(fromNetwork("192.168.1.20", TOOLS_LIST)))
        assertEquals(2, endpoints.activity.value.recentClients)
        assertEquals(200, mcp(fromUsb()))
        assertEquals(3, endpoints.activity.value.recentClients)
    }

    @Test fun staleClientsFallOutAndRelayCallersDoNotEvictLocalOnes() {
        now = 1_000L
        assertEquals(200, mcp(fromNetwork("192.168.1.20")))
        now = 2_000L
        assertEquals(200, mcp(fromRelay("203.0.113.5")))
        assertEquals(2, endpoints.activity.value.recentClients)
        now = 2_000L + RemoteHost.RECENT_MS + 1
        assertEquals(200, mcp(fromRelay("198.51.100.7")))
        assertEquals(1, endpoints.activity.value.recentClients)
    }

    private companion object {
        val HEADERS = mapOf("content-type" to "application/json")
        const val PING = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""
        const val TOOLS_LIST = """{"jsonrpc":"2.0","id":2,"method":"tools/list"}"""
        const val INITIALIZE = """{"jsonrpc":"2.0","id":3,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"desk","version":"1"}}}"""
    }
}
