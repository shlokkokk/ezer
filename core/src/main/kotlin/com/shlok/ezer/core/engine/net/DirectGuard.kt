package com.shlok.ezer.core.engine.net

import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory

/**
 * Stops what OkHttp would send direct on its own although a proxy is set. It does not ask the proxy selector for hosts that
 * Java's URI cannot read, such as `my_host.example.com` or `134744072`. Names stop here before the lookup, numbers before the connection.
 */
internal class DirectGuard(private val net: NetProxy) {
    /** Proxies given to a request. They stay reachable for it when the setting changes at that moment. */
    private val offered = ConcurrentHashMap.newKeySet<String>()

    fun offered(proxy: ProxyAddress): ProxyAddress = proxy.also { offered += LocalHosts.normal(it.host) }

    private fun check(host: String) {
        val name = LocalHosts.normal(host)
        if (name == DEAD_END_HOST) throw ProxySettingUnreadable()
        if (name !in offered && net.mustNotGoDirect(name)) throw IOException("$host cannot be opened through the network proxy")
    }

    fun names(inner: Dns): Dns = Names(inner)

    private inner class Names(private val inner: Dns) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            check(hostname)
            return inner.lookup(hostname)
        }
    }

    /** Null when the caller brought sockets of its own, which then have to keep the rule themselves. */
    fun sockets(given: SocketFactory): SocketFactory? = if (given === SocketFactory.getDefault()) Sockets() else null

    private inner class Sockets : SocketFactory() {
        override fun createSocket(): Socket = GuardedSocket()
        override fun createSocket(host: String, port: Int): Socket = connected(InetSocketAddress(host, port), null)
        override fun createSocket(host: InetAddress, port: Int): Socket = connected(InetSocketAddress(host, port), null)
        override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            connected(InetSocketAddress(host, port), InetSocketAddress(localHost, localPort))
        override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            connected(InetSocketAddress(host, port), InetSocketAddress(localHost, localPort))

        private fun connected(to: SocketAddress, from: SocketAddress?) = GuardedSocket().apply {
            from?.let(::bind)
            connect(to)
        }
    }

    private inner class GuardedSocket : Socket() {
        override fun connect(endpoint: SocketAddress?) = connect(endpoint, 0)

        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            // A host text with letters came through the lookup above. Only a bare number did not.
            (endpoint as? InetSocketAddress)?.hostString?.takeIf { IpText.parse(LocalHosts.normal(it)) != null }?.let(::check)
            super.connect(endpoint, timeout)
        }
    }

    companion object {
        const val DEAD_END_HOST = "proxy-setting-unreadable.invalid"
    }
}

/** An open connection must not carry a request over a path that the setting no longer allows. */
internal class PathCheck(val net: NetProxy, private val pool: ConnectionPool, private val stale: AtomicBoolean) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val connection = chain.connection()
        if (connection == null) dropOldConnections()
        else if (connection.route().proxy != net.expects(chain.request().url)) {
            // Others may still use a shared HTTP/2 connection.
            if (connection.protocol() == Protocol.HTTP_1_1) connection.socket().close()
            throw IOException("The network proxy setting changed during this request, try again")
        }
        return chain.proceed(chain.request())
    }

    /** Connections that were busy when the setting changed come back to the pool later. */
    private fun dropOldConnections() {
        if (!stale.get()) return
        pool.evictAll()
        if (pool.connectionCount() == 0) stale.set(false)
    }
}
