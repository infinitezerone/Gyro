package dev.gyro.core.playback.session

/**
 * How many recovery attempts one source has left.
 *
 * Kept apart from [PlaybackRecoveryPolicy] because the two have different lifetimes: the policy is
 * a pure rule book, while a budget belongs to a source and is spent over time. Folding the counters
 * into the policy forced a reset call from outside whenever the source changed, which is exactly
 * the kind of implicit lifecycle that lets a spent budget leak onto the next file.
 */
class RecoveryBudget(
    /** Attempts spent on transient network stream drops/stalls before failing. */
    private val maxNetworkRetries: Int = 2,
) {

    private var source: String? = null
    private var networkRetriesUsed: Int = 0

    /** Forgets the budget when the user moves to a different source. */
    fun onSourceChanged(uri: String?) {
        if (uri == source) return
        source = uri
        networkRetriesUsed = 0
    }

    /** Spends one transient-network reconnect attempt; returns 1-based attempt number, or null when exhausted. */
    fun nextNetworkRetryAttempt(): Int? {
        if (networkRetriesUsed >= maxNetworkRetries) return null
        networkRetriesUsed += 1
        return networkRetriesUsed
    }

    /** Spends one transient-network reconnect attempt; false when exhausted. */
    fun trySpendNetworkRetry(): Boolean = nextNetworkRetryAttempt() != null
}
