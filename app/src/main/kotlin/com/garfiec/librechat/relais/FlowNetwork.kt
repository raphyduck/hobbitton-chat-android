package com.garfiec.librechat.relais

import java.net.InetAddress
import java.net.Socket

/**
 * The network the TCP flows run on, cut to what [RelayFlows] needs: resolve a name, connect to an
 * address. The phone's implementation is [WifiFlowNetwork]; the tests put a loopback one in its place.
 */
interface FlowNetwork {
    /** The addresses [host] resolves to on the network. Throws when it does not resolve. */
    fun resolve(host: String): List<InetAddress>

    /** A socket connected to [address]:[port], within [timeoutMs]. Throws when it cannot connect. */
    fun connect(address: InetAddress, port: Int, timeoutMs: Int): Socket
}
