package com.garfiec.librechat.relais

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.garfiec.librechat.core.data.relais.pickLanWifi
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The Android [FlowNetwork]: the Wi-Fi network the phone is on, and nothing else. When the active
 * network is not Wi-Fi, every call refuses with « pas de Wi-Fi ».
 */
class WifiFlowNetwork(private val context: Context) : FlowNetwork {

    override fun resolve(host: String): List<InetAddress> = wifi().getAllByName(host).toList()

    override fun connect(address: InetAddress, port: Int, timeoutMs: Int): Socket {
        val socket = wifi().socketFactory.createSocket()
        try {
            socket.connect(InetSocketAddress(address, port), timeoutMs)
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
        return socket
    }

    private fun wifi(): Network {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: throw IOException(NO_WIFI)
        return manager.lanWifiNetwork() ?: throw IOException(NO_WIFI)
    }

    private companion object {
        const val NO_WIFI = "pas de Wi-Fi"
    }
}

/**
 * The Wi-Fi network the LAN is reached through: the active network when it is a LAN Wi-Fi, else the
 * Wi-Fi under a VPN (the tunnel is the active network then). Not required to reach Internet or to be
 * validated: a LAN without Internet stays usable.
 */
@Suppress("DEPRECATION")
internal fun ConnectivityManager.lanWifiNetwork(): Network? = pickLanWifi(
    active = activeNetwork,
    all = allNetworks.toList(),
    isLanWifi = { network ->
        val caps = getNetworkCapabilities(network)
        caps != null &&
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
    },
)
