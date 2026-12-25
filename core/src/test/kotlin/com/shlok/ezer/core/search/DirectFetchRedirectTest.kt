package com.shlok.ezer.core.search

import com.shlok.ezer.core.net.NetProxy
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

class DirectFetchRedirectTest {
    private lateinit var web: MockWebServer
    private lateinit var lan: MockWebServer

    @Before fun setUp() {
        web = MockWebServer().also { it.start() }
        lan = MockWebServer().also { it.start() }
    }

    @After fun tearDown() {
        web.shutdown()
        lan.shutdown()
    }

    /** [web] stands for the whole public internet, everything else is reached as it is. */
    private fun client(names: Map<String, String> = emptyMap()) = OkHttpClient.Builder()
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = when {
                hostname in names -> listOf(InetAddress.getByName(names[hostname]))
                hostname.endsWith(".example.test") -> listOf(InetAddress.getByName(PUBLIC))
                else -> Dns.SYSTEM.lookup(hostname)
            }
        })
        .socketFactory(object : SocketFactory() {
            override fun createSocket(): Socket = object : Socket() {
                override fun connect(endpoint: SocketAddress, timeout: Int) {
                    val to = endpoint as InetSocketAddress
                    super.connect(if (to.address.hostAddress == PUBLIC) InetSocketAddress(InetAddress.getLoopbackAddress(), web.port) else to, timeout)
                }
            }
            override fun createSocket(host: String, port: Int) = throw UnsupportedOperationException()
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int) = throw UnsupportedOperationException()
            override fun createSocket(host: InetAddress, port: Int) = throw UnsupportedOperationException()
            override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress, localPort: Int) = throw UnsupportedOperationException()
        }).build()

    private fun redirect(to: String) = MockResponse().setResponseCode(302).setHeader("Location", to)
    private fun page(text: String) = MockResponse().setHeader("Content-Type", "text/plain").setBody(text)

    private fun assertRefused(result: WebFetchResult) {
        assertEquals("$result", "local_redirect", (result as? WebFetchResult.Failure)?.code)
        assertEquals(0, lan.requestCount)
    }

    @Test fun aPublicPageCannotSendTheReaderToTheLocalNetwork() = runBlocking {
        for (host in listOf("127.0.0.1", "localhost", "127.1", "0.0.0.0", "[::1]", "[::ffff:7f00:1]", "2130706433", "0x7f.1")) {
            web.enqueue(redirect("http://$host:${lan.port}/admin"))
            assertRefused(DirectFetch(client()).fetch("http://news.example.test/"))
        }
    }

    @Test fun theLastOfSeveralRedirectsIsCheckedToo() = runBlocking {
        web.enqueue(redirect("http://more.example.test/"))
        web.enqueue(redirect("http://127.0.0.1:${lan.port}/admin"))
        assertRefused(DirectFetch(client()).fetch("http://news.example.test/"))
        assertEquals(2, web.requestCount)
    }

    @Test fun aNameThatLeadsToALocalAddressIsRefusedAfterARedirect() = runBlocking {
        web.enqueue(redirect("http://trap.example.test:${lan.port}/admin"))
        assertRefused(DirectFetch(client(mapOf("trap.example.test" to "127.0.0.1"))).fetch("http://news.example.test/"))
    }

    @Test fun aPageReadThroughTheProxyCannotDoItEither() = runBlocking {
        val net = NetProxy { "http://127.0.0.1:${web.port}" }
        web.enqueue(redirect("http://127.0.0.1:${lan.port}/admin"))
        assertRefused(DirectFetch(net.client()).fetch("http://news.example.test/"))
    }

    @Test fun publicRedirectsStillWork() = runBlocking {
        web.enqueue(redirect("http://more.example.test/"))
        web.enqueue(page("moved"))
        val result = DirectFetch(client()).fetch("http://news.example.test/") as WebFetchResult.Success
        assertEquals("moved", result.page.text)
        assertEquals("http://more.example.test/", result.page.finalUrl)
    }

    @Test fun aLocalPageNamedDirectlyStillWorksWithItsRedirects() = runBlocking {
        val url = "http://127.0.0.1:${lan.port}/"
        lan.enqueue(page("status"))
        assertEquals("status", (DirectFetch(client()).fetch(url) as WebFetchResult.Success).page.text)
        lan.enqueue(redirect("http://localhost:${lan.port}/login"))
        lan.enqueue(page("login"))
        assertEquals("login", (DirectFetch(client()).fetch(url) as WebFetchResult.Success).page.text)
        lan.enqueue(redirect("http://localhost:${lan.port}/login"))
        lan.enqueue(page("by name"))
        val named = DirectFetch(client(mapOf("home.example.test" to "127.0.0.1"))).fetch("http://home.example.test:${lan.port}/")
        assertEquals("by name", (named as WebFetchResult.Success).page.text)
    }

    private companion object {
        const val PUBLIC = "203.0.113.7"
    }
}
