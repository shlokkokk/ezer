package com.shlok.ezer.core.engine.net

import com.shlok.ezer.core.net.ProxyFailure
import okhttp3.Authenticator
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The user's proxy for every client made here. [source] gives the setting as text and is asked again for each request.
 * When a proxy is set, a request to the outside takes it or fails. It never goes direct instead.
 */
class NetProxy(private val source: () -> String) {
    private class Read(val text: String, val proxy: ProxyAddress?)

    @Volatile private var lastRead = Read("", null)
    private val pools = WeakHashMap<ConnectionPool, AtomicBoolean>()

    /** Null means direct. Also null when the setting is [unreadable], so ask that too before going around this class. */
    fun current(): ProxyAddress? = setting()?.proxy?.takeIf { it.forApp }

    /** There is a setting, but it cannot be read. Requests to the outside fail until that is fixed. */
    val unreadable: Boolean get() = setting().let { it == null || (it.proxy == null && it.text.isNotBlank()) }

    fun proxyFor(host: String): ProxyAddress? = if (LocalHosts.bypassesProxy(host)) null else current()

    private fun setting(): Read? {
        val text = runCatching(source).getOrNull() ?: return null
        lastRead.let { if (it.text == text) return it }
        return Read(text, ProxyAddress.parse(text)).also { lastRead = it }
    }

    /** True when requests to [host] have to take a proxy, or have to fail. */
    internal fun mustNotGoDirect(host: String): Boolean =
        !LocalHosts.bypassesProxy(host) && (current() != null || unreadable)

    private val guard = DirectGuard(this)

    val selector: ProxySelector = Selector()

    private inner class Selector : ProxySelector() {
        val owner get() = this@NetProxy

        override fun select(uri: URI?): List<Proxy> {
            val host = uri?.host ?: uri?.let { UrlHost.raw(it.toString()) } ?: return listOf(Proxy.NO_PROXY)
            return listOf(proxyOf(host))
        }

        override fun connectFailed(uri: URI?, address: SocketAddress?, error: IOException?) = Unit
    }

    /** For an unreadable setting a proxy that no request can reach: OkHttp must not see an exception here. */
    private fun proxyOf(host: String): Proxy {
        proxyFor(host)?.let { return guard.offered(it).javaProxy() }
        return if (mustNotGoDirect(host)) DEAD_END else Proxy.NO_PROXY
    }

    val authenticator: Authenticator = Authenticator { route, response ->
        val address = current()
        val asked = response.challenges()
        when {
            address == null || address.socks || !address.hasCredentials -> null
            route == null || route.proxy != address.javaProxy() -> null
            response.request.header(LOGIN) != null -> null
            asked.isNotEmpty() && asked.none { it.scheme.equals("Basic", true) || it.scheme.equals("OkHttp-Preemptive", true) } -> null
            else -> response.request.newBuilder().header(LOGIN, basic(address)).build()
        }
    }

    private fun basic(address: ProxyAddress): String {
        val latin = Charsets.ISO_8859_1.newEncoder()
        val fits = latin.canEncode(address.user) && latin.canEncode(address.password)
        return Credentials.basic(address.user, address.password, if (fits) Charsets.ISO_8859_1 else Charsets.UTF_8)
    }

    val socksAuthenticator: java.net.Authenticator = object : java.net.Authenticator() {
        override fun getPasswordAuthentication(): PasswordAuthentication? =
            socksCredentials(requestingProtocol, requestingHost, requestingPort)
    }

    /** The login goes to the SOCKS proxy itself and to nobody else who asks. */
    internal fun socksCredentials(protocol: String?, host: String?, port: Int): PasswordAuthentication? {
        val address = current() ?: return null
        if (protocol?.startsWith("SOCKS", ignoreCase = true) != true) return null
        if (!address.socks || !address.hasCredentials || !address.isAt(host, port)) return null
        return PasswordAuthentication(address.user, address.password.toCharArray())
    }

    /** Java has one place per process for SOCKS logins. */
    fun installSocksAuth() = java.net.Authenticator.setDefault(socksAuthenticator)

    fun client(builder: OkHttpClient.Builder = OkHttpClient.Builder()): OkHttpClient {
        val given = builder.build()
        val stale = synchronized(pools) { pools.getOrPut(given.connectionPool) { AtomicBoolean() } }
        builder.proxySelector(selector).proxyAuthenticator(authenticator)
        if (builder.interceptors().none { it is PathCheck && it.net === this }) {
            val check = PathCheck(this, given.connectionPool, stale)
            builder.dns(guard.names(given.dns)).addInterceptor(check).addNetworkInterceptor(check).addNetworkInterceptor(KeyRedirects)
            guard.sockets(given.socketFactory)?.let(builder::socketFactory)
        }
        return builder.build()
    }

    /** Call it after the setting changed. Requests on their way are not cut. */
    fun changed() {
        val all = synchronized(pools) { pools.entries.map { it.key to it.value } }
        for ((pool, stale) in all) {
            stale.set(true)
            pool.evictAll()
        }
    }

    internal fun expects(url: HttpUrl): Proxy = proxyOf(url.host)

    companion object {
        private const val LOGIN = "Proxy-Authorization"
        private const val MAX_CAUSES = 5
        private val DEAD_END = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(DirectGuard.DEAD_END_HOST, 1))

        /** Whose client this is. Null for a client from elsewhere. */
        fun of(http: OkHttpClient): NetProxy? = (http.proxySelector as? Selector)?.owner

        /** What was wrong with the proxy, or null when it is not to blame. */
        fun failure(http: OkHttpClient, url: HttpUrl, e: IOException): ProxyFailure? {
            val net = of(http) ?: return null
            if (!net.mustNotGoDirect(url.host)) return null
            // After a redirect into the LAN the dead host is that one, not the proxy.
            val target = (e as? ConnectException)?.message?.let { CONNECT_TARGET.find(it) }
            val port = target?.groupValues?.get(1)?.toIntOrNull()
            if (port != null && net.current()?.let { it.port != port } == true) return null
            return classify(e)
        }

        @Volatile var sharedSource: () -> String = { "" }
        val shared: NetProxy = NetProxy { sharedSource() }

        private val CONNECT_TARGET = Regex("""^Failed to connect to \S*:(\d+)$""")

        fun classify(e: IOException): ProxyFailure? {
            val causes = generateSequence<Throwable>(e) { it.cause }.take(MAX_CAUSES + 1).toList()
            return when {
                causes.any(::refusedLogin) -> ProxyFailure.AuthFailed
                causes.any(::notUsable) -> ProxyFailure.Unreachable
                else -> null
            }
        }

        private fun refusedLogin(e: Throwable): Boolean {
            val text = e.message.orEmpty()
            return text.contains("authenticate with proxy", true) || (text.contains("SOCKS", true) && text.contains("auth", true))
        }

        private fun notUsable(e: Throwable): Boolean {
            val text = e.message.orEmpty()
            return text.contains("for CONNECT", true) || text.contains("SOCKS", true) ||
                e is ConnectException || e is NoRouteToHostException || e is UnknownHostException ||
                e is ProxySettingUnreadable || (e is SocketTimeoutException && text.contains("connect", true))
        }
    }
}

/** The proxy setting exists but cannot be read. Going direct instead would show the user's own address to everybody. */
internal class ProxySettingUnreadable : IOException("The saved network proxy cannot be read")
