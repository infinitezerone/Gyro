package dev.gyro.core.domain.session

import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.model.HwdecMode
import dev.gyro.engine.model.DegradationSignal
import dev.gyro.engine.model.NoProgressCause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRecoveryPolicyTest {

    private val policy = PlaybackRecoveryPolicy()

    private fun decide(
        trigger: NoProgressCause,
        hwdec: String,
        pinned: Boolean = false,
    ): PlaybackRecoveryPolicy.Action =
        policy.decide(trigger, hwdec, pinned, failedSourceLabel = hwdec)

    @Test
    fun `no data is reported instead of retried`() {
        // A wedged core answers nothing, so a reload would queue behind the same wall.
        val action = decide(NoProgressCause.NO_DATA, "mediacodec")
        assertEquals(PlaybackRecoveryPolicy.Action.Fail(PlaybackFailureReason.PlayerUnresponsive), action)
    }

    @Test
    fun `no picture walks zero-copy down to copy-back`() {
        val action = decide(NoProgressCause.NO_PICTURE, "mediacodec")
        assertEquals(PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.HARDWARE_COPY), action)
    }

    @Test
    fun `interop failure uses the same ladder as no picture`() {
        val action = policy.decideOnSignal(
            DegradationSignal.HwdecInteropFailed("mediacodec"),
            failedSourceLabel = "mediacodec",
        )
        assertEquals(PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.HARDWARE_COPY), action)
    }

    @Test
    fun `a dropped video output walks the ladder and ends in software`() {
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.HARDWARE_COPY),
            policy.decideOnSignal(DegradationSignal.VideoOutputDropped("mediacodec"), "mediacodec"),
        )
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.SOFTWARE),
            policy.decideOnSignal(DegradationSignal.VideoOutputDropped("mediacodec-copy"), "mediacodec-copy"),
        )
        val done = policy.decideOnSignal(DegradationSignal.VideoOutputDropped("no"), "no")
        assertTrue(done is PlaybackRecoveryPolicy.Action.Fail)
    }

    @Test
    fun `a dropped video output respects a decoder the user pinned`() {
        val action = policy.decideOnSignal(
            DegradationSignal.VideoOutputDropped("mediacodec", hwdecPinnedByUser = true),
            "mediacodec",
        )
        assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
    }

    @Test
    fun `the ladder ends at software and then gives up`() {
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.HARDWARE_COPY),
            decide(NoProgressCause.NO_PICTURE, "mediacodec"),
        )
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.SOFTWARE),
            decide(NoProgressCause.NO_PICTURE, "mediacodec-copy"),
        )
        // Software produced no picture either: nothing cheaper exists, so the source is broken.
        val exhausted = decide(NoProgressCause.NO_PICTURE, "no")
        assertTrue(exhausted is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((exhausted as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun `a user-pinned decoder is not degraded behind their back`() {
        val action = decide(NoProgressCause.NO_PICTURE, "mediacodec", pinned = true)
        assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((action as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.CodecCrash)
    }

    @Test
    fun `the budget is per source and refills when the source changes`() {
        decide(NoProgressCause.NO_PICTURE, "mediacodec")
        decide(NoProgressCause.NO_PICTURE, "mediacodec-copy")
        // Third attempt on the same source: the budget is spent.
        val spent = decide(NoProgressCause.NO_PICTURE, "no")
        assertTrue(spent is PlaybackRecoveryPolicy.Action.Fail)

        policy.onSourceChanged("file:///next.mp4")
        assertEquals(
            PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.HARDWARE_COPY),
            decide(NoProgressCause.NO_PICTURE, "mediacodec"),
        )
    }

    @Test
    fun `an mpv decoder error skips copy-back and goes straight to software`() {
        val action = policy.decideOnDecoderError("mediacodec", failedSourceLabel = "mediacodec")
        assertEquals(PlaybackRecoveryPolicy.Action.ReloadWith(HwdecMode.SOFTWARE), action)
    }

    @Test
    fun `a failure before any decoder reported is a source problem`() {
        // Nothing decoded, so nothing can be blamed on the decoder: spending a retry here was the
        // old heuristic's cost.
        val action = policy.decideOnDecoderError("", failedSourceLabel = "")
        assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((action as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun `a decoder error under software decoding is a source problem`() {
        val action = policy.decideOnDecoderError("no", failedSourceLabel = "no")
        assertTrue(action is PlaybackRecoveryPolicy.Action.Fail)
        assertTrue((action as PlaybackRecoveryPolicy.Action.Fail).reason is PlaybackFailureReason.DemuxError)
    }
}
