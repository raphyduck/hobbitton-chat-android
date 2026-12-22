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
import java.net.SocketException

/**
 * Creates the socket bound to the Wi-Fi with [bind]; when Android refuses that binding (a VPN that
 * does not let the app go around it: « Binding socket to network … failed: EPERM »), creates it with
 * [unbound] instead, which follows the system's route. Only a [SocketException] from [bind] falls
 * back: any other failure propagates, and so does a failure of the connection made afterwards.
 */
internal fun <S> boundOrDefault(bind: () -> S, unbound: () -> S): S =
    try {
        bind()
    } catch (ignored: SocketException) {
        unbound()
    }

/**
 * The Android [FlowNetwork]: the Wi-Fi network the phone is on, and nothing else. When the active
 * network is not Wi-Fi, every call refuses with « pas de Wi-Fi ». Under a VPN that does not let the
 * app go around it, the socket is not bound to the Wi-Fi but follows the system's route: it reaches
 * the LAN only if the VPN lets the local network out (or excludes the app). [RelayFlows] keeps every
 * address off the LAN out, whichever route the socket takes.
 */
class WifiFlowNetwork(private val context: Context) : FlowNetwork {

    override fun resolve(host: String): List<InetAddress> = wifi().getAllByName(host).toList()

    override fun connect(address: InetAddress, port: Int, timeoutMs: Int): Socket {
        val network = wifi()
        var bound = true
        val socket = boundOrDefault(
            { network.socketFactory.createSocket() },
            {
                bound = false
                Socket()
            },
        )
        try {
            socket.connect(InetSocketAddress(address, port), timeoutMs)
        } catch (e: Exception) {
            runCatching { socket.close() }
            if (bound) throw e
            throw IOException("$VPN_BLOCKS_LAN ${e.message}", e)
        }
        return socket
    }

    private fun wifi(): Network {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: throw IOException(NO_WIFI)
        return manager.lanWifiNetwork() ?: throw IOException(NO_WIFI)
    }

    private companion object {
        const val NO_WIFI = "pas de Wi-Fi"
        const val VPN_BLOCKS_LAN =
            "le VPN actif bloque le réseau local : exclure Hobbitton Chat du VPN ou y autoriser le réseau local ;"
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
