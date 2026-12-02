package dev.gyro.core.domain.session

/**
 * How many recovery attempts one source has left.
 *
 * Kept apart from [PlaybackRecoveryPolicy] because the two have different lifetimes: the policy is
 * a pure rule book, while a budget belongs to a source and is spent over time. Folding the counters
 * into the policy forced a reset call from outside whenever the source changed, which is exactly
 * the kind of implicit lifecycle that lets a spent budget leak onto the next file.
 */
class RecoveryBudget(
    /** Rungs of the decoder ladder one source may descend. */
    private val maxLadderSteps: Int = 2,
    /** Attempts spent on files mpv itself reported as undecodable. */
    private val maxDecoderRetries: Int = 1,
    /** Attempts spent on transient network stream drops/stalls before failing. */
    private val maxNetworkRetries: Int = 2,
) {

    private var source: String? = null
    private var ladderStepsUsed: Int = 0
    private var decoderRetriesUsed: Int = 0
    private var networkRetriesUsed: Int = 0

    /** Forgets the budget when the user moves to a different source. */
    fun onSourceChanged(uri: String?) {
        if (uri == source) return
        source = uri
        ladderStepsUsed = 0
        decoderRetriesUsed = 0
        networkRetriesUsed = 0
    }

    /** Spends one rung of the ladder; false when this source has none left. */
    fun trySpendLadderStep(): Boolean {
        if (ladderStepsUsed >= maxLadderSteps) return false
        ladderStepsUsed += 1
        return true
    }

    /** Spends the single decoder-error retry; false when it was already spent. */
    fun trySpendDecoderRetry(): Boolean {
        if (decoderRetriesUsed >= maxDecoderRetries) return false
        decoderRetriesUsed += 1
        return true
    }

    /** Spends one transient-network reconnect attempt; false when exhausted. */
    fun trySpendNetworkRetry(): Boolean {
        if (networkRetriesUsed >= maxNetworkRetries) return false
        networkRetriesUsed += 1
        return true
    }
}
