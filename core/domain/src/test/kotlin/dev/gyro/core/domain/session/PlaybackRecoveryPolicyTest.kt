package dev.gyro.core.domain.session

import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.model.HwdecMode
import dev.gyro.engine.model.NoProgressCause
import dev.gyro.engine.model.PlaybackFact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The policy is now pure: facts in, action out, and the only accumulating state is the budget it is
 * handed. These tests therefore build a fresh budget per case unless the case is about spending it.
 */
class PlaybackRecoveryPolicyTest {

    private val policy = PlaybackRecoveryPolicy()
    private val budget = RecoveryBudget()

    private fun decide(fact: PlaybackFact, configured: String = ""): PlaybackRecoveryPolicy.Action =
        policy.decide(fact, budget, configuredHwdec = configured, failedSourceLabel = fact.decoderInUse)

    private fun noPicture(decoder: String) =
        PlaybackFact.NoProgress(NoProgressCause.NO_PICTURE, 6_000L, decoder)

    @Test
    fun `unresponsive core is reported instead of retried`() {
        // A wedged core answers nothing, so a reload would queue behind the same wall.
        val action = decide(PlaybackFact.NoProgress(NoProgressCause.CORE_UNRESPONSIVE, 10_000L, "mediacodec"))
        assertEquals(PlaybackRecoveryPolicy.Action.Fail(PlaybackFailureReason.PlayerUnresponsive), action)
    }

    @Test
    fun `no data while core is responsive fails as a source or demux timeout without spending budget`() {
        repeat(3) {
            val action = decide(PlaybackFact.NoProgress(NoProgressCause.NO_DATA, 40_000L, "mediacodec"))
            assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
            assertTrue((action as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
        }
    }

    @Test
    fun `no picture under hardware fails as CodecCrash without auto-downgrading hwdec`() {
        assertEquals(
            PlaybackRecoveryPolicy.Action.Fail(PlaybackFailureReason.CodecCrash("mediacodec")),
            decide(noPicture("mediacodec")),
        )
        assertEquals(
            PlaybackRecoveryPolicy.Action.Fail(PlaybackFailureReason.CodecCrash("mediacodec-copy")),
            decide(noPicture("mediacodec-copy")),
        )
    }

    @Test
    fun `no picture under software fails as DemuxError`() {
        val exhausted = decide(noPicture("no"))
        assertTrue(exhausted is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((exhausted as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun `an unreported decoder falls back to the configured one for NO_PICTURE attribution`() {
        assertEquals(
            PlaybackRecoveryPolicy.Action.Fail(PlaybackFailureReason.CodecCrash("mediacodec")),
            decide(noPicture(""), configured = "mediacodec"),
        )
    }

    @Test
    fun `a repeated unresponsive-core report after the budget is spent still says the core is gone`() {
        // CORE_UNRESPONSIVE never spends the ladder: it is not a decoder problem, and the verdict
        // must not drift into "this file cannot be decoded".
        repeat(3) {
            assertEquals(
                PlaybackRecoveryPolicy.Action.Fail(PlaybackFailureReason.PlayerUnresponsive),
                decide(PlaybackFact.NoProgress(NoProgressCause.CORE_UNRESPONSIVE, 10_000L, "mediacodec")),
            )
        }
    }

    @Test
    fun `an mpv end-file error never downgrades hwdec on local sources`() {
        val action = decide(PlaybackFact.EndFileError("mediacodec", "decode/demux failed"))
        assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((action as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun `a failure before any decoder reported is a source problem`() {
        val action = decide(PlaybackFact.EndFileError(""))
        assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((action as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun `an end-file error under software decoding is a source problem`() {
        val action = decide(PlaybackFact.EndFileError("no"))
        assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((action as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun `a source that cannot be opened is not the policy's business`() {
        // The session layer owns the URI and reports it directly; spending a retry here would
        // pretend a decoder change could fix a missing file.
        assertEquals(
            PlaybackRecoveryPolicy.Action.Ignore,
            decide(PlaybackFact.SourceUnavailable(permissionDenied = true)),
        )
    }

    @Test
    fun `network source fails immediately on pre-open end-file error without retrying`() {
        val preOpen = PlaybackFact.EndFileError(
            decoderInUse = "",
            detail = "HTTP 403",
            afterFileLoaded = false,
            mpvErrorCode = -13,
        )
        val action = policy.decide(preOpen, budget, "mediacodec", "mediacodec", isNetworkSource = true)
        assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((action as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun `network source fails immediately on unretryable format end-file error`() {
        listOf(-12, -17).forEach { code ->
            val freshBudget = RecoveryBudget()
            val unsupported = PlaybackFact.EndFileError(
                decoderInUse = "mediacodec",
                detail = "unsupported",
                afterFileLoaded = true,
                mpvErrorCode = code,
            )
            val action = policy.decide(unsupported, freshBudget, "mediacodec", "mediacodec", isNetworkSource = true)
            assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
            assertTrue((action as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
        }
    }

    @Test
    fun `network source retries transient no-data and mid-stream end-file errors up to budget then fails`() {
        val fact = PlaybackFact.NoProgress(NoProgressCause.NO_DATA, 40_000L, "mediacodec")
        assertTrue(
            policy.decide(fact, budget, "mediacodec", "mediacodec", isNetworkSource = true)
                is PlaybackRecoveryPolicy.Action.RetryAfterDelay
        )
        assertTrue(
            policy.decide(
                PlaybackFact.EndFileError("mediacodec", afterFileLoaded = true, mpvErrorCode = -13),
                budget,
                "mediacodec",
                "mediacodec",
                isNetworkSource = true,
            ) is PlaybackRecoveryPolicy.Action.RetryAfterDelay
        )
        val exhausted = policy.decide(fact, budget, "mediacodec", "mediacodec", isNetworkSource = true)
        assertTrue(exhausted is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((exhausted as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun `network source never retries unresponsive core`() {
        val action = policy.decide(
            PlaybackFact.NoProgress(NoProgressCause.CORE_UNRESPONSIVE, 10_000L, "mediacodec"),
            budget,
            "mediacodec",
            "mediacodec",
            isNetworkSource = true,
        )
        assertEquals(PlaybackRecoveryPolicy.Action.Fail(PlaybackFailureReason.PlayerUnresponsive), action)
    }
}
