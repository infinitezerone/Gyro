package dev.gyro.engine.model

import dev.gyro.core.model.RenderBackendMode

/**
 * A failed render backend creation attempt.
 *
 * The error code and 'which option was attempted' must come together: the UI relies on [attempted] to know whether a meaningful remedy exists
 * (only an explicit `gpu-next` failure allows 'switch to gpu'), instead of re-reading persisted config -- which may
 * already have changed since the failure.
 */
data class RenderBackendFailure(
    val errorCode: Int,
    val attempted: RenderBackendMode,
)

/**
 * Complete snapshot of render backend facts.
 *
 * This is the single 'backend truth' in the app: everything else (`EngineCoreInfo.activeRenderBackend`, the same-named field
 * in playback snapshots, UI hint state) is a derived view. Split across several StateFlows, any missed write
 * or out-of-order read makes copies disagree, and disagreement shows as a black screen, not an exception.
 */
data class RenderBackendState(
    /** The backend that was actually created. */
    val active: RenderBackendMode = RenderBackendMode.GPU,
    /** Failed creation fact; `null` means no pending failure. */
    val failure: RenderBackendFailure? = null,
)
