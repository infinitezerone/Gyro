package dev.gyro.core.domain.session

import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.model.HwdecMode
import dev.gyro.engine.model.NoProgressCause
import dev.gyro.engine.model.PipelineFault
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
    fun `no picture walks zero-copy down to copy-back`() {
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.HARDWARE_COPY),
            decide(noPicture("mediacodec")),
        )
    }

    @Test
    fun `a broken pipeline uses the same ladder as no picture`() {
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.HARDWARE_COPY),
            decide(PlaybackFact.PipelineBroken(PipelineFault.HWDEC_INTEROP, "mediacodec")),
        )
    }

    @Test
    fun `a dropped video output walks the ladder and ends in software`() {
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.HARDWARE_COPY),
            decide(PlaybackFact.PipelineBroken(PipelineFault.VIDEO_OUTPUT_DROPPED, "mediacodec")),
        )
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.SOFTWARE),
            decide(PlaybackFact.PipelineBroken(PipelineFault.VIDEO_OUTPUT_DROPPED, "mediacodec-copy")),
        )
        assertTrue(
            decide(PlaybackFact.PipelineBroken(PipelineFault.VIDEO_OUTPUT_DROPPED, "no")) is
                PlaybackRecoveryPolicy.Action.Fail
        )
    }

    @Test
    fun `the ladder ends at software and then gives up`() {
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.HARDWARE_COPY),
            decide(noPicture("mediacodec")),
        )
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.SOFTWARE),
            decide(noPicture("mediacodec-copy")),
        )
        // Software produced no picture either: nothing cheaper exists, so the source is broken.
        val exhausted = decide(noPicture("no"))
        assertTrue(exhausted is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((exhausted as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun `an unreported decoder falls back to the configured one`() {
        // The engine could not say which decoder ran, but the configuration can. Treating that as
        // "software is already in use" is what made recovery give up without trying.
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.HARDWARE_COPY),
            decide(noPicture(""), configured = "mediacodec"),
        )
    }

    @Test
    fun `the budget is per source and refills when the source changes`() {
        decide(noPicture("mediacodec"))
        decide(noPicture("mediacodec-copy"))
        // Third attempt on the same source: the budget is spent.
        assertTrue(decide(noPicture("no")) is PlaybackRecoveryPolicy.Action.Fail)

        budget.onSourceChanged("file:///next.mp4")
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.HARDWARE_COPY),
            decide(noPicture("mediacodec")),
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
    fun `an mpv decoder error skips copy-back and goes straight to software`() {
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.SOFTWARE),
            decide(PlaybackFact.DecoderFailed("mediacodec")),
        )
    }

    @Test
    fun `repeated decoder errors are only retried once`() {
        decide(PlaybackFact.DecoderFailed("mediacodec"))
        val second = decide(PlaybackFact.DecoderFailed("mediacodec"))
        assertTrue(second is PlaybackRecoveryPolicy.Action.Fail)
    }

    @Test
    fun `a failure before any decoder reported is a source problem`() {
        val action = decide(PlaybackFact.DecoderFailed(""))
        assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((action as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun `a decoder error under software decoding is a source problem`() {
        val action = decide(PlaybackFact.DecoderFailed("no"))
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
    fun `network source retries transient no-data and pre-decode failures up to budget then fails`() {
        val fact = PlaybackFact.NoProgress(NoProgressCause.NO_DATA, 40_000L, "mediacodec")
        assertTrue(
            policy.decide(fact, budget, "mediacodec", "mediacodec", isNetworkSource = true)
                is PlaybackRecoveryPolicy.Action.RetryAfterDelay
        )
        assertTrue(
            policy.decide(PlaybackFact.DecoderFailed(""), budget, "mediacodec", "mediacodec", isNetworkSource = true)
                is PlaybackRecoveryPolicy.Action.RetryAfterDelay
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
