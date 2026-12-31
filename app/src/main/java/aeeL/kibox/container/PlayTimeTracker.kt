package aeeL.kibox.container

/**
 * Accumulates resumed play time in memory and persists it through [store].
 * Time comes from a monotonic clock. Callbacks may arrive from different
 * threads, so every entry point is synchronized. [flush] checkpoints an active
 * session without ending it, so a killed process loses at most one interval.
 */
class PlayTimeTracker(
    private val store: PlayStatsStore,
    private val elapsedRealtime: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val currentTimeMillis: () -> Long = { System.currentTimeMillis() }
) {
    private var loaded = false
    private var totalMillis = 0L
    private var sinceEpochMillis = 0L
    private var sessionStart: Long? = null

    /** Starts counting; the first call also fixes `sinceEpochMillis` for good. */
    @Synchronized
    fun onResumed() {
        load()
        if (sessionStart != null) {
            return
        }
        sessionStart = elapsedRealtime()
        if (sinceEpochMillis == 0L) {
            sinceEpochMillis = currentTimeMillis()
            store.write(PlayStats(totalMillis, sinceEpochMillis))
        }
    }

    /** Stops counting and saves the time accumulated since the last checkpoint. */
    @Synchronized
    fun onPaused() {
        load()
        val start = sessionStart ?: return
        sessionStart = null
        accrue(elapsedRealtime() - start)
        store.write(PlayStats(totalMillis, sinceEpochMillis))
    }

    /** Saves the active session and keeps it running; does nothing while paused. */
    @Synchronized
    fun flush() {
        load()
        val start = sessionStart ?: return
        val now = elapsedRealtime()
        if (now <= start) {
            return
        }
        sessionStart = now
        accrue(now - start)
        store.write(PlayStats(totalMillis, sinceEpochMillis))
    }

    private fun load() {
        if (loaded) {
            return
        }
        loaded = true
        store.read()?.let {
            totalMillis = it.totalMillis
            sinceEpochMillis = it.sinceEpochMillis
        }
    }

    private fun accrue(delta: Long) {
        if (delta > 0L) {
            totalMillis += delta
        }
    }
}
