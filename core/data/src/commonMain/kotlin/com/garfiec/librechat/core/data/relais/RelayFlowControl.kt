package com.garfiec.librechat.core.data.relais

/**
 * The flow-control rule of the relay (contract, « Flux TCP »), pure so it is tested without a
 * socket. The receiver of a flow says `pause` once more than [RelayProtocol.PAUSE_HIGH_BYTES] wait
 * to be written, and `reprise` once under [RelayProtocol.RESUME_LOW_BYTES]. Between the two marks
 * the state holds: a flow paused stays paused, a flow running keeps running.
 */
class FlowPressure {
    private var waiting = 0L
    private var paused = false

    /** Bytes queued for writing on the socket. Returns true when this call asks for a `pause`. */
    fun add(bytes: Int): Boolean {
        waiting += bytes
        if (!paused && waiting > RelayProtocol.PAUSE_HIGH_BYTES) {
            paused = true
            return true
        }
        return false
    }

    /** Bytes written to the socket. Returns true when this call asks for a `reprise`. */
    fun drain(bytes: Int): Boolean {
        waiting = (waiting - bytes).coerceAtLeast(0L)
        if (paused && waiting < RelayProtocol.RESUME_LOW_BYTES) {
            paused = false
            return true
        }
        return false
    }

    /** Whether the server asked this side to stop sending on this flow. */
    fun isPausedByPeer(): Boolean = paused

    fun queued(): Long = waiting
}

/**
 * The flow ids of the relay: the server attributes them, increasing; the phone only checks them.
 * At most [RelayProtocol.MAX_FLOWS] are open at once: a further `tcp_open` is refused.
 */
class FlowTable<T> {
    private val flows = LinkedHashMap<Int, T>()

    /** Registers a flow. False when the id is taken or the table is full: the open is refused. */
    fun put(flux: Int, value: T): Boolean {
        if (flows.containsKey(flux) || flows.size >= RelayProtocol.MAX_FLOWS) return false
        flows[flux] = value
        return true
    }

    operator fun get(flux: Int): T? = flows[flux]

    fun remove(flux: Int): T? = flows.remove(flux)

    fun values(): List<T> = flows.values.toList()

    fun size(): Int = flows.size

    fun clear(): List<T> = flows.values.toList().also { flows.clear() }
}
