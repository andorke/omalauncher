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
