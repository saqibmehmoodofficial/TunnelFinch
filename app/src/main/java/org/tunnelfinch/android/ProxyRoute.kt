package org.tunnelfinch.android

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.io.IOException

internal const val ROUTE_ERROR = "Android couldn’t route TunnelFinch to the proxy. Check your internet connection and VPN permission, then reconnect."

/**
 * Only upstream sockets to the selected proxy use this path. The VPN builder excludes
 * TunnelFinch's own UID in every routing mode. Never bind to a VPN or pick an arbitrary network.
 */
internal class ProxyRoute(
    private val manager: ConnectivityManager,
    private val authorized: () -> Boolean,
    private val changed: (Result) -> Unit
) {
    enum class Result { PROTECTED, NETWORK, UNAVAILABLE }

    private var previous: Result? = null

    private fun bindDefault(bind: (Network) -> Unit): Boolean {
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || !authorized()) return false
        bind(network)
        return true
    }

    fun apply(protect: () -> Boolean, bind: (Network) -> Unit): Boolean {
        val result = try {
            when {
                protect() -> Result.PROTECTED
                bindDefault(bind) -> Result.NETWORK
                else -> Result.UNAVAILABLE
            }
        } catch (_: IOException) {
            Result.UNAVAILABLE
        } catch (_: SecurityException) {
            Result.UNAVAILABLE
        }
        synchronized(this) {
            if (result != previous) {
                previous = result
                changed(result)
            }
        }
        return result != Result.UNAVAILABLE
    }
}
