package dev.gyro.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Checks whether the device currently has a local-network transport (Wi-Fi / Ethernet / VPN) or a
 * site-local IPv4 interface suitable for SSDP / mDNS multicast discovery.
 */
internal fun hasLocalNetworkInterface(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
    if (caps != null) {
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }
    return runCatching {
        NetworkInterface.getNetworkInterfaces()?.asSequence().orEmpty().any { ni ->
            ni.isUp && !ni.isLoopback && ni.inetAddresses.asSequence().any { addr ->
                addr is Inet4Address && addr.isSiteLocalAddress
            }
        }
    }.getOrDefault(true)
}
