package dev.gyro.core.model

/**
 * Resolves an application-owned remote URI (`gyrodav://<sourceId>/<path>`,
 * `gyrosmb://<sourceId>/<path>`) into a concrete target mpv can open.
 *
 * Lives in `:core:model` because both the engine (`:core:engine`, which consumes the resolver)
 * and `:core:data` (which implements it against stored credentials and protocol clients) may see
 * this layer. Implemented in `:core:data`, injected into the engine facade from `:app` di, so the
 * engine stays protocol-agnostic and credentials never leak into mpv-visible URIs, playback
 * history, or logs.
 */
fun interface RemoteMediaResolver {

    /**
     * Resolves [uri] to a loadable target. Implementations must be main-safe; a resolution
     * failure throws and is surfaced as a playback ERROR by the engine's load path.
     */
    suspend fun resolve(uri: String): ResolvedRemoteTarget
}

/**
 * One resolved remote playback target: the URL mpv opens plus per-file mpv options
 * (e.g. `http-header-fields` for WebDAV auth), applied to this `loadfile` only so credentials
 * never persist as global engine state.
 */
data class ResolvedRemoteTarget(
    val targetUrl: String,
    /** mpv per-file option; the List keeps repeated occurrences of the same option name (e.g. += append for list options). */
    val perFileOptions: List<Pair<String, String>> = emptyList(),
)
