package app.pervio.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class LocalNetworkTest {
    private fun local(a: String) = LocalNetwork.isLocal(InetAddress.getByName(a))

    /** An address by its four numbers. The edges of the ranges are written this way: they are numbers to test with, nobody's address. */
    private fun v4(a: Int, b: Int, c: Int, d: Int): InetAddress = InetAddress.getByAddress(byteArrayOf(a.toByte(), b.toByte(), c.toByte(), d.toByte()))

    @Test fun theRangesAndroidNames() {
        for (a in listOf("10.0.0.1", "10.0.2.2", "10.255.255.254", "172.16.0.1", "172.31.255.1", "192.168.1.20", "169.254.3.4")) {
            assertTrue("$a is on the local network", local(a))
        }
        // carrier-grade NAT, 100.64/10: its first, one in the middle, its last
        for (a in listOf(v4(100, 64, 0, 1), v4(100, 100, 100, 100), v4(100, 127, 255, 254))) {
            assertTrue("${a.hostAddress} is on the local network", LocalNetwork.isLocal(a))
        }
    }

    @Test fun whatLiesJustOutsideThem() {
        for (a in listOf(v4(9, 255, 255, 255), v4(11, 0, 0, 1), v4(172, 15, 255, 255), v4(172, 32, 0, 1), v4(192, 167, 1, 1), v4(192, 169, 1, 1),
                         v4(100, 63, 255, 255), v4(100, 128, 0, 1), v4(8, 8, 8, 8), v4(127, 0, 0, 1), v4(169, 253, 1, 1))) {
            assertFalse("${a.hostAddress} is not on the local network", LocalNetwork.isLocal(a))
        }
    }

    @Test fun ipv6() {
        assertTrue(local("fe80::1"))
        assertTrue(local("fd12:3456:789a::1"))
        assertFalse(local("2001:4860:4860::8888"))
        assertFalse(local("::1"))
    }

    @Test fun aDotLocalNameIsLocalWhateverItsCase() {
        assertTrue(LocalNetwork.isLocalName("studio.local"))
        assertTrue(LocalNetwork.isLocalName("Studio.LOCAL."))
        assertFalse(LocalNetwork.isLocalName("local.example.com"))
        assertFalse(LocalNetwork.isLocalName("pervio.dev"))
    }
}
