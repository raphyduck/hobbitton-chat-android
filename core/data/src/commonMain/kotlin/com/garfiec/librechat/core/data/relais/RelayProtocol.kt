package com.garfiec.librechat.core.data.relais

/**
 * Every name that crosses the network for the local relay (relais réseau local, 09/12/2026), in one
 * place so they can be aligned with the server in one edit. The choices here are PROVISIONAL until
 * the scheduler's `docs/relais-lan.md` fixes them (see the points A1 to A6 of the PR).
 */
object RelayProtocol {
    /** A1: the ntfy tag that marks a demand; its message is the JSON [RELAY_DEMAND_FIELDS]. */
    const val PUSH_TAG = "relais_lan_demande"

    /** A2: the path, under the scheduler, where a refusal is sent: `POST <scheduler>/relais/refus` `{id}`. */
    const val REFUSAL_PATH = "/relais/refus"

    /** A3: the path of the relay's WebSocket under the scheduler's host; `?demande=<id>` when a demand opened it. */
    const val SOCKET_PATH = "/relais"

    /** A4: the field naming the command of a text frame, and the command names. */
    const val FIELD_CMD = "cmd"
    const val CMD_HELLO = "hello"
    const val CMD_WIFI_INFO = "wifi_info"
    const val CMD_WIFI_SCAN = "wifi_scan"
    const val CMD_PING = "ping"
    const val CMD_TCP_OPEN = "tcp_open"
    const val CMD_TCP_CLOSE = "tcp_close"
    const val CMD_TCP_PAUSE = "tcp_pause"
    const val CMD_TCP_REPRISE = "tcp_reprise"
    const val CMD_DECOUVRIR = "decouvrir"
    const val CMD_DEBIT = "debit"

    /** A6: the order the server sends to close the relay. */
    const val CMD_FERMER = "fermer"

    /** A5: the reply frames of a `tcp_open`. */
    const val REPLY_TCP_OK = "tcp_ok"
    const val REPLY_TCP_ERR = "tcp_err"

    /** A6: the ping interval of the WebSocket, and the hello sent at open. */
    const val HEARTBEAT_S = 20L

    /** Longest relay a demand may ask for, in minutes (the spec's 2 h). */
    const val MAX_MINUTES = 120

    /** Durations the screen offers. */
    val DURATIONS = listOf(15, 30, 60, 120)

    /** Minutes granted when a demand names none, or when the person taps « Autoriser ». */
    const val DEFAULT_GRANT = 30

    /** Ports the discovery scan probes on each address of the phone's /24. */
    val DISCOVERY_PORTS = listOf(80, 443, 22, 53, 8080, 8443, 5000, 5001)

    /** Fields of the demand's JSON message (A1). */
    const val DEMAND_ID = "id"
    const val DEMAND_MOTIF = "motif"
    const val DEMAND_DUREE = "duree_min"
    const val DEMAND_DEMANDEUR = "demandeur"

    /** Flow frames are binary: 4 bytes of flow id (big-endian, unsigned), then the payload (A5). */
    const val FLOW_HEADER_BYTES = 4

    /** Cap of simultaneous TCP flows through one relay. */
    const val MAX_FLOWS = 32

    /** Read chunk on a TCP socket, and the queued bytes above which the reader waits (flow control). */
    const val READ_CHUNK_BYTES = 16 * 1024
    const val QUEUE_HIGH_WATER_BYTES = 1024 * 1024
}
