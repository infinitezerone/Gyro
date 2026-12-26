package dev.gyro.core.designsystem.component.chrome
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.gyro.core.designsystem.component.settings.computeTrailingMaxWidth

class GyroAdaptiveLayoutTest {

    @Test
    fun classifyPhonePortrait() {
        val metrics = classifyGyroWindowMetrics(widthDp = 363.dp, heightDp = 792.dp)
        assertEquals(GyroWindowWidthClass.Compact, metrics.widthClass)
        assertFalse(metrics.isCompactHeight)
        assertFalse(metrics.isLargeScreen)
    }

    @Test
    fun classifyPhoneLandscape() {
        val metrics = classifyGyroWindowMetrics(widthDp = 792.dp, heightDp = 363.dp)
        assertEquals(GyroWindowWidthClass.Medium, metrics.widthClass)
        assertTrue(metrics.isCompactHeight)
        assertFalse(metrics.isLargeScreen)
    }

    @Test
    fun classifyUnfoldedFoldable() {
        val metrics = classifyGyroWindowMetrics(widthDp = 674.dp, heightDp = 841.dp)
        assertEquals(GyroWindowWidthClass.Medium, metrics.widthClass)
        assertFalse(metrics.isCompactHeight)
        assertTrue(metrics.isLargeScreen)
    }

    @Test
    fun classifyTablet() {
        val metrics = classifyGyroWindowMetrics(widthDp = 1024.dp, heightDp = 768.dp)
        assertEquals(GyroWindowWidthClass.Expanded, metrics.widthClass)
        assertFalse(metrics.isCompactHeight)
        assertTrue(metrics.isLargeScreen)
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

    @Test
    fun centeredExtraHorizontalRespectsPaneWidth() {
        assertEquals(
            0.dp,
            computeCenteredExtraHorizontal(
                containerWidthDp = 380.dp,
                safeStart = 0.dp,
                safeEnd = 0.dp,
                contentMaxWidth = 720.dp,
            ),
        )
        assertEquals(
            140.dp,
            computeCenteredExtraHorizontal(
                containerWidthDp = 1000.dp,
                safeStart = 0.dp,
                safeEnd = 0.dp,
                contentMaxWidth = 720.dp,
            ),
        )
        assertEquals(
            0.dp,
            computeCenteredExtraHorizontal(
                containerWidthDp = 1000.dp,
                safeStart = 0.dp,
                safeEnd = 0.dp,
                contentMaxWidth = Dp.Unspecified,
            ),
        )
    }

    @Test
    fun trailingMaxWidthScalesWithRowWidth() {
        assertEquals(
            100.8.dp.value,
            computeTrailingMaxWidth(rowWidth = 240.dp, fraction = 0.42f, hardMax = 180.dp).value,
            0.01f,
        )
        assertEquals(
            180.dp,
            computeTrailingMaxWidth(rowWidth = 600.dp, fraction = 0.42f, hardMax = 180.dp),
        )
    }
}
