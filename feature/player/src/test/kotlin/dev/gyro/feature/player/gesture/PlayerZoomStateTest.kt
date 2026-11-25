package dev.gyro.feature.player.gesture

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerZoomStateTest {

    private fun testFrameClock() = object : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            return onFrame(System.nanoTime())
        }
    }

    @Test
    fun testInitialState() {
        val zoomState = PlayerZoomState()
        assertEquals(1.0f, zoomState.scale, 0.001f)
        assertEquals(0f, zoomState.rotation, 0.001f)
        assertEquals(Offset.Zero, zoomState.translation)
        assertEquals(0f, zoomState.translationX, 0.001f)
        assertEquals(0f, zoomState.translationY, 0.001f)
        assertEquals(TransformOrigin.Center, zoomState.transformOrigin)
        assertFalse(zoomState.isZoomed)
        assertFalse(zoomState.isRotated)
        assertFalse(zoomState.isTransformed)
    }

    @Test
    fun testCenterPinchToZoom() {
        val zoomState = PlayerZoomState()
        val viewport = Size(1000f, 600f)
        val centerCentroid = Offset(500f, 300f)

        zoomState.onGesture(
            zoomChange = 2.0f,
            panDelta = Offset.Zero,
            centroid = centerCentroid,
            viewportSize = viewport,
            isPinch = true
        )

        assertEquals(2.0f, zoomState.scale, 0.001f)
        assertTrue(zoomState.isZoomed)
        assertEquals(TransformOrigin.Center, zoomState.transformOrigin)

        val rendered = zoomState.transformPoint(centerCentroid, viewport)
        assertEquals(500f, rendered.x, 0.01f)
        assertEquals(300f, rendered.y, 0.01f)
    }

    @Test
    fun testOffCenterAnchoredZoomWithoutSlippage() {
        val zoomState = PlayerZoomState()
        val viewport = Size(1000f, 600f)
        val anchor = Offset(200f, 150f)

        zoomState.onGesture(
            zoomChange = 2.5f,
            panDelta = Offset.Zero,
            centroid = anchor,
            viewportSize = viewport,
            isPinch = true
        )

        assertEquals(2.5f, zoomState.scale, 0.001f)

        val rendered = zoomState.transformPoint(anchor, viewport)
        assertEquals(200f, rendered.x, 0.01f)
        assertEquals(150f, rendered.y, 0.01f)
    }

    @Test
    fun testContinuousShrinkAcrossOnePointZeroMaintainsAnchor() {
        val zoomState = PlayerZoomState()
        val viewport = Size(1000f, 600f)
        val anchor = Offset(700f, 400f)

        zoomState.onGesture(2.0f, Offset.Zero, anchor, viewport, isPinch = true)
        assertEquals(2.0f, zoomState.scale, 0.001f)
        var rendered = zoomState.transformPoint(anchor, viewport)
        assertEquals(anchor.x, rendered.x, 0.01f)
        assertEquals(anchor.y, rendered.y, 0.01f)

        zoomState.onGesture(1.5f / 2.0f, Offset.Zero, anchor, viewport, isPinch = true)
        assertEquals(1.5f, zoomState.scale, 0.001f)
        rendered = zoomState.transformPoint(anchor, viewport)
        assertEquals(anchor.x, rendered.x, 0.01f)
        assertEquals(anchor.y, rendered.y, 0.01f)

        zoomState.onGesture(1.0f / 1.5f, Offset.Zero, anchor, viewport, isPinch = true)
        assertEquals(1.0f, zoomState.scale, 0.001f)
        rendered = zoomState.transformPoint(anchor, viewport)
        assertEquals(anchor.x, rendered.x, 0.01f)
        assertEquals(anchor.y, rendered.y, 0.01f)

        zoomState.onGesture(0.8f, Offset.Zero, anchor, viewport, isPinch = true)
        assertEquals(0.8f, zoomState.scale, 0.001f)
        rendered = zoomState.transformPoint(anchor, viewport)
        assertEquals(anchor.x, rendered.x, 0.01f)
        assertEquals(anchor.y, rendered.y, 0.01f)
    }

    @Test
    fun testShrinkBelowOneAnchoredAroundFingers() {
        val zoomState = PlayerZoomState()
        val viewport = Size(1000f, 600f)
        val anchor = Offset(400f, 250f)

        zoomState.onGesture(0.8f, Offset.Zero, anchor, viewport, isPinch = true)

        assertEquals(0.8f, zoomState.scale, 0.001f)
        assertFalse(zoomState.isZoomed)
        assertTrue(zoomState.isTransformed)

        val rendered = zoomState.transformPoint(anchor, viewport)
        assertEquals(400f, rendered.x, 0.01f)
        assertEquals(250f, rendered.y, 0.01f)
    }

    @Test
    fun testResetZoom() {
        val zoomState = PlayerZoomState()
        val viewport = Size(1000f, 600f)
        zoomState.onGesture(3.0f, Offset(50f, 50f), Offset(400f, 300f), viewport, isPinch = true, rotationChange = 30f)
        assertTrue(zoomState.isZoomed)
        assertTrue(zoomState.isRotated)

        zoomState.reset()
        assertEquals(1.0f, zoomState.scale, 0.001f)
        assertEquals(0f, zoomState.rotation, 0.001f)
        assertEquals(Offset.Zero, zoomState.translation)
        assertEquals(0f, zoomState.translationX, 0.001f)
        assertEquals(0f, zoomState.translationY, 0.001f)
        assertFalse(zoomState.isZoomed)
        assertFalse(zoomState.isTransformed)
    }

    @Test
    fun testScaleClampingWithinMinMax() {
        val zoomState = PlayerZoomState(minScale = 0.5f, maxScale = 5.0f)
        val viewport = Size(1000f, 600f)

        zoomState.onGesture(10.0f, Offset.Zero, Offset(500f, 300f), viewport, isPinch = true)
        assertEquals(5.0f, zoomState.scale, 0.001f)

        zoomState.onGesture(0.01f, Offset.Zero, Offset(500f, 300f), viewport, isPinch = true)
        assertEquals(0.5f, zoomState.scale, 0.001f)
    }

    @Test
    fun testAnimateSettleRestoresOutOfBoundsOffset() = runBlocking {
        withContext(testFrameClock()) {
            val zoomState = PlayerZoomState()
            val viewport = Size(1000f, 600f)

            zoomState.onGesture(
                zoomChange = 2.0f,
                panDelta = Offset(-300f, -300f),
                centroid = Offset(100f, 100f),
                viewportSize = viewport,
                isPinch = true
            )
            assertEquals(2.0f, zoomState.scale, 0.001f)

            zoomState.animateSettle(viewport)
            val maxPanX = (1000f * 2.0f - 1000f) / 2.0f
            val maxPanY = (600f * 2.0f - 600f) / 2.0f
            assertTrue(zoomState.translation.x in -maxPanX..maxPanX)
            assertTrue(zoomState.translation.y in -maxPanY..maxPanY)
        }
    }

    @Test
    fun testAnimateResetSynchronizesScaleAndTranslation() = runBlocking {
        withContext(testFrameClock()) {
            val zoomState = PlayerZoomState()
            val viewport = Size(1000f, 600f)
            val anchor = Offset(700f, 400f)

            zoomState.onGesture(
                zoomChange = 0.7f,
                panDelta = Offset.Zero,
                centroid = anchor,
                viewportSize = viewport,
                isPinch = true
            )
            assertEquals(0.7f, zoomState.scale, 0.001f)
            assertTrue(zoomState.translationX != 0f)

            zoomState.animateReset()
            assertEquals(1.0f, zoomState.scale, 0.001f)
            assertEquals(0f, zoomState.rotation, 0.001f)
            assertEquals(0f, zoomState.translationX, 0.001f)
            assertEquals(0f, zoomState.translationY, 0.001f)
            assertEquals(Offset.Zero, zoomState.translation)
        }
    }

    @Test
    fun testVerticalAndHorizontalClampingWithContentBounds() {
        val zoomState = PlayerZoomState()
        val viewport = Size(1000f, 2000f)
        val videoRect = Rect(0f, 719f, 1000f, 1281f)

        // 1.5x portrait: scaled height = 562 * 1.5 = 843 <= 2000 -> vertical stays centered (ty = 0)
        zoomState.onGesture(
            zoomChange = 1.5f,
            panDelta = Offset(500f, 500f),
            centroid = Offset(500f, 1000f),
            viewportSize = viewport,
            contentBounds = videoRect,
            isPinch = false
        )
        assertEquals(0f, zoomState.translation.y, 0.01f)
        val maxPanX = (1000f * 1.5f - 1000f) / 2.0f
        assertTrue(zoomState.translation.x in -maxPanX..maxPanX)

        // 4.0x: scaled height = 562 * 4.0 = 2248 > 2000 -> vertical panning bounded at top edge
        zoomState.onGesture(
            zoomChange = 4.0f / 1.5f,
            panDelta = Offset(0f, 9999f),
            centroid = Offset(500f, 1000f),
            viewportSize = viewport,
            contentBounds = videoRect,
            isPinch = false
        )
        val maxPanY = (562f * 4.0f - 2000f) / 2.0f
        assertEquals(maxPanY, zoomState.translation.y, 0.01f)
    }

    @Test
    fun testContainerLocalTranslationAlignsWithComposeVideoBoundsAcrossResizeModes() = runBlocking {
        withContext(testFrameClock()) {
            val viewport = Size(2400f, 1080f)

            // Case A: Pillarboxed 16:9 container inside 2400x1080 viewport (origin = (240, 0), size = 1920x1080)
            val bounds16x9 = Rect(240f, 0f, 2160f, 1080f)
            val zoomState = PlayerZoomState()

            val restingTrans = zoomState.clampTranslation(Offset.Zero, 1.0f, 0f, viewport, bounds16x9)
            assertEquals(Offset.Zero, restingTrans)

            val anchor = Offset(600f, 300f)
            zoomState.onGesture(
                zoomChange = 1.15f,
                panDelta = Offset.Zero,
                centroid = anchor,
                viewportSize = viewport,
                contentBounds = bounds16x9,
                isPinch = true
            )
            val renderedAnchor = zoomState.transformPoint(anchor, viewport, bounds16x9)
            assertEquals(anchor.x, renderedAnchor.x, 0.01f)
            assertEquals(anchor.y, renderedAnchor.y, 0.01f)

            // Settle at 1.15x (2208 <= 2400): horizontally centered on screen
            zoomState.animateSettle(viewport, bounds16x9)
            val center = zoomState.transformPoint(bounds16x9.center, viewport, bounds16x9)
            assertEquals(viewport.width / 2f, center.x, 0.01f)

            // Case B: Letterboxed ultra-wide container inside 2400x1080 viewport (height = 870)
            val boundsUltraWide = Rect(0f, 105f, 2400f, 975f)
            zoomState.reset(viewport, boundsUltraWide)
            assertEquals(Offset.Zero, zoomState.translation)

            zoomState.onGesture(
                zoomChange = 1.1f,
                panDelta = Offset(0f, -200f),
                centroid = Offset(1200f, 540f),
                viewportSize = viewport,
                contentBounds = boundsUltraWide,
                isPinch = false
            )
            val settledCenter = zoomState.transformPoint(boundsUltraWide.center, viewport, boundsUltraWide)
            assertEquals(viewport.height / 2f, settledCenter.y, 0.01f)
        }
    }

    @Test
    fun testLetterboxedOffCenterPinchZoomAndRotationAnchorLock() {
        val zoomState = PlayerZoomState()
        val viewport = Size(1080f, 2400f)
        val bounds16x9 = Rect(0f, 896f, 1080f, 1504f)
        val centroid = Offset(250f, 1050f)
        val panDelta = Offset(40f, -60f)

        // Step 1: Simultaneous zoom + rotation + pan around off-center centroid on letterboxed video
        zoomState.onGesture(
            zoomChange = 1.6f,
            panDelta = panDelta,
            centroid = centroid,
            viewportSize = viewport,
            contentBounds = bounds16x9,
            isPinch = true,
            rotationChange = 37f
        )

        val landed1 = zoomState.transformPoint(centroid, viewport, bounds16x9)
        assertEquals(centroid.x + panDelta.x, landed1.x, 0.01f)
        assertEquals(centroid.y + panDelta.y, landed1.y, 0.01f)

        // Step 2: Chain a second multi-touch delta around another point (anchor bounds center now on screen)
        val secondRestingPoint = Offset(700f, 1320f)
        val secondCentroid = zoomState.transformPoint(secondRestingPoint, viewport, bounds16x9)
        val secondPan = Offset(-35f, 45f)
        zoomState.onGesture(
            zoomChange = 1.25f,
            panDelta = secondPan,
            centroid = secondCentroid,
            viewportSize = viewport,
            contentBounds = bounds16x9,
            isPinch = true,
            rotationChange = -22f
        )

        val landed2 = zoomState.transformPoint(secondRestingPoint, viewport, bounds16x9)
        assertEquals(secondCentroid.x + secondPan.x, landed2.x, 0.02f)
        assertEquals(secondCentroid.y + secondPan.y, landed2.y, 0.02f)
    }

    @Test
    fun testSingleFingerPanDirectionMatchesScreenAfterRotations() = runBlocking {
        withContext(testFrameClock()) {
            val viewport = Size(1080f, 2400f)
            val bounds16x9 = Rect(0f, 896f, 1080f, 1504f)

            for (angle in listOf(90f, 180f, 270f)) {
                val zoomState = PlayerZoomState()
                zoomState.onGesture(
                    zoomChange = 4.5f,
                    panDelta = Offset.Zero,
                    centroid = bounds16x9.center,
                    viewportSize = viewport,
                    contentBounds = bounds16x9,
                    isPinch = true,
                    rotationChange = angle
                )
                zoomState.animateSettle(viewport, bounds16x9)
                val beforeTrans = zoomState.translation

                val drag = Offset(100f, -80f)
                zoomState.onGesture(
                    zoomChange = 1.0f,
                    panDelta = drag,
                    centroid = bounds16x9.center,
                    viewportSize = viewport,
                    contentBounds = bounds16x9,
                    isPinch = false
                )

                assertEquals("X drag mismatch at $angle deg", beforeTrans.x + drag.x, zoomState.translation.x, 0.01f)
                assertEquals("Y drag mismatch at $angle deg", beforeTrans.y + drag.y, zoomState.translation.y, 0.01f)
            }
        }
    }

    @Test
    fun testSymmetricNinetyDegreeSettle() = runBlocking {
        withContext(testFrameClock()) {
            val viewport = Size(1080f, 2400f)
            val bounds16x9 = Rect(0f, 896.25f, 1080f, 1503.75f) // height = 607.5 -> 16:9

            // 1. Portrait 16:9 rotated 0° -> 80° settles to 90°, scale = 16/9, translation = 0
            val zoom16x9 = PlayerZoomState()
            zoom16x9.onGesture(
                zoomChange = 1.0f,
                panDelta = Offset.Zero,
                centroid = bounds16x9.center,
                viewportSize = viewport,
                contentBounds = bounds16x9,
                isPinch = true,
                rotationChange = 80f
            )
            zoom16x9.animateSettle(viewport, bounds16x9)
            assertEquals(90f, zoom16x9.rotation, 0.01f)
            assertEquals(16f / 9f, zoom16x9.scale, 0.01f)
            assertEquals(0f, zoom16x9.translation.x, 0.5f)
            assertEquals(0f, zoom16x9.translation.y, 0.5f)

            // 2. Portrait 16:9 rotated back 90° -> 10° settles cleanly back to 0°, scale = 1.0f
            zoom16x9.onGesture(
                zoomChange = 1.0f,
                panDelta = Offset.Zero,
                centroid = bounds16x9.center,
                viewportSize = viewport,
                contentBounds = bounds16x9,
                isPinch = true,
                rotationChange = -80f
            )
            zoom16x9.animateSettle(viewport, bounds16x9)
            assertEquals(0f, zoom16x9.rotation, 0.01f)
            assertEquals(1.0f, zoom16x9.scale, 0.01f)
            assertEquals(Offset.Zero, zoom16x9.translation)
            assertFalse(zoom16x9.isTransformed)

            // 3. Portrait 9:16 rotated 0° -> 95° settles to 90°, scale = 9/16
            val bounds9x16 = Rect(0f, 240f, 1080f, 2160f) // height = 1920 -> 9:16
            val zoom9x16 = PlayerZoomState()
            zoom9x16.onGesture(
                zoomChange = 1.0f,
                panDelta = Offset.Zero,
                centroid = bounds9x16.center,
                viewportSize = viewport,
                contentBounds = bounds9x16,
                isPinch = true,
                rotationChange = 95f
            )
            zoom9x16.animateSettle(viewport, bounds9x16)
            assertEquals(90f, zoom9x16.rotation, 0.01f)
            assertEquals(9f / 16f, zoom9x16.scale, 0.01f)
            assertEquals(0f, zoom9x16.translation.x, 0.5f)
            assertEquals(0f, zoom9x16.translation.y, 0.5f)
        }
    }

    @Test
    fun testAnimateResetShortestPathFrom270() = runBlocking {
        val zoomState = PlayerZoomState()
        val observedRotations = mutableListOf<Float>()
        var frameNs = 0L
        val recordingClock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
                observedRotations.add(zoomState.rotation)
                frameNs += 16_000_000L
                return onFrame(frameNs)
            }
        }
        withContext(recordingClock) {
            val viewport = Size(1080f, 2400f)
            zoomState.onGesture(
                zoomChange = 1.5f,
                panDelta = Offset(30f, -20f),
                centroid = Offset(400f, 900f),
                viewportSize = viewport,
                isPinch = true,
                rotationChange = 270f
            )
            zoomState.animateReset(viewport)

            assertTrue(
                "Expected forward rotation frames in (270, 360], got $observedRotations",
                observedRotations.any { it > 270f && it <= 360f }
            )
            assertTrue(
                "Expected no backward rotation frames through 180°, got $observedRotations",
                observedRotations.none { it in 1f..269.5f }
            )
            assertEquals(1.0f, zoomState.scale, 0.001f)
            assertEquals(0f, zoomState.rotation, 0.001f)
            assertEquals(Offset.Zero, zoomState.translation)
            assertFalse(zoomState.isTransformed)
        }
    }

    @Test
    fun testIsZoomedBeyondFitAcrossOrientations() = runBlocking {
        withContext(testFrameClock()) {
            val viewport = Size(1080f, 2400f)
            val bounds16x9 = Rect(0f, 896.25f, 1080f, 1503.75f)
            val zoom16x9 = PlayerZoomState()

            assertFalse(zoom16x9.isZoomedBeyondFit(viewport, bounds16x9))

            // Settled 90° fit (scale = 16/9): still fits screen, panning should NOT intercept swipes
            zoom16x9.onGesture(1.0f, Offset.Zero, bounds16x9.center, viewport, bounds16x9, isPinch = true, rotationChange = 90f)
            zoom16x9.animateSettle(viewport, bounds16x9)
            assertFalse(zoom16x9.isZoomedBeyondFit(viewport, bounds16x9))

            // Zoomed further at 90° (2.5x > 16/9 * 1.05) -> panning enabled
            zoom16x9.onGesture(2.5f / zoom16x9.scale, Offset.Zero, bounds16x9.center, viewport, bounds16x9, isPinch = true)
            assertTrue(zoom16x9.isZoomedBeyondFit(viewport, bounds16x9))

            // Portrait 9:16 rotated 90°: resting fit is 9/16 (0.5625), zoomed to 0.9x -> > restingFit * 1.05
            val bounds9x16 = Rect(0f, 240f, 1080f, 2160f)
            val zoom9x16 = PlayerZoomState()
            zoom9x16.onGesture(0.5625f, Offset.Zero, bounds9x16.center, viewport, bounds9x16, isPinch = true, rotationChange = 90f)
            assertFalse(zoom9x16.isZoomedBeyondFit(viewport, bounds9x16))
            zoom9x16.onGesture(0.9f / 0.5625f, Offset.Zero, bounds9x16.center, viewport, bounds9x16, isPinch = true)
            assertTrue(zoom9x16.isZoomedBeyondFit(viewport, bounds9x16))
        }
    }

    @Test
    fun testRotationAndIsTransformed() {
        val zoomState = PlayerZoomState()
        val viewport = Size(1000f, 600f)

        assertFalse(zoomState.isTransformed)

        zoomState.onGesture(1.0f, Offset.Zero, Offset(500f, 300f), viewport, isPinch = true, rotationChange = 45f)
        assertEquals(45f, zoomState.rotation, 0.01f)
        assertTrue(zoomState.isTransformed)
        assertTrue(zoomState.isRotated)

        zoomState.reset()
        assertEquals(0f, zoomState.rotation, 0.01f)
        assertFalse(zoomState.isTransformed)
        assertFalse(zoomState.isRotated)
    }

    @Test
    fun testBuildViewportTransformMatrixAccuracyAndCropContinuity() {
        val viewport = Size(1080f, 2400f)
        val bounds16x9 = Rect(0f, 896.25f, 1080f, 1503.75f)
        val targetRect = Rect(0f, 0f, viewport.width, viewport.height)
        val corners = listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)

        // Resting state inside its own bounds yields identity matrix
        val identityMat = PlayerZoomState().buildViewportTransformMatrix(bounds16x9.size, bounds16x9.center, bounds16x9)
        for (i in 0 until 16) {
            assertEquals(PlayerZoomState.IDENTITY_MATRIX[i], identityMat[i], 0.001f)
        }

        for (angle in listOf(0f, 45f, 90f, 180f, 270f)) {
            val zoomState = PlayerZoomState()
            zoomState.onGesture(
                zoomChange = 1.8f,
                panDelta = Offset(65f, -90f),
                centroid = Offset(420f, 1100f),
                viewportSize = viewport,
                contentBounds = bounds16x9,
                isPinch = true,
                rotationChange = angle
            )

            val radCw = Math.toRadians(angle.toDouble())
            val cosCw = kotlin.math.cos(radCw).toFloat()
            val sinCw = kotlin.math.sin(radCw).toFloat()

            for (hFlip in listOf(false, true)) {
                val mat = zoomState.buildViewportTransformMatrix(
                    contentSize = bounds16x9.size,
                    contentCenter = bounds16x9.center,
                    targetRect = targetRect,
                    hFlip = hFlip
                )
                val flipSign = if (hFlip) -1f else 1f

                for ((u, v) in corners) {
                    val xNdc = mat[0] * u + mat[4] * v + mat[12]
                    val yNdc = mat[1] * u + mat[5] * v + mat[13]

                    val screenX = targetRect.center.x + xNdc * (targetRect.width / 2f)
                    val screenY = targetRect.center.y - yNdc * (targetRect.height / 2f)

                    val rx = (u * bounds16x9.width / 2f) * flipSign
                    val ry = -v * bounds16x9.height / 2f
                    val ex = bounds16x9.center.x + zoomState.translation.x + zoomState.scale * (rx * cosCw - ry * sinCw)
                    val ey = bounds16x9.center.y + zoomState.translation.y + zoomState.scale * (rx * sinCw + ry * cosCw)

                    assertEquals("screenX mismatch angle=$angle hFlip=$hFlip", ex, screenX, 0.1f)
                    assertEquals("screenY mismatch angle=$angle hFlip=$hFlip", ey, screenY, 0.1f)
                }
            }
        }

        // CROP coverSize continuity: at 0° inside 1080x2400 viewport, 16:9 coverSize (4266.67 x 2400)
        // maps vertical edges [-1, 1] -> [-1, 1] and horizontal edges to ±(4266.67 / 1080), matching panscan=1.0.
        val cropZoom = PlayerZoomState()
        val coverSize = Size(2400f * (16f / 9f), 2400f)
        val cropMat = cropZoom.buildViewportTransformMatrix(coverSize, targetRect.center, targetRect, hFlip = false)
        assertEquals(coverSize.width / 1080f, cropMat[0], 0.001f)
        assertEquals(1.0f, cropMat[5], 0.001f)
    }
}
