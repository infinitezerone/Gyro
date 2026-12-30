package dev.gyro.core.playback.session

import dev.gyro.core.playback.model.NetworkErrorKind
import dev.gyro.core.playback.model.PlaybackFailureReason
import dev.gyro.engine.model.PlaybackFact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The policy is pure: facts in, action out, and the only accumulating state is the budget it is
 * handed. These tests build a fresh budget per case unless the case is about spending it.
 */
class PlaybackRecoveryPolicyTest {

    private val policy = PlaybackRecoveryPolicy()
    private val budget = RecoveryBudget()

    private fun decide(fact: PlaybackFact, isNetworkSource: Boolean = false): PlaybackRecoveryPolicy.Action =
        policy.decide(fact, budget, isNetworkSource = isNetworkSource)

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
    fun `network source fails immediately on pre-open auth error without retrying`() {
        val preOpen = PlaybackFact.EndFileError(
            decoderInUse = "",
            detail = "HTTP 403",
            afterFileLoaded = false,
            mpvErrorCode = -13,
        )
        val action = decide(preOpen, isNetworkSource = true)
        assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
        val reason = (action as PlaybackRecoveryPolicy.Action.Fail).reason
        assertEquals(PlaybackFailureReason.NetworkError(NetworkErrorKind.AUTH_OR_FORBIDDEN, "HTTP 403"), reason)
    }

    @Test
    fun `network source retries pre-open SSL error up to budget then fails with NetworkError SSL`() {
        val sslFailure = PlaybackFact.EndFileError(
            decoderInUse = "",
            detail = "error: SSL connect error; mpv failed to load or play media (reason=4, error=-13, target=https://x)",
            afterFileLoaded = false,
            mpvErrorCode = -13,
        )
        assertEquals(
            PlaybackRecoveryPolicy.Action.RetryAfterDelay(1_000L),
            decide(sslFailure, isNetworkSource = true),
        )
        assertEquals(
            PlaybackRecoveryPolicy.Action.RetryAfterDelay(2_000L),
            decide(sslFailure, isNetworkSource = true),
        )
        val exhausted = decide(sslFailure, isNetworkSource = true)
        assertTrue(exhausted is PlaybackRecoveryPolicy.Action.Fail)
        assertEquals(
            PlaybackFailureReason.NetworkError(NetworkErrorKind.SSL, "SSL connect error"),
            (exhausted as PlaybackRecoveryPolicy.Action.Fail).reason,
        )
    }

    @Test
    fun `network source fails immediately on unretryable format end-file error`() {
        listOf(-17, -18).forEach { code ->
            val freshBudget = RecoveryBudget()
            val unsupported = PlaybackFact.EndFileError(
                decoderInUse = "mediacodec",
                detail = "unsupported",
                afterFileLoaded = true,
                mpvErrorCode = code,
            )
            val action = policy.decide(unsupported, freshBudget, isNetworkSource = true)
            assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
            assertTrue((action as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.UnsupportedFormat)
        }
    }

    @Test
    fun `terminal mpv output and empty stream errors fail immediately with dedicated reasons`() {
        val cases = listOf(
            -14 to PlaybackFailureReason.AudioOutputFailed::class,
            -15 to PlaybackFailureReason.VideoOutputFailed::class,
            -16 to PlaybackFailureReason.NothingToPlay::class,
        )
        cases.forEach { (code, expectedType) ->
            val freshBudget = RecoveryBudget()
            val fact = PlaybackFact.EndFileError(
                decoderInUse = "mediacodec",
                detail = "mpv error $code",
                afterFileLoaded = true,
                mpvErrorCode = code,
            )
            val action = policy.decide(fact, freshBudget, isNetworkSource = true)
            assertTrue("code=$code should fail without retry", action is PlaybackRecoveryPolicy.Action.Fail)
            assertEquals(expectedType, (action as PlaybackRecoveryPolicy.Action.Fail).reason::class)
        }
    }

    @Test
    fun `mpv command error minus 12 is not misclassified as unsupported format`() {
        val fact = PlaybackFact.EndFileError(
            decoderInUse = "mediacodec",
            detail = "command error",
            afterFileLoaded = false,
            mpvErrorCode = -12,
        )
        val action = policy.decide(fact, RecoveryBudget(), isNetworkSource = false)
        assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((action as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun `network source retries mid-stream end-file errors up to budget then fails`() {
        val midStreamDrop = PlaybackFact.EndFileError(
            decoderInUse = "mediacodec",
            afterFileLoaded = true,
            mpvErrorCode = -13,
        )
        assertTrue(decide(midStreamDrop, isNetworkSource = true) is PlaybackRecoveryPolicy.Action.RetryAfterDelay)
        assertTrue(decide(midStreamDrop, isNetworkSource = true) is PlaybackRecoveryPolicy.Action.RetryAfterDelay)
        val exhausted = decide(midStreamDrop, isNetworkSource = true)
        assertTrue(exhausted is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((exhausted as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }
}
