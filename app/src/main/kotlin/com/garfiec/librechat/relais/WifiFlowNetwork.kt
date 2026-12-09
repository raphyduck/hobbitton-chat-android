package com.garfiec.librechat.relais

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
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
        val active = manager.activeNetwork ?: throw IOException(NO_WIFI)
        val capabilities = manager.getNetworkCapabilities(active) ?: throw IOException(NO_WIFI)
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) throw IOException(NO_WIFI)
        return active
    }

    private companion object {
        const val NO_WIFI = "pas de Wi-Fi"
    }
}
