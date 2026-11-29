package dev.gyro.core.common.permission

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPermissionTrackerTest {

    private class FakeStorage : MediaPermissionStorage {
        override var hasRequested: Boolean = false
        override var isPermanentlyDenied: Boolean = false
    }

    @Test
    fun `first prompt dismissed by back button does not mark permanently denied`() {
        val storage = FakeStorage()
        val tracker = MediaPermissionTracker(storage)
        val attempt = tracker.beginRequest(shouldShowRationale = false, nowElapsedMs = 1_000L)

        val outcome = tracker.resolveRequestResult(
            snapshot = MediaPermissionSnapshot(granted = false, isPartial = false),
            rationaleAfter = false,
            attempt = attempt,
            nowElapsedMs = 1_600L,
        )

        assertFalse(outcome.state.isPermanentlyDenied)
        assertFalse(outcome.shouldOpenSettings)
        assertFalse(storage.hasRequested)
        assertFalse(storage.isPermanentlyDenied)
    }

    @Test
    fun `first explicit deny enables rationale without permanent denial`() {
        val storage = FakeStorage()
        val tracker = MediaPermissionTracker(storage)
        val attempt = tracker.beginRequest(shouldShowRationale = false, nowElapsedMs = 1_000L)

        val outcome = tracker.resolveRequestResult(
            snapshot = MediaPermissionSnapshot(granted = false, isPartial = false),
            rationaleAfter = true,
            attempt = attempt,
            nowElapsedMs = 1_500L,
        )

        assertFalse(outcome.state.isPermanentlyDenied)
        assertFalse(outcome.shouldOpenSettings)
        assertTrue(storage.hasRequested)
        assertFalse(storage.isPermanentlyDenied)
    }

    @Test
    fun `second explicit deny persists permanent denial without jarring immediate redirect`() {
        val storage = FakeStorage().apply { hasRequested = true }
        val tracker = MediaPermissionTracker(storage)
        val attempt = tracker.beginRequest(shouldShowRationale = true, nowElapsedMs = 2_000L)

        val outcome = tracker.resolveRequestResult(
            snapshot = MediaPermissionSnapshot(granted = false, isPartial = false),
            rationaleAfter = false,
            attempt = attempt,
            nowElapsedMs = 2_600L,
        )

        assertTrue(outcome.state.isPermanentlyDenied)
        assertFalse(outcome.shouldOpenSettings)
        assertTrue(storage.isPermanentlyDenied)

        // Simulates cold restart reading persisted state
        val coldRestartState = MediaPermissionTracker(storage).readState(
            snapshot = MediaPermissionSnapshot(granted = false, isPartial = false),
            shouldShowRationale = false,
        )
        assertTrue(coldRestartState.isPermanentlyDenied)
    }

    @Test
    fun `silent instant auto reject opens settings and persists permanent denial`() {
        val storage = FakeStorage()
        val tracker = MediaPermissionTracker(storage)
        val attempt = tracker.beginRequest(shouldShowRationale = false, nowElapsedMs = 1_000L)

        val outcome = tracker.resolveRequestResult(
            snapshot = MediaPermissionSnapshot(granted = false, isPartial = false),
            rationaleAfter = false,
            attempt = attempt,
            nowElapsedMs = 1_050L,
        )

        assertTrue(outcome.state.isPermanentlyDenied)
        assertTrue(outcome.shouldOpenSettings)
        assertTrue(storage.hasRequested)
        assertTrue(storage.isPermanentlyDenied)
    }

    @Test
    fun `granting full or partial access clears persisted denial flags`() {
        val storage = FakeStorage().apply {
            hasRequested = true
            isPermanentlyDenied = true
        }
        val tracker = MediaPermissionTracker(storage)

        val synced = tracker.readState(
            snapshot = MediaPermissionSnapshot(granted = true, isPartial = true),
            shouldShowRationale = false,
        )

        assertFalse(synced.isPermanentlyDenied)
        assertFalse(storage.hasRequested)
        assertFalse(storage.isPermanentlyDenied)
    }

    @Test
    fun `readState with unknown rationale preserves persisted denial state`() {
        val storage = FakeStorage().apply {
            hasRequested = true
            isPermanentlyDenied = true
        }
        val tracker = MediaPermissionTracker(storage)

        val state = tracker.readState(
            snapshot = MediaPermissionSnapshot(granted = false, isPartial = false),
            shouldShowRationale = null,
        )

        assertTrue(state.isPermanentlyDenied)
        assertTrue(storage.isPermanentlyDenied)
    }
}
