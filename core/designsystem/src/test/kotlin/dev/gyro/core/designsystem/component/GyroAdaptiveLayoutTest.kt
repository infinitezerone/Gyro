package dev.gyro.core.designsystem.component

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GyroAdaptiveLayoutTest {

    @Test
    fun classifyPhonePortrait() {
        val metrics = classifyGyroWindowMetrics(widthDp = 363.dp, heightDp = 792.dp)
        assertEquals(GyroWindowWidthClass.Compact, metrics.widthClass)
        assertFalse(metrics.isCompactHeight)
    }

    @Test
    fun classifyPhoneLandscape() {
        val metrics = classifyGyroWindowMetrics(widthDp = 792.dp, heightDp = 363.dp)
        assertEquals(GyroWindowWidthClass.Medium, metrics.widthClass)
        assertTrue(metrics.isCompactHeight)
    }

    @Test
    fun classifyUnfoldedFoldable() {
        val metrics = classifyGyroWindowMetrics(widthDp = 674.dp, heightDp = 841.dp)
        assertEquals(GyroWindowWidthClass.Medium, metrics.widthClass)
        assertFalse(metrics.isCompactHeight)
    }

    @Test
    fun classifyTablet() {
        val metrics = classifyGyroWindowMetrics(widthDp = 1024.dp, heightDp = 768.dp)
        assertEquals(GyroWindowWidthClass.Expanded, metrics.widthClass)
        assertFalse(metrics.isCompactHeight)
    }

    @Test
    fun classifyBoundaryValues() {
        val belowMedium = classifyGyroWindowMetrics(widthDp = 599.dp, heightDp = 479.dp)
        assertEquals(GyroWindowWidthClass.Compact, belowMedium.widthClass)
        assertTrue(belowMedium.isCompactHeight)

        val atMedium = classifyGyroWindowMetrics(widthDp = 600.dp, heightDp = 480.dp)
        assertEquals(GyroWindowWidthClass.Medium, atMedium.widthClass)
        assertFalse(atMedium.isCompactHeight)

        val belowExpanded = classifyGyroWindowMetrics(widthDp = 839.dp, heightDp = 600.dp)
        assertEquals(GyroWindowWidthClass.Medium, belowExpanded.widthClass)

        val atExpanded = classifyGyroWindowMetrics(widthDp = 840.dp, heightDp = 600.dp)
        assertEquals(GyroWindowWidthClass.Expanded, atExpanded.widthClass)
    }
}
