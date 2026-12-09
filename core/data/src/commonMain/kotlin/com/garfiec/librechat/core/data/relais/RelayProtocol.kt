package com.garfiec.librechat.core.data.relais

/**
 * Every name that crosses the network for the local relay, in one place. The contract is
 * `docs/relais-lan.md` of the scheduler's repository: this object follows it, and a change of the
 * contract is a new value of [PROTOCOL_VERSION].
 */
object RelayProtocol {
    /** The `protocole` field of `hello`. Any other value is closed with 4400. */
    const val PROTOCOL_VERSION = 1

    /** The ntfy tag that marks a demand (the push's `Tags`, the type of the message). */
    const val PUSH_TAG = "relais_lan_demande"

    /** The prefix of the push's text body, before the motif. */
    const val PUSH_TEXT_PREFIX = "Eva demande l'accès à ton réseau local : "

    /** The deep link of a demand: `at.hobbitton.chat://relais-lan/<id>?duree_min=…&demandeur=…`. */
    const val DEEP_LINK_SCHEME = "at.hobbitton.chat"
    const val DEEP_LINK_HOST = "relais-lan"
    const val PARAM_DUREE = "duree_min"
    const val PARAM_DEMANDEUR = "demandeur"

    /** The WebSocket path under the agent's host: `wss://agent.<domaine>/relais`. */
    const val SOCKET_PATH = "/relais"

    /** The HTTP routes, under the same host and the same `Proxy-Authorization`. */
    const val REFUS_PATH_FORMAT = "/relais/demande/%s/refus"

    /** The auth header: the Authelia token, not `Authorization`. */
    const val AUTH_HEADER = "Proxy-Authorization"

    /** The ping interval, both ways (OkHttp `pingInterval`, server heartbeat). */
    const val HEARTBEAT_S = 20L

    /** Reconnection waits in seconds, the last one repeated while `expire_a` is not passed. */
    val RECONNECT_WAITS_S = listOf(1L, 2L, 5L, 10L)

    /** Durations in minutes: the contract's bounds, and what a demand without one takes. */
    const val MIN_MINUTES = 5
    const val MAX_MINUTES = 120
    const val DEFAULT_GRANT = 30

    /** The durations the screen offers. */
    val DURATIONS = listOf(15, 30, 60, 120)

    /** A demand expires this long after its publication, in seconds. */
    const val DEMAND_TTL_S = 120L

    /** Ports the discovery probes on each address of the phone's /24 (the TCP part of `decouvrir`). */
    val DISCOVERY_PORTS = listOf(80, 443, 22, 53, 8080, 8443, 5000, 5001)

    /** Binary flow frames: 4 bytes of flow id, big-endian, unsigned, then the payload. */
    const val FLOW_HEADER_BYTES = 4

    /** Flow control: `pause` above this many bytes waiting to be written, `reprise` under the low mark. */
    const val PAUSE_HIGH_BYTES = 512 * 1024
    const val RESUME_LOW_BYTES = 128 * 1024

    /**
     * Bytes the WebSocket still has to send above which a flow stops reading its TCP socket (point 7).
     * A transfer the phone cannot push out fast enough is held in the socket, not in memory.
     */
    const val SEND_QUEUE_HIGH_BYTES = 1024 * 1024L

    /** Cap of simultaneous TCP flows through one relay. */
    const val MAX_FLOWS = 32

    /** Read chunk on a TCP socket. */
    const val READ_CHUNK_BYTES = 16 * 1024

    /** WebSocket close codes (contract). */
    const val CLOSE_NORMAL = 1000
    const val CLOSE_NON_AUTORISE = 4401
    const val CLOSE_PROTOCOLE = 4400
    const val CLOSE_EXPIRE = 4408
}
