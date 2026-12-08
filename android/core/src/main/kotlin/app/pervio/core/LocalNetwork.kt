package app.pervio.core

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Which addresses Android 17 counts as "the local network" — the ones an app
 * that targets it may only talk to once the person has allowed it
 * (ACCESS_LOCAL_NETWORK). Without that permission a connection to one of these
 * does not fail, it hangs until it times out, so the app has to know beforehand.
 *
 * The ranges are the platform's own list (developer.android.com, "Local network
 * definition", read 2026-11-25): RFC 1918, link-local, and the carrier-grade NAT
 * block that Tailscale also hands out — although traffic that leaves through a
 * VPN is exempt, which an address alone cannot tell.
 */
object LocalNetwork {
    fun isLocal(address: InetAddress): Boolean = when (address) {
        is Inet4Address -> {
            val b = address.address.map { it.toInt() and 0xff }
            when {
                b[0] == 10 -> true                                   // 10.0.0.0/8
                b[0] == 172 && b[1] in 16..31 -> true               // 172.16.0.0/12
                b[0] == 192 && b[1] == 168 -> true                  // 192.168.0.0/16
                b[0] == 169 && b[1] == 254 -> true                  // 169.254.0.0/16, link-local
                b[0] == 100 && b[1] in 64..127 -> true              // 100.64/10, carrier-grade NAT
                else -> false
            }
        }
        is Inet6Address -> address.isLinkLocalAddress || address.isSiteLocalAddress ||
            (address.address[0].toInt() and 0xfe) == 0xfc           // fc00::/7, unique local
        else -> false
    }

    /** A name that is only ever answered on the local network. */
    fun isLocalName(host: String): Boolean = host.trim().trimEnd('.').endsWith(".local", ignoreCase = true)
}
