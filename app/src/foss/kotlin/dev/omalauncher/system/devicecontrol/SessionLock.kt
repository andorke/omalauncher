package dev.omalauncher.system.devicecontrol

class SessionLock {
    private val monitor = Any()
    private var owner: String? = null

    fun acquire(owner: String): Boolean {
        val candidate = owner.trim()
        if (candidate.isEmpty()) return false
        synchronized(monitor) {
            if (this.owner == null || this.owner == candidate) {
                this.owner = candidate
                return true
            }
            return false
        }
    }

    fun release(owner: String): Boolean {
        val candidate = owner.trim()
        synchronized(monitor) {
            if (this.owner != null && this.owner == candidate) {
                this.owner = null
                return true
            }
            return false
        }
    }

    fun forceRelease() {
        synchronized(monitor) {
            owner = null
        }
    }

    fun currentOwner(): String? = synchronized(monitor) { owner }

    fun isLocked(): Boolean = synchronized(monitor) { owner != null }
}

class MultiSessionLock(
    private val maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
) {
    private val monitor = Any()
    private val owners = LinkedHashSet<String>()

    fun acquire(owner: String): Boolean {
        val candidate = owner.trim()
        if (candidate.isEmpty()) return false
        synchronized(monitor) {
            if (candidate in owners) return true
            if (owners.size >= maxConcurrent) return false
            owners.add(candidate)
            return true
        }
    }

    fun release(owner: String): Boolean {
        val candidate = owner.trim()
        synchronized(monitor) {
            return owners.remove(candidate)
        }
    }

    fun forceReleaseAll() {
        synchronized(monitor) {
            owners.clear()
        }
    }

    fun activeOwners(): Set<String> = synchronized(monitor) { owners.toSet() }

    fun activeCount(): Int = synchronized(monitor) { owners.size }

    fun isLocked(): Boolean = synchronized(monitor) { owners.isNotEmpty() }

    companion object {
        const val DEFAULT_MAX_CONCURRENT = MAX_VIRTUAL_SESSIONS
    }
}
