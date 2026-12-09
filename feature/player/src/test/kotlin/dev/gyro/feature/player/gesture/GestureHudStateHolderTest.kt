package dev.gyro.feature.player.gesture

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 手势 HUD 的生命周期不变量。
 *
 * 这些用例针对的正是旧实现的失败模式：靠"多久没更新"推断手势结束，会让静止按住的手势
 * 自己消失；靠外部 job 清理，会让"谁负责让提示消失"变成多个答案。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GestureHudStateHolderTest {

    private val volume = GestureHudState.Volume(percent = 50, volumeRatio = 0.5f)

    @Test
    fun beginKeepsHudUntilEndEvenWhenNothingUpdates() = runTest {
        val holder = GestureHudStateHolder(this)

        holder.begin(volume)
        advanceTimeBy(30_000)
        runCurrent()

        assertEquals(volume, holder.current)

        holder.end(lingerMs = 260)
        advanceTimeBy(300)
        runCurrent()

        assertEquals(GestureHudState.Idle, holder.current)
    }

    @Test
    fun endLingersBeforeClearing() = runTest {
        val holder = GestureHudStateHolder(this)
        holder.begin(volume)

        holder.end(lingerMs = 260)
        advanceTimeBy(100)
        runCurrent()
        assertEquals(volume, holder.current)

        advanceTimeBy(200)
        runCurrent()
        assertEquals(GestureHudState.Idle, holder.current)
    }

    @Test
    fun flashClearsItselfAfterTheHoldWindow() = runTest {
        val holder = GestureHudStateHolder(this)

        holder.flash(GestureHudState.DoubleTap(DoubleTapSide.RIGHT, 10), holdMs = 1_050)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(GestureHudState.DoubleTap(DoubleTapSide.RIGHT, 10), holder.current)

        advanceTimeBy(600)
        runCurrent()
        assertEquals(GestureHudState.Idle, holder.current)
    }

    @Test
    fun beginCancelsAPendingDismissSoTheNewStateSurvives() = runTest {
        val holder = GestureHudStateHolder(this)

        holder.flash(GestureHudState.DoubleTap(DoubleTapSide.LEFT, 5), holdMs = 500)
        advanceTimeBy(200)
        runCurrent()

        holder.begin(volume)
        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(volume, holder.current)
    }

    @Test
    fun hideClearsImmediately() = runTest {
        val holder = GestureHudStateHolder(this)
        holder.begin(volume)

        holder.hide()

        assertEquals(GestureHudState.Idle, holder.current)
    }
}
