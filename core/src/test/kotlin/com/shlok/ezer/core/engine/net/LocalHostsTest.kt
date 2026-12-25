package com.shlok.ezer.core.engine.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class LocalHostsTest {
    @Test fun rangesEndExactlyWhereTheyShould() {
        listOf(
            "127.0.0.0", "127.255.255.255", "10.0.0.0", "10.255.255.255", "172.16.0.0", "172.31.255.255", "192.168.0.0", "192.168.255.255",
            "169.254.0.0", "169.254.255.255", "fc00::1", "fdff::1", "fe80::1", "febf::1", "fe80::1%wlan0", "[::1]", "0:0:0:0:0:0:0:1",
            "::ffff:127.0.0.1", "localhost", "a.localhost", "NAS.local.", " 10.0.0.1 ",
        ).forEach { assertTrue(it, LocalHosts.isLocal(it)) }
        listOf(
            "126.255.255.255", "128.0.0.0", "9.255.255.255", "11.0.0.0", "172.15.255.255", "172.32.0.0", "192.167.255.255", "192.169.0.0",
            "169.253.255.255", "169.255.0.0", "fbff::1", "fe00::1", "fe7f::1", "fec0::1", "", "local", "10.0.0", "10.0.0.256", "1.2.3.4.5",
            "localhost.example.com", "::ffff:8.8.8.8", "100.64.0.1",
        ).forEach { assertFalse(it, LocalHosts.isLocal(it)) }
    }

    @Test fun meshAddressesArePrivateButNotLocal() {
        listOf("100.64.0.0", "100.127.255.255", "::ffff:100.64.0.1", "10.0.0.1").forEach { assertTrue(it, LocalHosts.isPrivateOrMesh(it)) }
        listOf("100.63.255.255", "100.128.0.0", "nas", "box.lan").forEach { assertFalse(it, LocalHosts.isPrivateOrMesh(it)) }
    }

    @Test fun unusualSpellingsGiveNoExtraRights() {
        listOf(
            "127.1", "0x7f.0.0.1", "2130706433", "0.0.0.0", "::", "10.1", "010.0.0.1", "0177.0.0.1", "::ffff:7f00:1", "::0001",
            "64:ff9b::7f00:1", "2002:7f00:1::", "nas", "box.lan", "localhost.localdomain",
        ).forEach {
            assertFalse(it, LocalHosts.isLocal(it))
            assertFalse(it, LocalHosts.isPrivateOrMesh(it))
        }
    }

    @Test fun blockingKnowsEverySpellingOfALocalAddress() {
        listOf(
            "127.0.0.1", "127.1", "2130706433", "0x7f.0.0.1", "0x7f000001", "0177.0.0.1", "0.0.0.0", "0", "0x", "10.1", "010.0.0.1", "192.168.257",
            "::", "[::]", "::0001", "::ffff:7f00:1", "::ffff:c0a8:101", "::127.0.0.1", "64:ff9b::192.168.1.1", "2002:7f00:1::", "fec0::1",
            "fe80::1%wlan0", "100.64.0.1", "localhost.localdomain", "nas", "box.lan", "svc.internal", "x.local", "a.localhost", "127.0.0.1.", "255.255.255.255",
        ).forEach { assertTrue(it, LocalHosts.reachesLocal(it)) }
        listOf(
            "example.com", "8.8.8.8", "8.8", "0x08080808.example.com", "2001:db8::1", "::ffff:808:808", "64:ff9b::808:808", "2002:808:808::",
            "1.2.3.4.5", "0xzz.1", "", "127.0.0.1.example.com", "198.18.0.5",
        ).forEach { assertFalse(it, LocalHosts.reachesLocal(it)) }
        assertFalse(LocalHosts.isPublic(InetAddress.getByName("192.168.1.1")))
        assertTrue(LocalHosts.isPublic(InetAddress.getByName("203.0.113.7")))
    }

    @Test fun theLanGoesPastTheProxyAndTheOutsideDoesNot() {
        listOf("nas", "my_nas", "box.lan", "a.home.arpa", "a.internal", "100.100.1.1", "127.1", "0x7f.1", "localhost").forEach { assertTrue(it, LocalHosts.bypassesProxy(it)) }
        listOf("8.8.8.8", "134744072", "8.8", "0x08080808", "2001:db8::1", "example.com").forEach { assertFalse(it, LocalHosts.bypassesProxy(it)) }
        assertFalse("8.0.0.1 for some resolvers", LocalHosts.bypassesProxy("010.0.0.1"))
    }

    @Test fun theListsForOtherProgramsSayTheSameAsTheRule() {
        val samples = mapOf(
            "127.0.0.0/8" to "127.9.9.9", "10.0.0.0/8" to "10.9.9.9", "172.16.0.0/12" to "172.20.1.1", "192.168.0.0/16" to "192.168.7.7",
            "169.254.0.0/16" to "169.254.7.7", "100.64.0.0/10" to "100.70.1.1", "fc00::/7" to "fd00::9", "fe80::/10" to "fe80::9",
        )
        (LocalHosts.BYPASS_RULES + LocalHosts.NO_PROXY.split(',')).forEach { rule ->
            assertTrue(rule, LocalHosts.bypassesProxy(samples[rule] ?: rule.removePrefix("*").let { if (it.startsWith(".")) "a$it" else it }))
        }
        assertEquals(14, LocalHosts.BYPASS_RULES.size)
    }

    @Test fun onlyPlainHttpToTheOutsideIsFlagged() {
        listOf("http://example.com/v1", "http://127.1/v1", "http://[::ffff:8.8.8.8]/").forEach { assertTrue(it, LocalHosts.unencryptedRemote(it)) }
        listOf("https://example.com", "http://192.168.1.2:1/", "http://nas.local", "example.com", "").forEach { assertFalse(it, LocalHosts.unencryptedRemote(it)) }
    }
}
