// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import java.net.Inet4Address
import java.net.InetAddress

/**
 * Keeps the app's connections on the network the console is on.
 *
 * A headset can be on two networks at once: its Wi-Fi and, say, a USB cable to a computer that also
 * counts as one. The system sends an app's traffic over whichever it calls the main network at that
 * moment, and it can change its mind mid-session. When it picked the cable, every new connection to
 * the console failed on the spot with "network is unreachable" although the console was a metre
 * away on the Wi-Fi: the app could not reconnect, and said the console was at fault.
 */
object Lan {
    /** True from the moment a game ties the process to a network until it lets go; background fetches wait for it to be false. */
    @Volatile var inSession = false
        private set

    /**
     * Ties this process to the network that has [host] on its own subnet, and returns a line for
     * the diary. With no such network (the console is reached through a router, or [host] is not an
     * address) the system's choice is left alone.
     */
    fun bindTo(context: Context, host: String?): String {
        inSession = true
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return "no connectivity service"
        val address = host?.let { runCatching { InetAddress.getByName(it) }.getOrNull() } as? Inet4Address
        if (address == null) {
            manager.bindProcessToNetwork(null)
            return "network left to the system (host=$host)"
        }
        for (network in manager.allNetworks) {
            val links = manager.getLinkProperties(network)?.linkAddresses ?: continue
            if (links.any { sameSubnet(it, address) }) {
                val bound = manager.bindProcessToNetwork(network)
                return "bound to network $network for $host: $bound (system's own choice: ${manager.activeNetwork})"
            }
        }
        manager.bindProcessToNetwork(null)
        return "no network has $host on its subnet; left to the system (${manager.activeNetwork})"
    }

    /** Back to the system's choice, for connections that go out to the internet. */
    fun release(context: Context) {
        inSession = false
        context.getSystemService(ConnectivityManager::class.java)?.bindProcessToNetwork(null)
    }

    private fun sameSubnet(link: LinkAddress, host: Inet4Address): Boolean {
        val own = link.address as? Inet4Address ?: return false
        return sameSubnet(own.address, host.address, link.prefixLength)
    }

    /** True when the first [prefix] bits of two IPv4 addresses agree. */
    fun sameSubnet(a: ByteArray, b: ByteArray, prefix: Int): Boolean {
        if (a.size != 4 || b.size != 4 || prefix !in 1..32) return false
        val bits = (0 until 4).fold(0) { acc, i -> (acc shl 8) or ((a[i].toInt() xor b[i].toInt()) and 0xFF) }
        return bits ushr (32 - prefix) == 0
    }
}
