package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.net.IpText
import com.shlok.ezer.core.engine.net.LocalHosts
import com.shlok.ezer.core.engine.net.UrlHost
import okhttp3.Dns
import java.net.InetAddress
import java.net.UnknownHostException

/** A page must not make Ezer fetch something from this phone or its network. Checked for the address and again for what its name leads to. */
object DownloadAddressPolicy {
    class BlockedAddress(val host: String, val address: String) :
        UnknownHostException("$host resolves to $address, a local or private network address")

    /** Null when [url] may be downloaded. */
    fun refusal(url: String): String? {
        WebUrlPolicy.checkNavigable(url)?.let { return it }
        val host = UrlHost.raw(url) ?: return "not a web address"
        return if (blockedHost(host)) "${host.trim('[', ']')} is a local or private network address" else null
    }

    fun blockedHost(host: String): Boolean {
        val name = LocalHosts.normal(host)
        val ip = IpText.parse(name)
        // Only numbers and still no address: nobody can say where a resolver would go with that.
        return LocalHosts.reachesLocal(host) && !LocalHosts.isStandIn(host) || ip?.let(::isPhoneOwn) == true || ip == null && NUMBERS.matches(name)
    }

    /** For an address a name server gave. */
    fun blockedAddress(address: InetAddress): Boolean = !LocalHosts.isPublic(address) && !LocalHosts.isStandIn(address) || isPhoneOwn(address.address)

    /** 192.0.0.0/24: a phone on an IPv6 network has these for itself. */
    private fun isPhoneOwn(ip: ByteArray) = ip.size == 4 && ip[0].toInt() == 192 - 256 && ip[1].toInt() == 0 && ip[2].toInt() == 0

    private val NUMBERS = Regex("[0-9]+(?:\\.[0-9]+)+")

    /** One blocked address is enough: a name that leads to both would be tried in turn. */
    fun guardedDns(delegate: Dns = Dns.SYSTEM): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (blockedHost(hostname)) throw BlockedAddress(hostname, hostname)
            return delegate.lookup(hostname).onEach { if (blockedAddress(it)) throw BlockedAddress(hostname, it.hostAddress ?: "a local address") }
        }
    }
}
