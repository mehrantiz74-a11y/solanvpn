package com.solanvpn.app.data

/**
 * Process-scoped in-memory holder for ping-test results.
 * Survives tab switches, connect/disconnect, screen rotation, and Activity recreation,
 * and resets automatically when the app process exits so a fresh launch starts clean.
 */
object ProcessPingStore {
    private val lock = Any()
    private val serverPings = LinkedHashMap<Long, Int>()
    private val dnsPings = LinkedHashMap<Long, Int>()

    fun snapshotServers(): Map<Long, Int> = synchronized(lock) { HashMap(serverPings) }

    fun putServers(values: Map<Long, Int>) {
        if (values.isEmpty()) return
        synchronized(lock) {
            serverPings.putAll(values)
        }
    }

    fun replaceServers(values: Map<Long, Int>) {
        synchronized(lock) {
            serverPings.clear()
            serverPings.putAll(values)
        }
    }

    fun snapshotDns(): Map<Long, Int> = synchronized(lock) { HashMap(dnsPings) }

    fun putDns(values: Map<Long, Int>) {
        if (values.isEmpty()) return
        synchronized(lock) {
            dnsPings.putAll(values)
        }
    }

    fun clear() {
        synchronized(lock) {
            serverPings.clear()
            dnsPings.clear()
        }
    }
}
